//! Configuration and OS write policy for local commands.

use serde::{Deserialize, Serialize};
use std::{
    fs,
    path::{Path, PathBuf},
    process::Command as StdCommand,
};

#[derive(Clone, Serialize, Deserialize)]
pub struct Folders {
    pub folders: Vec<String>,
    pub working_directory: String,
    pub enforcement_available: bool,
    /// Windows, until it has a write boundary: commands run unrestricted (Ask or Full access).
    #[serde(default)]
    pub full_access_available: bool,
}

#[derive(Clone)]
pub struct WriteScope {
    pub roots: Vec<PathBuf>,
    pub protected: Vec<PathBuf>,
}

/// The device's Gendox settings, shared by the desktop app and the CLI.
pub fn config_dir(home: &Path) -> PathBuf {
    home.join(".gendox")
}

fn read(path: &Path) -> Result<Folders, String> {
    let mut settings: Folders =
        serde_json::from_slice(&fs::read(path).map_err(|_| "Cannot read folder permissions")?)
            .map_err(|_| "Folder permissions are unreadable. Select folders again in settings.")?;
    settings.enforcement_available = enforcement_available();
    settings.full_access_available = full_access_available();
    Ok(settings)
}

/// `legacy` is where earlier versions kept the settings; they are copied to `path` the first time.
pub fn load(path: &Path, legacy: Option<&Path>, home: &Path) -> Result<Folders, String> {
    if path.exists() {
        return read(path);
    }
    if let Some(legacy) = legacy.filter(|legacy| legacy.exists()) {
        let settings = read(legacy)?;
        let _ = save(path, &settings);
        return Ok(settings);
    }
    let working = home.join("Gendox").to_string_lossy().into_owned();
    let working = Path::new(&working)
        .canonicalize()
        .map(|p| p.to_string_lossy().into_owned())
        .unwrap_or(working);
    Ok(Folders {
        folders: vec![working.clone()],
        working_directory: working,
        enforcement_available: enforcement_available(),
        full_access_available: full_access_available(),
    })
}

pub fn save(path: &Path, settings: &Folders) -> Result<(), String> {
    fs::create_dir_all(path.parent().unwrap()).map_err(|_| "Cannot create the settings folder")?;
    use std::io::Write;
    let mut temporary = tempfile::NamedTempFile::new_in(path.parent().unwrap())
        .map_err(|_| "Cannot create temporary folder settings")?;
    serde_json::to_writer(&mut temporary, settings)
        .map_err(|_| "Cannot save folder permissions")?;
    temporary
        .flush()
        .map_err(|_| "Cannot save folder permissions")?;
    temporary
        .persist(path)
        .map_err(|_| "Cannot save folder permissions")?;
    Ok(())
}

impl Folders {
    pub fn canonical_roots(&self) -> Result<Vec<PathBuf>, String> {
        self.folders
            .iter()
            .filter(|path| Path::new(path).exists())
            .map(|path| {
                let canonical = Path::new(path)
                    .canonicalize()
                    .map_err(|_| "An allowed folder is unavailable")?;
                if canonical != Path::new(path) {
                    return Err("An allowed folder has moved. Select it again in settings.".into());
                }
                Ok(canonical)
            })
            .collect()
    }
}

pub fn resolve_directory(requested: &str, folders: &Folders) -> Result<Option<PathBuf>, String> {
    let path = Path::new(requested);
    if !path.is_absolute() {
        return Ok(None);
    }
    // The built-in workspace can be created only after the frontend has approved execution.
    if !path.exists()
        && requested == folders.working_directory
        && folders.folders.iter().any(|root| root == requested)
    {
        fs::create_dir_all(path).map_err(|_| "Cannot create the working folder")?;
    }
    let Ok(directory) = path.canonicalize() else {
        return Ok(None);
    };
    if !directory.is_dir() {
        return Ok(None);
    }
    Ok(folders
        .canonical_roots()?
        .iter()
        .any(|root| directory.starts_with(root))
        .then_some(directory))
}

/// The folder a grant for `path` adds: an existing directory with an absolute path, canonical. Both clients
/// show the user this exact folder, and check it again after the answer, so a moved link is not granted.
pub fn grant_directory(path: &Path) -> Result<PathBuf, String> {
    if path.is_absolute() {
        if let Ok(folder) = path.canonicalize() {
            if folder.is_dir() {
                return Ok(folder);
            }
        }
    }
    Err("Choose an existing folder with an absolute path.".into())
}

pub fn full_access_available() -> bool {
    cfg!(windows)
}

pub fn enforcement_available() -> bool {
    #[cfg(target_os = "macos")]
    {
        Path::new("/usr/bin/sandbox-exec").is_file()
    }
    #[cfg(target_os = "linux")]
    {
        Path::new("/usr/bin/bwrap").is_file()
    }
    #[cfg(not(any(target_os = "macos", target_os = "linux")))]
    {
        false
    }
}

#[cfg(target_os = "macos")]
fn quoted(path: &Path) -> Result<String, String> {
    let path = path.to_str().ok_or("Folder names must be valid UTF-8")?;
    serde_json::to_string(path).map_err(|_| "Cannot encode the folder permission".into())
}

// This is a filesystem write boundary, not a network or whole-system sandbox.
pub fn restrict(
    command: &mut tokio::process::Command,
    roots: &[PathBuf],
    protected: &[PathBuf],
) -> Result<(), String> {
    if !enforcement_available() && full_access_available() {
        return Ok(());
    }
    if !enforcement_available() {
        return Err(
            "Folder write protection is unavailable on this platform. Local commands are disabled."
                .into(),
        );
    }
    // The OS rules match real paths, so a settings folder that is a link is protected at its target.
    #[cfg(any(target_os = "macos", target_os = "linux"))]
    let protected: Vec<PathBuf> = protected
        .iter()
        .map(|path| path.canonicalize().unwrap_or_else(|_| path.clone()))
        .collect();
    let original = command.as_std();
    let program = original.get_program().to_owned();
    let args: Vec<_> = original.get_args().map(ToOwned::to_owned).collect();
    // Unused only where no write protection exists and the function returns early.
    #[cfg_attr(
        not(any(target_os = "macos", target_os = "linux")),
        allow(unused_variables)
    )]
    let cwd = original.get_current_dir().map(ToOwned::to_owned);
    #[cfg(target_os = "macos")]
    let mut wrapped = {
        let mut profile = String::from("(version 1)(allow default)(deny file-write*)");
        profile.push_str("(allow file-write* (literal \"/dev/null\") (literal \"/dev/tty\"))");
        for root in roots {
            profile.push_str(&format!("(allow file-write* (subpath {}))", quoted(root)?));
        }
        for path in &protected {
            profile.push_str(&format!("(deny file-write* (subpath {}))", quoted(path)?));
        }
        let mut wrapper = StdCommand::new("/usr/bin/sandbox-exec");
        wrapper.args(["-p", &profile]).arg(program).args(args);
        wrapper
    };
    #[cfg(target_os = "linux")]
    let mut wrapped = {
        let mut wrapper = StdCommand::new("/usr/bin/bwrap");
        wrapper.args([
            "--die-with-parent",
            "--new-session",
            "--ro-bind",
            "/",
            "/",
            "--dev",
            "/dev",
            "--proc",
            "/proc",
        ]);
        for root in roots {
            wrapper.arg("--bind").arg(root).arg(root);
        }
        for path in protected.iter().filter(|path| path.exists()) {
            wrapper.arg("--ro-bind").arg(path).arg(path);
        }
        wrapper.arg("--").arg(program).args(args);
        wrapper
    };
    #[cfg(not(any(target_os = "macos", target_os = "linux")))]
    let mut wrapped = {
        let _ = (roots, protected, program, args);
        return Err("Folder write protection is unavailable".into());
        #[allow(unreachable_code)]
        StdCommand::new("")
    };
    if let Some(cwd) = cwd {
        wrapped.current_dir(cwd);
    }
    *command = wrapped.into();
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn directory_checks_use_canonical_component_boundaries() {
        let root = std::env::temp_dir().join(format!("gendox-folders-{}", std::process::id()));
        let allowed = root.join("allowed");
        let outside = root.join("allowed-other");
        fs::create_dir_all(&allowed).unwrap();
        fs::create_dir_all(&outside).unwrap();
        let allowed = allowed.canonicalize().unwrap();
        let settings = Folders {
            folders: vec![allowed.to_string_lossy().into()],
            working_directory: allowed.to_string_lossy().into(),
            enforcement_available: false,
            full_access_available: false,
        };
        assert!(resolve_directory(allowed.to_str().unwrap(), &settings)
            .unwrap()
            .is_some());
        assert!(resolve_directory(outside.to_str().unwrap(), &settings)
            .unwrap()
            .is_none());
        assert_eq!(
            grant_directory(&outside).unwrap(),
            outside.canonicalize().unwrap()
        );
        assert!(grant_directory(Path::new("relative")).is_err());
        assert!(grant_directory(&root.join("missing")).is_err());
        #[cfg(unix)]
        {
            std::os::unix::fs::symlink(&outside, allowed.join("escape")).unwrap();
            assert!(
                resolve_directory(allowed.join("escape").to_str().unwrap(), &settings)
                    .unwrap()
                    .is_none()
            );
        }
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn settings_of_an_earlier_version_are_copied_once() {
        let home = tempfile::tempdir().unwrap();
        let path = config_dir(home.path()).join("folders.json");
        let legacy = home.path().join("legacy/folders.json");
        assert_eq!(
            load(&path, Some(&legacy), home.path())
                .unwrap()
                .folders
                .len(),
            1
        );
        assert!(!path.exists());

        let mut settings = load(&path, None, home.path()).unwrap();
        settings.folders.push("/granted-before".into());
        save(&legacy, &settings).unwrap();
        assert_eq!(
            load(&path, Some(&legacy), home.path()).unwrap().folders,
            settings.folders
        );

        // from now on only the new file counts
        settings.folders.pop();
        save(&path, &settings).unwrap();
        assert_eq!(
            load(&path, Some(&legacy), home.path()).unwrap().folders,
            settings.folders
        );
    }
}
