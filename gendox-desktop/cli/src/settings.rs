use crate::api::Result;
use clap::ValueEnum;
use gendox_runner::folders::{self, Folders, WriteScope};
use serde::{de::DeserializeOwned, Deserialize, Serialize};
use std::{
    fs,
    io::Write,
    path::{Path, PathBuf},
};

const APP_ID: &str = "dev.gendox.desktop";

#[derive(Clone, Copy, Debug, Default, Deserialize, PartialEq, Serialize, ValueEnum)]
#[serde(rename_all = "lowercase")]
pub enum Mode {
    #[default]
    Ask,
    Auto,
    /// Windows, which has no write protection yet: commands run unrestricted, without asking.
    Full,
    Plan,
}

impl Mode {
    /// Why this computer cannot use the mode; None when it can.
    pub fn unavailable(self, folders: &Folders) -> Option<&'static str> {
        match self {
            Self::Auto if !folders.enforcement_available => {
                Some("Auto needs folder write protection, which this computer does not have")
            }
            Self::Full if !folders.full_access_available => Some(
                "Full access is only for Windows, which has no folder write protection yet. Choose auto",
            ),
            _ => None,
        }
    }
}

impl std::fmt::Display for Mode {
    fn fmt(&self, out: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        out.write_str(match self {
            Self::Ask => "ask",
            Self::Auto => "auto",
            Self::Full => "full",
            Self::Plan => "plan",
        })
    }
}

pub struct Settings {
    pub root: PathBuf,
    home: PathBuf,
    /// the write folders, shared with the desktop app, and where earlier versions kept them
    folders: PathBuf,
    legacy_folders: PathBuf,
    protected: Vec<PathBuf>,
}

impl Settings {
    pub fn credentials(&self) -> PathBuf {
        self.root.join("cli-credentials.json")
    }

    pub fn new() -> Result<Self> {
        let home = dirs::home_dir().ok_or("No home directory is configured")?;
        let default = dirs::config_dir()
            .ok_or("No configuration directory is available")?
            .join(APP_ID);
        // With GENDOX_CONFIG_DIR, everything stays in that folder, apart from this computer's settings.
        let own = std::env::var_os("GENDOX_CONFIG_DIR").map(PathBuf::from);
        let shared = own.clone().unwrap_or_else(|| folders::config_dir(&home));
        let root = own.unwrap_or(default);
        fs::create_dir_all(&root)?;
        fs::create_dir_all(&shared)?;
        let root = root.canonicalize()?;
        let mut protected = vec![root.clone(), folders::config_dir(&home)];
        protected.extend(
            [dirs::data_dir(), dirs::cache_dir()]
                .into_iter()
                .flatten()
                .map(|dir| dir.join(APP_ID)),
        );
        Ok(Self {
            folders: shared.join("folders.json"),
            legacy_folders: root.join("folders.json"),
            root,
            home,
            protected,
        })
    }

    pub fn folders(&self) -> Result<Folders> {
        Ok(folders::load(
            &self.folders,
            Some(&self.legacy_folders),
            &self.home,
        )?)
    }

    pub fn change_folder(&self, path: &Path, change: FolderChange) -> Result<()> {
        let mut list = self.folders()?;
        let path = if matches!(change, FolderChange::Remove) && path.is_absolute() && !path.exists()
        {
            path.to_path_buf()
        } else {
            path.canonicalize()?
        };
        if matches!(change, FolderChange::Allow) && !path.is_dir() {
            return Err("Select an existing folder".into());
        }
        let path = path.to_str().ok_or("Folder path must be valid UTF-8")?;
        match change {
            FolderChange::Allow => {
                if !list.folders.iter().any(|root| root == path) {
                    list.folders.push(path.to_owned());
                }
            }
            FolderChange::Use => {
                if !list.folders.iter().any(|root| root == path) {
                    return Err("Allow the folder before making it the default".into());
                }
                list.working_directory = path.to_owned();
            }
            FolderChange::Remove => {
                if list.working_directory == path {
                    return Err("Select another default folder before removing this one".into());
                }
                list.folders.retain(|root| root != path);
            }
        }
        Ok(folders::save(&self.folders, &list)?)
    }

    pub fn scope(&self, list: &Folders) -> Result<WriteScope> {
        Ok(WriteScope {
            roots: list.canonical_roots()?,
            protected: self.protected.clone(),
        })
    }

    /// The organization and project the last chat on this server used, where a new chat starts.
    pub fn last_scope_file(&self, server: &str) -> PathBuf {
        use sha2::{Digest, Sha256};
        self.root
            .join("last-scope")
            .join(format!("{:x}.json", Sha256::digest(server)))
    }

    fn agent_model_file(&self, server: &str, project: &str) -> PathBuf {
        use sha2::{Digest, Sha256};
        let key = format!("{server}\n{project}");
        self.root
            .join("agent-models")
            .join(format!("{:x}.json", Sha256::digest(key)))
    }

    /// The model chosen for an agent on this computer; None for the agent's own.
    pub fn agent_model(&self, server: &str, project: &str) -> Result<Option<String>> {
        Ok(load::<Option<String>>(&self.agent_model_file(server, project))?.flatten())
    }

    pub fn save_agent_model(
        &self,
        server: &str,
        project: &str,
        model: &Option<String>,
    ) -> Result<()> {
        save(&self.agent_model_file(server, project), model)
    }

    pub fn thread_mode_file(&self, server: &str, thread: &str) -> PathBuf {
        use sha2::{Digest, Sha256};
        let key = format!("{server}\n{thread}");
        self.root
            .join("chat-modes")
            .join(format!("{:x}.json", Sha256::digest(key)))
    }
}

pub enum FolderChange {
    Allow,
    Use,
    Remove,
}

pub fn load<T: DeserializeOwned>(path: &Path) -> Result<Option<T>> {
    match fs::File::open(path) {
        Ok(file) => Ok(Some(serde_json::from_reader(file)?)),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(error) => Err(error.into()),
    }
}

pub fn save<T: Serialize>(path: &Path, value: &T) -> Result<()> {
    let dir = path.parent().ok_or("A settings directory is required")?;
    fs::create_dir_all(dir)?;
    let mut temp = tempfile::NamedTempFile::new_in(dir)?;
    serde_json::to_writer(&mut temp, value)?;
    temp.flush()?;
    temp.persist(path)?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn settings(root: &Path) -> Settings {
        Settings {
            folders: root.join("folders.json"),
            legacy_folders: root.join("folders.json"),
            root: root.into(),
            home: root.into(),
            protected: vec![],
        }
    }

    #[test]
    fn a_model_is_kept_per_agent_and_can_be_cleared() {
        let root = tempfile::tempdir().unwrap();
        let settings = settings(root.path());
        let chosen = Some("GPT-5-MINI".to_owned());
        assert_eq!(settings.agent_model("server", "one").unwrap(), None);
        settings.save_agent_model("server", "one", &chosen).unwrap();
        assert_eq!(settings.agent_model("server", "one").unwrap(), chosen);
        assert_eq!(settings.agent_model("server", "two").unwrap(), None);
        settings.save_agent_model("server", "one", &None).unwrap();
        assert_eq!(settings.agent_model("server", "one").unwrap(), None);
    }

    #[test]
    fn auto_needs_write_protection_and_full_access_a_computer_without_it() {
        let root = tempfile::tempdir().unwrap();
        let mut folders = settings(root.path()).folders().unwrap();
        folders.enforcement_available = true;
        folders.full_access_available = false;
        assert!(Mode::Auto.unavailable(&folders).is_none());
        assert!(Mode::Full.unavailable(&folders).is_some());
        folders.enforcement_available = false;
        folders.full_access_available = true;
        assert!(Mode::Auto.unavailable(&folders).is_some());
        assert!(Mode::Full.unavailable(&folders).is_none());
        assert!(Mode::Ask.unavailable(&folders).is_none());
    }
}
