use crate::{api::Result, jobs, settings::Settings};
use std::{
    env, fs, io,
    path::{Path, PathBuf},
    process::Command,
};

/// Use the installer shipped in this build. Never run a script supplied by the selected chat server.
#[cfg(not(windows))]
fn installer() -> Command {
    let mut command = Command::new("/bin/sh");
    command.args([
        "-c",
        include_str!("../../../gendox-frontend-v2/public/install.sh"),
    ]);
    command
}

#[cfg(windows)]
fn installer() -> Command {
    powershell(include_str!(
        "../../../gendox-frontend-v2/public/install.ps1"
    ))
}

#[cfg(windows)]
fn powershell(script: &str) -> Command {
    use base64::{engine::general_purpose::STANDARD, Engine};
    // PowerShell expects UTF-16LE and quoting a script directly loses embedded quotes on Windows.
    let bytes: Vec<_> = script.encode_utf16().flat_map(u16::to_le_bytes).collect();
    let mut command = Command::new("powershell.exe");
    command.args([
        "-NoProfile",
        "-NonInteractive",
        "-EncodedCommand",
        &STANDARD.encode(bytes),
    ]);
    command
}

fn manager(path: &Path) -> Option<(&'static str, &'static str)> {
    let path = path
        .to_string_lossy()
        .to_ascii_lowercase()
        .replace('\\', "/");
    if path.contains("/cellar/") || path.starts_with("/opt/homebrew/") {
        Some(("brew upgrade gendox", "brew uninstall gendox"))
    } else if path.contains("/winget/") {
        Some(("winget upgrade Gendox.CLI", "winget uninstall Gendox.CLI"))
    } else if path.contains("/scoop/") {
        Some(("scoop update gendox", "scoop uninstall gendox"))
    } else if path.starts_with("/usr/bin/") {
        Some(("your system package manager", "your system package manager"))
    } else {
        None
    }
}

fn executable() -> Result<PathBuf> {
    let exe = env::current_exe()?;
    // Resolve package manager symlinks on Unix. Windows canonicalization produces
    // verbatim paths which older versions of PowerShell cannot handle.
    #[cfg(unix)]
    let exe = exe.canonicalize()?;
    Ok(exe)
}

pub fn update(channel: Option<&str>, check: bool) -> Result<()> {
    let exe = executable()?;
    let dir = exe
        .parent()
        .ok_or("Cannot find the CLI installation directory")?;
    if !check {
        if let Some((owner, _)) = manager(&exe) {
            println!("Update Gendox with {owner}.");
            return Ok(());
        }
        if exe != dir.join(format!("gendox{}", env::consts::EXE_SUFFIX)) {
            return Err("This copy was not installed by the Gendox installer. Use the installer first, or run gendox update --check.".into());
        }
    }
    println!("Installed: {}", env!("CARGO_PKG_VERSION"));
    let mut command = installer();
    if let Some(channel) = channel {
        command.env("GENDOX_CHANNEL", channel);
    }
    let status = command
        .env("GENDOX_INSTALL_DIR", dir)
        .env("GENDOX_CHECK", if check { "1" } else { "0" })
        .status()?;
    if !status.success() {
        return Err("CLI update failed".into());
    }
    Ok(())
}

pub async fn uninstall(purge: bool) -> Result<()> {
    let exe = executable()?;
    if let Some((_, owner)) = manager(&exe) {
        return Err(format!("Uninstall Gendox with {owner}. No CLI data was removed.").into());
    }

    let record = exe.with_file_name(".gendox-install");
    if exe != exe.with_file_name(format!("gendox{}", env::consts::EXE_SUFFIX))
        || record.is_symlink()
        || !record.is_file()
        || !matches!(
            fs::read_to_string(&record)?.trim().split_once(' '),
            Some((env!("CARGO_PKG_VERSION"), "stable" | "beta" | "alpha"))
        )
    {
        return Err(
            "This executable has no matching Gendox installation record. Nothing was removed."
                .into(),
        );
    }

    if purge {
        purge_cli_data().await?;
    }
    remove_executable(&exe)?;
    fs::remove_file(record)?;
    println!("Gendox CLI uninstalled.");
    if !purge {
        println!("Saved credentials, settings and job logs remain on this computer.");
    }
    Ok(())
}

async fn purge_cli_data() -> Result<()> {
    let settings = Settings::new()?;
    let credentials = settings.credentials();
    if credentials.is_symlink() {
        return Err("Refusing to sign out through a linked credentials file.".into());
    }

    // Check jobs and settings directories before changing the shared session.
    let jobs = settings.root.join("jobs");
    let finished = finished_jobs(&jobs)?;
    let preferences =
        ["last-scope", "agent-models", "chat-modes"].map(|name| settings.root.join(name));
    let mut files = vec![credentials.with_file_name("cli-server.json")];
    for dir in &preferences {
        for entry in entries(dir)? {
            let path = entry?.path();
            if path.extension().is_some_and(|ext| ext == "json")
                && path
                    .file_stem()
                    .and_then(|s| s.to_str())
                    .is_some_and(|s| s.len() == 64 && s.bytes().all(|c| c.is_ascii_hexdigit()))
            {
                files.push(path);
            }
        }
    }

    crate::logout(&credentials).await?;
    for dir in finished {
        for name in [
            "events.jsonl",
            "stderr.log",
            "answer.json",
            "stop",
            "job.json",
        ] {
            remove_file(&dir.join(name))?;
        }
        let _ = fs::remove_dir(dir);
    }
    let _ = fs::remove_dir(jobs);
    for file in files {
        remove_file(&file)?;
    }
    for dir in preferences {
        let _ = fs::remove_dir(dir);
    }
    Ok(())
}

// The settings directory may also contain desktop settings or user files.
fn entries(dir: &Path) -> io::Result<impl Iterator<Item = io::Result<fs::DirEntry>>> {
    if dir.is_symlink() {
        return Err(io::Error::other(format!(
            "Refusing to follow {}",
            dir.display()
        )));
    }
    let entries = match fs::read_dir(dir) {
        Ok(entries) => Some(entries),
        Err(e) if e.kind() == io::ErrorKind::NotFound => None,
        Err(e) => return Err(e),
    };
    Ok(entries.into_iter().flatten())
}

// Check all jobs before logging out or removing any files.
fn finished_jobs(root: &Path) -> Result<Vec<PathBuf>> {
    let mut finished = Vec::new();
    for entry in entries(root)? {
        let entry = entry?;
        let id = entry.file_name().to_string_lossy().to_string();
        if !entry.file_type()?.is_dir() || uuid::Uuid::parse_str(&id).is_err() {
            continue;
        }
        let job = jobs::load(&entry.path())?;
        if job.id != id || !job.finished() {
            return Err(
                "Check gendox status and finish or stop background jobs before purging CLI data."
                    .into(),
            );
        }
        finished.push(entry.path());
    }
    Ok(finished)
}

fn remove_file(path: &Path) -> io::Result<()> {
    match fs::remove_file(path) {
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(()),
        result => result,
    }
}

#[cfg(not(windows))]
fn remove_executable(exe: &Path) -> Result<()> {
    Ok(fs::remove_file(exe)?)
}

#[cfg(windows)]
fn remove_executable(exe: &Path) -> Result<()> {
    // Windows locks running executables. Rename this copy so a reinstall is never deleted.
    let retired = exe.with_file_name(format!("gendox-{}.old", uuid::Uuid::new_v4()));
    fs::rename(exe, &retired)?;
    let result = powershell(r#"
        Wait-Process -Id $env:GENDOX_PID -ErrorAction SilentlyContinue
        Remove-Item -LiteralPath $env:GENDOX_RETIRED -Force
        $dir = Split-Path $env:GENDOX_RETIRED
        if ($dir -eq "$env:LOCALAPPDATA\Gendox\bin" -and !(Get-ChildItem -LiteralPath $dir -Force)) {
            $paths = [Environment]::GetEnvironmentVariable('Path', 'User') -split ';'
            if ($paths -contains $dir) {
                [Environment]::SetEnvironmentVariable('Path', ($paths -ne $dir) -join ';', 'User')
            }
        }
    "#)
    .env("GENDOX_PID", std::process::id().to_string())
    .env("GENDOX_RETIRED", &retired)
    .spawn();
    if let Err(error) = result {
        fs::rename(retired, exe)?;
        return Err(error.into());
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn package_managers_own_their_installs() {
        for (path, command) in [
            (
                "/usr/local/Cellar/gendox/1.1/bin/gendox",
                ("brew upgrade gendox", "brew uninstall gendox"),
            ),
            (
                r"C:\Users\Me\AppData\Local\Microsoft\WinGet\Packages\Gendox.CLI\gendox.exe",
                ("winget upgrade Gendox.CLI", "winget uninstall Gendox.CLI"),
            ),
            (
                r"C:\Users\Me\scoop\apps\gendox\current\gendox.exe",
                ("scoop update gendox", "scoop uninstall gendox"),
            ),
        ] {
            assert_eq!(manager(Path::new(path)), Some(command));
        }
        assert_eq!(manager(Path::new("/home/me/.local/bin/gendox")), None);
    }
}
