# irm https://app.gendox.dev/install.ps1 | iex
# gendox update runs this same script from the installed binary.
& {
    $ErrorActionPreference = 'Stop'
    $ProgressPreference = 'SilentlyContinue'
    $dir = $env:GENDOX_INSTALL_DIR
    if (!$dir) { $dir = Join-Path $env:LOCALAPPDATA 'Gendox\bin' }
    $exe = Join-Path $dir 'gendox.exe'
    $record = Join-Path $dir '.gendox-install'
    $current = $null
    $saved = 'stable'
    $pattern = '^([0-9]+\.[0-9]+\.[0-9]+)(?:-(alpha|beta)\.([0-9]+))?$'
    foreach ($file in $exe,$record) {
        $item = Get-Item -LiteralPath $file -Force -ErrorAction SilentlyContinue
        if ($item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw "Expected a regular file at $file."
        }
    }
    $replacing = Test-Path -LiteralPath $exe
    if ($replacing) {
        if (Test-Path -LiteralPath $record) {
            $current,$saved = (Get-Content -LiteralPath $record -Raw).Trim() -split ' ',2
            if ($current -cnotmatch $pattern -or $saved -cnotin 'stable','beta','alpha') {
                throw "Invalid installation record at $record."
            }
        } elseif ($env:GENDOX_CHECK -ne '1') {
            throw "Unmanaged installation at $exe. Update it with its original installer."
        }
    }
    $channel = $env:GENDOX_CHANNEL
    if (!$channel) { $channel = $saved }
    if ($channel -cnotin 'stable','beta','alpha') { throw "Unknown channel: $channel" }

    $arch = $env:PROCESSOR_ARCHITEW6432
    if (!$arch) { $arch = $env:PROCESSOR_ARCHITECTURE }
    $cpu = switch ($arch) {
        'AMD64' { 'x86_64' }
        'ARM64' { 'aarch64' }
        default { throw "Unsupported architecture: $arch" }
    }
    $suffix = "$cpu-pc-windows-msvc.zip"
    $repo = 'ctrl-space-labs/gendox-core'
    $releases = "https://github.com/$repo/releases"

    # Windows PowerShell 5 has no SemVer type. Sort base version, stability and sequence separately.
    function VersionKey($value) {
        if ($value -cnotmatch $pattern) { throw 'Invalid Gendox version.' }
        $rank = switch ($Matches[2]) { 'alpha' { 1 } 'beta' { 2 } default { 3 } }
        $base = [version]$Matches[1]
        '{0:D10}.{1:D10}.{2:D10}.{3}.{4:D10}' -f $base.Major,$base.Minor,$base.Build,$rank,([long]$Matches[3])
    }

    $temp = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
    New-Item -ItemType Directory -Path $temp | Out-Null
    try {
        $sums = Join-Path $temp 'SHA256SUMS'
        $version = $env:GENDOX_VERSION -creplace '^v',''
        if (!$version -and $channel -eq 'stable') {
            Invoke-WebRequest -UseBasicParsing -Uri "$releases/latest/download/SHA256SUMS" -OutFile $sums
            foreach ($line in Get-Content $sums) {
                if ($line -match "\s+gendox-cli-([0-9.]+)-$([regex]::Escape($suffix))$") { $version = $Matches[1] }
            }
        } elseif (!$version) {
            $page = 1
            do {
                $items = Invoke-RestMethod -Uri "https://api.github.com/repos/$repo/releases?per_page=100&page=$page"
                foreach ($item in $items) {
                    $v = $item.tag_name -creplace '^v',''
                    if ($item.draft -or $item.tag_name -cnotlike 'v*' -or $v -cnotmatch $pattern) { continue }
                    if ($item.prerelease -ne $v.Contains('-')) { continue }
                    if ($channel -eq 'beta' -and $v.Contains('-alpha.')) { continue }
                    if ($item.assets.name -cnotcontains 'SHA256SUMS') { continue }
                    if ($item.assets.name -cnotcontains "gendox-cli-$v-$suffix") { continue }
                    if (!$version -or (VersionKey $v) -gt (VersionKey $version)) { $version = $v }
                }
                $page++
            } while ($items.Count -eq 100)
        }
        if (!$version) { throw "No $channel CLI published for $cpu." }
        $key = VersionKey $version
        Write-Output "Gendox ${channel}: $version ($cpu)"
        if ($env:GENDOX_CHECK -eq '1') { return }
        if ($current -and (VersionKey $current) -ge $key) {
            Write-Output "Keeping installed version $current."
            if ($channel -ne $saved) { Set-Content -LiteralPath $record -Value "$current $channel" -Encoding ASCII }
            return
        }

        $base = "$releases/download/v$version"
        $name = "gendox-cli-$version-$suffix"
        $archive = Join-Path $temp $name
        if (!(Test-Path $sums)) { Invoke-WebRequest -UseBasicParsing -Uri "$base/SHA256SUMS" -OutFile $sums }
        $expected = @(foreach ($line in Get-Content $sums) {
            $hash,$file = $line -split '\s+',2
            if ($file -ceq $name) { $hash }
        })
        if ($expected.Count -ne 1) { throw "Missing or duplicate checksum for $name." }
        Invoke-WebRequest -UseBasicParsing -Uri "$base/$name" -OutFile $archive
        if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ne $expected[0]) { throw 'Checksum mismatch.' }
        Expand-Archive -LiteralPath $archive -DestinationPath $temp
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
        # A running Windows executable can be renamed, but cannot be overwritten.
        $backupName = "gendox-$([guid]::NewGuid()).old"
        $backup = Join-Path $dir $backupName
        if ($replacing) { Move-Item -LiteralPath $exe -Destination $backup }
        try { Move-Item -LiteralPath (Join-Path $temp 'gendox.exe') -Destination $exe }
        catch {
            if ($replacing) { Move-Item -LiteralPath $backup -Destination $exe }
            throw
        }
        Set-Content -LiteralPath $record -Value "$version $channel" -Encoding ASCII
        if ($replacing) {
            try { Remove-Item -LiteralPath $backup -Force }
            catch {
                # The calling CLI exits as soon as this installer returns.
                $cleanup = "1..30 | ForEach-Object { Start-Sleep 1; try { Remove-Item -LiteralPath '$backupName' -Force -ErrorAction Stop; exit } catch {} }"
                Start-Process powershell.exe -WorkingDirectory $dir -WindowStyle Hidden -ArgumentList '-NoProfile','-NonInteractive','-Command',$cleanup
            }
        }
        if (!$env:GENDOX_INSTALL_DIR) {
            $userPath = [Environment]::GetEnvironmentVariable('Path', 'User')
            if ($dir -notin ($userPath -split ';')) {
                [Environment]::SetEnvironmentVariable('Path', "$dir;$userPath", 'User')
                Write-Output 'Open a new terminal to run gendox.'
            }
        }
        Write-Output "Installed $exe"
    } finally { Remove-Item -LiteralPath $temp -Recurse -Force }
}
