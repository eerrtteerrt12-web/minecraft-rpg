[CmdletBinding()]
param(
    [string]$GameDir = "C:\마인크래프트 로컬\v1-client-user",
    [string]$ServerAddress = "127.0.0.1:25567",
    [string]$Username = "Player",
    [string]$Uuid = "00000000-0000-0000-0000-000000000000",
    [string]$AccessToken = "0",
    [string]$UserType = "legacy",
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
$VanillaJsonPath = Join-Path $McRoot "versions\$McVersion\$McVersion.json"
$VanillaJarPath = Join-Path $McRoot "versions\$McVersion\$McVersion.jar"
if (-not (Test-Path -LiteralPath $VanillaJsonPath) -or -not (Test-Path -LiteralPath $VanillaJarPath)) {
    throw "Minecraft $McVersion base version not found in $McRoot\versions\$McVersion"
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
$ModsDir = Join-Path $GameDir "mods"
$NativesDir = Join-Path $GameDir "natives"
$LibCacheDir = Join-Path $GameDir "fabric-libs"
New-Item -ItemType Directory -Path $ModsDir -Force | Out-Null
New-Item -ItemType Directory -Path $NativesDir -Force | Out-Null
New-Item -ItemType Directory -Path $LibCacheDir -Force | Out-Null

# Stage mods
$FabricApiJar = Join-Path $ModsDir "fabric-api-$FabricApiVersion.jar"
if (-not (Test-Path -LiteralPath $FabricApiJar)) {
    Invoke-WebRequest -Uri "https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/$FabricApiVersion/fabric-api-$FabricApiVersion.jar" -OutFile $FabricApiJar
}
Copy-Item -LiteralPath $ModJarSrc -Destination (Join-Path $ModsDir "isekai-combat-client-0.1.0.jar") -Force

# Copy LWJGL natives if present in .minecraft\bin
$NativesSrc = Join-Path $McRoot "bin\85749ddd9def8db6eb9314e991f60be987676670"
if (Test-Path -LiteralPath $NativesSrc) {
    Get-ChildItem -LiteralPath $NativesSrc -Filter "*.dll" | ForEach-Object {
        Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $NativesDir $_.Name) -Force
    }
}

# Fetch Fabric loader profile JSON into isolated cache
$FabricProfilePath = Join-Path $LibCacheDir "fabric-profile.json"
if (-not (Test-Path -LiteralPath $FabricProfilePath)) {
    Invoke-WebRequest -Uri "https://meta.fabricmc.net/v2/versions/loader/$McVersion/$FabricLoaderVersion/profile/json" -OutFile $FabricProfilePath
}

$fabricMeta = Get-Content -LiteralPath $FabricProfilePath -Raw -Encoding UTF8 | ConvertFrom-Json
$vanillaMeta = Get-Content -LiteralPath $VanillaJsonPath -Raw -Encoding UTF8 | ConvertFrom-Json

$classpath = New-Object System.Collections.Generic.List[string]
$seenGroupArtifact = New-Object 'System.Collections.Generic.HashSet[string]'

foreach ($lib in $fabricMeta.libraries) {
    $parts = $lib.name.Split(":")
    $seenGroupArtifact.Add("$($parts[0]):$($parts[1])") | Out-Null
    $groupPath = $parts[0].Replace(".", "/")
    $artifact = $parts[1]
    $ver = $parts[2]
    $rel = "$groupPath/$artifact/$ver/$artifact-$ver.jar"
    $localMcLib = Join-Path $McRoot ("libraries\" + $rel.Replace("/", "\"))
    $cachedLib = Join-Path $LibCacheDir ($rel.Replace("/", "\"))
    if (Test-Path -LiteralPath $localMcLib) {
        $classpath.Add($localMcLib)
    } else {
        if (-not (Test-Path -LiteralPath $cachedLib)) {
            New-Item -ItemType Directory -Path (Split-Path -Parent $cachedLib) -Force | Out-Null
            $baseUrl = if ($lib.url) { $lib.url.TrimEnd("/") } else { "https://maven.fabricmc.net" }
            Invoke-WebRequest -Uri "$baseUrl/$rel" -OutFile $cachedLib
        }
        $classpath.Add($cachedLib)
    }
}

foreach ($lib in $vanillaMeta.libraries) {
    if ($lib.rules) {
        $allow = $false
        foreach ($r in $lib.rules) {
            if ($r.action -eq "allow" -and $r.os.name -eq "windows" -and ($null -eq $r.os.arch -or $r.os.arch -eq "x86_64")) {
                $allow = $true
            }
        }
        if (-not $allow) { continue }
    }
    if ($lib.name.EndsWith("natives-windows-arm64") -or $lib.name.EndsWith("natives-windows-x86")) { continue }
    $vparts = $lib.name.Split(":")
    if ($vparts.Length -ge 2 -and $seenGroupArtifact.Contains("$($vparts[0]):$($vparts[1])")) { continue }
    $art = $lib.downloads.artifact
    if ($art) {
        $p = Join-Path $McRoot ("libraries\" + $art.path.Replace("/", "\"))
        if (Test-Path -LiteralPath $p) { $classpath.Add($p) }
    }
}
$classpath.Add($VanillaJarPath)

$cpString = ($classpath | Select-Object -Unique) -join [System.IO.Path]::PathSeparator
$argsList = @(
    "-Xms512M",
    "-Xmx2G",
    "-DFabricMcEmu= net.minecraft.client.main.Main ",
    "-Djava.library.path=$NativesDir",
    "-Dorg.lwjgl.system.SharedLibraryExtractPath=$NativesDir",
    "-cp", $cpString,
    $fabricMeta.mainClass,
    "--username", $Username,
    "--version", $fabricMeta.id,
    "--gameDir", $GameDir,
    "--assetsDir", (Join-Path $McRoot "assets"),
    "--assetIndex", $vanillaMeta.assetIndex.id,
    "--uuid", $Uuid,
    "--accessToken", $AccessToken,
    "--userType", $UserType,
    "--versionType", "release",
    "--width", "1280",
    "--height", "720"
)
if ($ServerAddress) {
    $argsList += @("--quickPlayMultiplayer", $ServerAddress)
}

Write-Host "Launching isolated Fabric $McVersion client ($Username -> $ServerAddress) in $GameDir..."
& $JavaExe @argsList
