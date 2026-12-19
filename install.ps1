# Kingdom Core: one-click setup for the normal Minecraft Launcher (Windows).
#
# What it does (safe to run again; it only adds what's missing):
#   1. Finds Java 21 (the Minecraft Launcher's own copy, or Java on the PC), or downloads one for itself.
#   2. Installs NeoForge 21.1.268 into the normal .minecraft folder.
#   3. Syncs the Kingdom Core mods into their own folder (%APPDATA%\.kingdom-core), so normal
#      Minecraft and other modpacks are never touched.
#   4. Adds a "Kingdom Core" profile to the Minecraft Launcher, with the right memory.
#   5. Puts a "Kingdom Core" shortcut on the desktop. That shortcut updates the mods to match
#      the server, then opens the Minecraft Launcher. Use it every time you play.
#
# Friends run it from "Install Kingdom Core.bat". Source:
# https://github.com/xelaton/kingdom-core/tree/main/tools/clientpack/windows

param(
    [switch]$Play,                 # update the mods, then open the launcher (what the desktop shortcut does)
    [string]$PackUrl = 'https://raw.githubusercontent.com/xelaton/kingdom-core/pack/pack.toml',
    [switch]$NoGui,                # CI: no progress windows
    [switch]$NoLaunch,             # CI: don't open the Minecraft Launcher
    [switch]$ForceJavaDownload,    # CI: test the Java download path
    [switch]$NoUpdaterSelfUpdate   # CI: use the packwiz-installer.jar already in place (GitHub API limit on shared runners)
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$NeoForge   = '21.1.268'
$VersionId  = "neoforge-$NeoForge"
$ScriptUrl  = 'https://raw.githubusercontent.com/xelaton/kingdom-core/pack/install.ps1'
$Mc         = Join-Path $env:APPDATA '.minecraft'
$GameDir    = Join-Path $env:APPDATA '.kingdom-core'
$Tools      = Join-Path $env:LOCALAPPDATA 'KingdomCore'
$Bootstrap  = 'https://github.com/packwiz/packwiz-installer-bootstrap/releases/latest/download/packwiz-installer-bootstrap.jar'

function Say($text, $color = 'White') { Write-Host $text -ForegroundColor $color }
function Fail($text) {
    Say ''
    Say "Problem: $text" 'Red'
    Say 'Nothing was broken. Fix the above and run it again, or send a screenshot of this window to the server owner.' 'Yellow'
    if ($Play -and -not $NoGui) { Read-Host 'Press Enter to close' | Out-Null }
    exit 1
}
# Runs a program (paths with spaces are fine) and returns its exit code. Its error output is not an error to PowerShell.
# With -LogFile the program's output goes to that file instead of the window (shown only if it fails).
function Invoke-Native($exe, [string[]]$argv, [string]$LogFile) {
    $old = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
    try {
        if ($LogFile) {
            & $exe @argv 2>&1 | ForEach-Object { "$_" } | Set-Content -Path $LogFile -Encoding UTF8
            $code = $LASTEXITCODE
            if ($code -ne 0) { Get-Content $LogFile -Tail 25 | Write-Host }
            return $code
        }
        & $exe @argv 2>&1 | ForEach-Object { "$_" } | Write-Host; return $LASTEXITCODE
    }
    finally { $ErrorActionPreference = $old }
}
function Get-File($url, $dest) {
    for ($i = 1; $i -le 3; $i++) {
        try { Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $dest; return }
        catch { if ($i -eq 3) { throw }; Start-Sleep -Seconds (2 * $i) }
    }
}

# ---- Java 21 ------------------------------------------------------------------
function Test-Java21($exe) {
    if (-not $exe -or -not (Test-Path $exe)) { return $false }
    $old = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
    try {
        $out = & $exe -version 2>&1 | ForEach-Object { "$_" } | Out-String
        return ($out -match 'version "(2[1-9]|[3-9]\d)')
    } catch { return $false } finally { $ErrorActionPreference = $old }
}
function Find-Java {
    if (-not $ForceJavaDownload) {
        $candidates = @()
        # The Minecraft Launcher's own Java (1.21 uses "java-runtime-delta"); MS Store launcher keeps it elsewhere.
        foreach ($root in @((Join-Path $Mc 'runtime'),
                            (Join-Path $env:LOCALAPPDATA 'Packages\Microsoft.4297127D64EC6_8wekyb3d8bbwe\LocalCache\Local\runtime'))) {
            if (Test-Path $root) {
                $candidates += Get-ChildItem -Path $root -Recurse -Filter 'javaw.exe' -ErrorAction SilentlyContinue |
                    ForEach-Object { Join-Path $_.DirectoryName 'java.exe' }
            }
        }
        $candidates += (Join-Path $Tools 'java\bin\java.exe')
        $cmd = Get-Command java -ErrorAction SilentlyContinue
        if ($cmd) { $candidates += $cmd.Source }
        foreach ($c in $candidates) { if (Test-Java21 $c) { return $c } }
    }
    Say 'Downloading Java 21 (one time, about 45 MB)...' 'Cyan'
    New-Item -ItemType Directory -Force -Path $Tools | Out-Null
    $zip = Join-Path $Tools 'java.zip'
    Get-File 'https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jre/hotspot/normal/eclipse' $zip
    $tmp = Join-Path $Tools 'java-tmp'
    if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
    Expand-Archive -Path $zip -DestinationPath $tmp
    $inner = Get-ChildItem $tmp -Directory | Select-Object -First 1
    $dest = Join-Path $Tools 'java'
    if (Test-Path $dest) { Remove-Item -Recurse -Force $dest }
    Move-Item $inner.FullName $dest
    Remove-Item -Recurse -Force $tmp, $zip
    $java = Join-Path $dest 'bin\java.exe'
    if (-not (Test-Java21 $java)) { Fail 'Java 21 could not be set up.' }
    return $java
}

# ---- Minecraft Launcher ----------------------------------------------------------
function Get-ProfileFiles {
    @('launcher_profiles.json', 'launcher_profiles_microsoft_store.json') |
        ForEach-Object { Join-Path $Mc $_ } | Where-Object { Test-Path $_ }
}
function Find-Launcher {
    foreach ($p in @("${env:ProgramFiles(x86)}\Minecraft Launcher\MinecraftLauncher.exe",
                     "$env:ProgramFiles\Minecraft Launcher\MinecraftLauncher.exe",
                     "$env:LOCALAPPDATA\Programs\Minecraft Launcher\MinecraftLauncher.exe")) {
        if (Test-Path $p) { return $p }
    }
    return $null
}
function Open-Launcher {
    if ($NoLaunch) { return }
    $exe = Find-Launcher
    if ($exe) { Start-Process -FilePath $exe; return }
    try {
        # Microsoft Store / Xbox app version
        Start-Process -FilePath 'explorer.exe' -ArgumentList 'shell:AppsFolder\Microsoft.4297127D64EC6_8wekyb3d8bbwe!Minecraft'
    } catch {
        Say 'Open the Minecraft Launcher yourself and pick the "Kingdom Core" profile.' 'Yellow'
    }
}

# ---- Mods (packwiz) --------------------------------------------------------------
function Sync-Mods($java) {
    New-Item -ItemType Directory -Force -Path $GameDir | Out-Null
    $jar = Join-Path $GameDir 'packwiz-installer-bootstrap.jar'
    if (-not (Test-Path $jar)) { Get-File $Bootstrap $jar }
    Say 'Checking the Kingdom Core mods against the server...' 'Cyan'
    $jargs = @('-jar', $jar)
    if ($NoUpdaterSelfUpdate) { $jargs += '--bootstrap-no-update' }
    if ($NoGui) { $jargs += '-g' }
    $jargs += @('-s', 'client', '--title', 'Kingdom Core', $PackUrl)
    Push-Location $GameDir
    try {
        $code = Invoke-Native $java $jargs
        if ($code -ne 0) { throw "updater exit code $code" }
    } finally { Pop-Location }
}

# Checks that every file of the pack is in the game folder (names from the pack's own index).
function Test-Pack {
    $base = $PackUrl.Substring(0, $PackUrl.LastIndexOf('/') + 1)
    $index = (Invoke-WebRequest -UseBasicParsing -Uri ($base + 'index.toml')).Content
    $missing = @()
    foreach ($block in ($index -split '\[\[files\]\]' | Select-Object -Skip 1)) {
        if ($block -notmatch 'file = "([^"]+)"') { continue }
        $path = $Matches[1]
        if ($block -match 'metafile = true') {
            $meta = (Invoke-WebRequest -UseBasicParsing -Uri ($base + $path)).Content
            if ($meta -notmatch 'filename = "([^"]+)"') { continue }
            $file = $Matches[1]
            if ($meta -match '(?s)\[option\].*optional = true') { continue }   # shaders etc. may be unticked
            $path = (Split-Path $path -Parent) + '/' + $file
        }
        if (-not (Test-Path (Join-Path $GameDir $path))) { $missing += $path }
    }
    return $missing
}

# Sync, check, and if anything is missing, forget the updater's cache and sync once more.
function Sync-AndCheck($java) {
    Sync-Mods $java
    $missing = Test-Pack
    if ($missing) {
        Say ('Repairing missing files: ' + ($missing -join ', ')) 'Yellow'
        Remove-Item (Join-Path $GameDir 'packwiz.json') -ErrorAction SilentlyContinue
        Sync-Mods $java
        $missing = Test-Pack
    }
    return $missing
}

# ---- Launcher profile ------------------------------------------------------------
function Get-HeapGB {
    $gb = [math]::Round((Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory / 1GB)
    if ($gb -ge 16) { return 6 } elseif ($gb -ge 12) { return 4 } else { return 3 }
}
function Add-Profile {
    $heap = Get-HeapGB
    $now = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ss.fffZ')
    foreach ($file in Get-ProfileFiles) {
        $json = Get-Content -Raw -Path $file | ConvertFrom-Json
        if (-not $json.profiles) { $json | Add-Member -NotePropertyName profiles -NotePropertyValue ([pscustomobject]@{}) }
        $existing = $json.profiles.'kingdom-core'
        $profile = [pscustomobject]@{
            name          = 'Kingdom Core'
            type          = 'custom'
            lastVersionId = $VersionId
            gameDir       = $GameDir
            javaArgs      = "-Xmx${heap}G -Xms2G -XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200"
            icon          = 'Enchanting_Table'
            created       = if ($existing -and $existing.created) { $existing.created } else { $now }
            lastUsed      = $now   # newest = selected when the launcher opens
        }
        $json.profiles | Add-Member -NotePropertyName 'kingdom-core' -NotePropertyValue $profile -Force
        # The NeoForge installer adds its own "NeoForge" profile that runs from the plain .minecraft folder,
        # without the Kingdom Core mods. Picking it by mistake gives "channel is missing on the client side"
        # on join, so remove it (a backup of the file is kept next to it).
        foreach ($prop in @($json.profiles.PSObject.Properties)) {
            $v = $prop.Value
            if ($prop.Name -ne 'kingdom-core' -and $v.lastVersionId -eq $VersionId -and -not $v.gameDir) {
                $json.profiles.PSObject.Properties.Remove($prop.Name)
            }
        }
        Copy-Item $file "$file.kingdom-backup" -Force
        $text = $json | ConvertTo-Json -Depth 32
        [IO.File]::WriteAllText($file, $text, (New-Object Text.UTF8Encoding $false))
    }
    return $heap
}

function Add-Shortcut {
    $desktop = [Environment]::GetFolderPath('Desktop')
    $ws = New-Object -ComObject WScript.Shell
    $lnk = $ws.CreateShortcut((Join-Path $desktop 'Kingdom Core.lnk'))
    $lnk.TargetPath = "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe"
    $lnk.Arguments = '-NoProfile -ExecutionPolicy Bypass -Command "[Net.ServicePointManager]::SecurityProtocol=''Tls12''; & ([scriptblock]::Create((Invoke-WebRequest -UseBasicParsing ''' + $ScriptUrl + ''').Content)) -Play"'
    $lnk.WorkingDirectory = $GameDir
    $launcher = Find-Launcher
    if ($launcher) { $lnk.IconLocation = "$launcher,0" }
    $lnk.Description = 'Update Kingdom Core to match the server, then open the Minecraft Launcher'
    $lnk.Save()
}

# ==== Main ========================================================================
Say '=== Kingdom Core ===' 'Yellow'
if (-not (Test-Path $Mc) -or -not (Get-ProfileFiles)) {
    Fail 'The Minecraft Launcher has not been set up on this PC yet. Install it from minecraft.net, sign in, open it once, then run this again.'
}

if (-not $Play -and (Get-Process -Name 'MinecraftLauncher', 'Minecraft' -ErrorAction SilentlyContinue)) {
    Say 'Close the Minecraft Launcher first (it would undo the new profile). Waiting for it to close...' 'Yellow'
    while (Get-Process -Name 'MinecraftLauncher', 'Minecraft' -ErrorAction SilentlyContinue) { Start-Sleep 2 }
}

try { $java = Find-Java } catch { Fail "Couldn't get Java 21: $($_.Exception.Message)" }

if ($Play) {
    # Never open the launcher with mods that don't match the server: the server would only refuse the
    # join with "channel is missing on the client side". Try again a few times, then say what's wrong.
    $missing = $null; $err = $null
    for ($try = 1; $try -le 3; $try++) {
        try { $err = $null; $missing = Sync-AndCheck $java; if (-not $missing) { break } }
        catch { $err = $_.Exception.Message }
        if ($try -lt 3) { Say "Update didn't finish, trying again ($try of 3)..." 'Yellow'; Start-Sleep 5 }
    }
    if ($err) { Fail "Couldn't update the mods to match the server ($err). Check your internet, then start from the Kingdom Core shortcut again." }
    if ($missing) { Fail ("These mods are missing: " + ($missing -join ', ') + '. Check your internet (or antivirus) and try again.') }
    Say 'Mods are up to date.' 'Green'
    Add-Profile | Out-Null
    Open-Launcher
    exit 0
}

# NeoForge
$versionJson = Join-Path $Mc "versions\$VersionId\$VersionId.json"
if (Test-Path $versionJson) {
    Say "NeoForge $NeoForge is already installed." 'Green'
} else {
    Say "Installing NeoForge $NeoForge (one time, a minute or two)..." 'Cyan'
    New-Item -ItemType Directory -Force -Path $Tools | Out-Null
    $inst = Join-Path $Tools "neoforge-$NeoForge-installer.jar"
    try { Get-File "https://maven.neoforged.net/releases/net/neoforged/neoforge/$NeoForge/neoforge-$NeoForge-installer.jar" $inst }
    catch { Fail "Couldn't download NeoForge: $($_.Exception.Message)" }
    Push-Location $Tools
    try { $code = Invoke-Native $java @('-jar', $inst, '--install-client', $Mc) (Join-Path $Tools 'neoforge-install.log') } finally { Pop-Location }
    if ($code -ne 0 -or -not (Test-Path $versionJson)) { Fail 'The NeoForge installer did not finish.' }
    Remove-Item -Force $inst, "$inst.log" -ErrorAction SilentlyContinue
    Say 'NeoForge installed.' 'Green'
}

# Mods
try { $missing = Sync-AndCheck $java } catch { Fail "Couldn't download the mods: $($_.Exception.Message)" }
if ($missing) { Fail ("These mods didn't download: " + ($missing -join ', ') + '. Check your internet (or antivirus) and run this again.') }
Say 'Mods installed and checked.' 'Green'

# Profile + shortcut
try { $heap = Add-Profile } catch { Fail "Couldn't add the launcher profile: $($_.Exception.Message). Close the Minecraft Launcher and run this again." }
Say "Added the 'Kingdom Core' profile to the Minecraft Launcher ($heap GB of memory)." 'Green'
try { Add-Shortcut; Say "Added a 'Kingdom Core' shortcut to your desktop." 'Green' }
catch { Say "Couldn't add the desktop shortcut: $($_.Exception.Message)" 'Yellow' }

Say ''
Say 'All set!' 'Green'
Say ' - From now on, start the game with the "Kingdom Core" shortcut on your desktop.' 'White'
Say '   It updates the mods to match the server, then opens the Minecraft Launcher.' 'White'
Say ' - In the launcher, make sure "Kingdom Core" is picked next to the Play button.' 'White'
Say ' - In game: Multiplayer, then Kingdom Core is already in the list.' 'White'
Open-Launcher
exit 0
