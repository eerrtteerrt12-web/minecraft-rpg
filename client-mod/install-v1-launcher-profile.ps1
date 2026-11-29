[CmdletBinding()]
param(
    [string]$GameDir = "C:\마인크래프트 로컬\v1-client-user",
    [string]$FabricLoaderVersion = "0.20.1",
    [string]$FabricApiVersion = "0.136.1+1.21.8",
    [string]$McVersion = "1.21.8"
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$ScriptDir = $PSScriptRoot
$ModJarSrc = Join-Path $ScriptDir "build\libs\isekai-combat-client-0.1.0.jar"
if (-not (Test-Path -LiteralPath $ModJarSrc)) {
    throw "Built mod JAR not found: $ModJarSrc. Run '.\gradlew.bat build' first."
}

$McRoot = Join-Path $env:APPDATA ".minecraft"
$ProfilesPath = Join-Path $McRoot "launcher_profiles.json"
if (-not (Test-Path -LiteralPath $ProfilesPath)) {
    throw "Minecraft launcher_profiles.json not found at $ProfilesPath"
}

# Strict safety check: refuse to mutate launcher_profiles.json while Minecraft Launcher or Client is running
$runningMc = Get-CimInstance Win32_Process -ErrorAction SilentlyContinue | Where-Object {
    $_.Name -match "Minecraft" -or ($_.Name -match "java" -and $_.CommandLine -match "\.minecraft")
}
if ($runningMc) {
    $pids = ($runningMc | ForEach-Object { "$($_.Name) (PID $($_.ProcessId))" }) -join ", "
    throw "Refusing to modify launcher_profiles.json while Minecraft Launcher/Client is running: $pids. Close Minecraft Launcher first, then re-run this script."
}

function Resolve-JavaExe {
    if ($env:JAVA_HOME) {
        $p = Join-Path $env:JAVA_HOME "bin\java.exe"
        if (Test-Path -LiteralPath $p) { return $p }
    }
    $delta = "C:\Users\eerrt\AppData\Local\Packages\Microsoft.4297127D64EC6_8wekyb3d8bbwe\LocalCache\Local\runtime\java-runtime-delta\windows-x64\java-runtime-delta\bin\java.exe"
    if (Test-Path -LiteralPath $delta) { return $delta }
    $cmd = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    throw "Java 21 executable not found."
}

$JavaExe = Resolve-JavaExe

# Stage isolated gameDir and mods/ (never touching %APPDATA%\.minecraft\mods)
$CacheDir = Join-Path $GameDir "cache"
$ModsDir = Join-Path $GameDir "mods"
New-Item -ItemType Directory -Path $CacheDir -Force | Out-Null
New-Item -ItemType Directory -Path $ModsDir -Force | Out-Null

$InstallerJar = Join-Path $CacheDir "fabric-installer-1.1.2.jar"
if (-not (Test-Path -LiteralPath $InstallerJar)) {
    Write-Host "Downloading Fabric Installer 1.1.2..."
    Invoke-WebRequest -Uri "https://maven.fabricmc.net/net/fabricmc/fabric-installer/1.1.2/fabric-installer-1.1.2.jar" -OutFile $InstallerJar
}

$FabricApiJar = Join-Path $ModsDir "fabric-api-$FabricApiVersion.jar"
if (-not (Test-Path -LiteralPath $FabricApiJar)) {
    Write-Host "Downloading Fabric API $FabricApiVersion..."
    $encodedVer = $FabricApiVersion.Replace("+", "%2B")
    Invoke-WebRequest -Uri "https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/$encodedVer/fabric-api-$encodedVer.jar" -OutFile $FabricApiJar
}

Copy-Item -LiteralPath $ModJarSrc -Destination (Join-Path $ModsDir "isekai-combat-client-0.1.0.jar") -Force

$VersionId = "fabric-loader-$FabricLoaderVersion-$McVersion"
$VersionDir = Join-Path $McRoot "versions\$VersionId"
if (-not (Test-Path -LiteralPath (Join-Path $VersionDir "$VersionId.json"))) {
    Write-Host "Installing Fabric Loader $FabricLoaderVersion for MC $McVersion into .minecraft\versions (-noprofile)..."
    & $JavaExe -jar $InstallerJar client -mcversion $McVersion -loader $FabricLoaderVersion -dir $McRoot -noprofile
    if ($LASTEXITCODE -ne 0) {
        throw "fabric-installer exited with code $LASTEXITCODE"
    }
}

# Backup and update launcher_profiles.json cleanly
$BackupPath = "$ProfilesPath.bak-before-v1"
if (-not (Test-Path -LiteralPath $BackupPath)) {
    Copy-Item -LiteralPath $ProfilesPath -Destination $BackupPath -Force
}

$json = Get-Content -LiteralPath $ProfilesPath -Raw -Encoding UTF8 | ConvertFrom-Json
if (-not $json.profiles) {
    throw "Invalid launcher_profiles.json structure: missing 'profiles'."
}

$nowIso = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ss.000Z")
$profileObj = [ordered]@{
    name = "V1 Combat (Fabric 1.21.8)"
    type = "custom"
    created = $nowIso
    lastUsed = $nowIso
    icon = "Iron_Sword"
    lastVersionId = $VersionId
    gameDir = $GameDir
    javaArgs = "-Xmx2G -XX:+UnlockExperimentalVMOptions -XX:+UseG1GC"
}

$json.profiles | Add-Member -NotePropertyName "v1_combat_fabric_1_21_8" -NotePropertyValue ([PSCustomObject]$profileObj) -Force
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText($ProfilesPath, ($json | ConvertTo-Json -Depth 16), $utf8NoBom)

Write-Host "Installed isolated profile 'V1 Combat (Fabric 1.21.8)' -> gameDir: $GameDir"
Write-Host "Mods staged in $ModsDir (original %APPDATA%\.minecraft\mods untouched)."
