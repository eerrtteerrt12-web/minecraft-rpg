[CmdletBinding()]
param(
    [string]$ServerDir = "C:\마인크래프트 로컬"
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$PluginDir = $PSScriptRoot
$RepoRoot = Split-Path -Parent $PluginDir
$SharedSrcDir = Join-Path $RepoRoot "shared\src\main\java"
$MainSrcDir = Join-Path $PluginDir "src\main\java"
$ResourceDir = Join-Path $PluginDir "src\main\resources"
$BuildDir = Join-Path $PluginDir "build"
$MainClassesDir = Join-Path $BuildDir "classes\main"
$LibsDir = Join-Path $BuildDir "libs"
$OutputJar = Join-Path $LibsDir "IsekaiRpg-0.1.0.jar"

function Resolve-JdkTool {
    param([string]$ToolName)

    if ($env:JAVA_HOME) {
        $candidate = Join-Path $env:JAVA_HOME "bin\$ToolName"
        if (Test-Path -LiteralPath $candidate) {
            return $candidate
        }
    }

    $cmd = Get-Command $ToolName -ErrorAction SilentlyContinue
    if ($cmd) {
        return $cmd.Source
    }

    $deltaBin = "C:\Users\eerrt\AppData\Local\Packages\Microsoft.4297127D64EC6_8wekyb3d8bbwe\LocalCache\Local\runtime\java-runtime-delta\windows-x64\java-runtime-delta\bin"
    $candidate = Join-Path $deltaBin $ToolName
    if (Test-Path -LiteralPath $candidate) {
        return $candidate
    }

    throw "JDK 21 tool '$ToolName' could not be resolved via JAVA_HOME, PATH, or java-runtime-delta."
}

$Javac = Resolve-JdkTool "javac.exe"
$JarTool = Resolve-JdkTool "jar.exe"

$ServerLibDir = Join-Path $ServerDir "libraries"
if (-not (Test-Path -LiteralPath $ServerLibDir)) {
    throw "Offline server libraries directory not found: $ServerLibDir"
}

$JarFiles = Get-ChildItem -LiteralPath $ServerLibDir -Recurse -File -Filter "*.jar" | Sort-Object FullName
$PaperApi = $JarFiles | Where-Object { $_.Name -like "paper-api-*.jar" }
if (-not $PaperApi) {
    throw "paper-api-*.jar not found under $ServerLibDir"
}

$Classpath = ($JarFiles | ForEach-Object { $_.FullName }) -join ";"

function Remove-PathWithRetry {
    param([string]$Path, [int]$MaxAttempts = 6, [int]$DelayMs = 200)
    for ($attempt = 1; $attempt -le $MaxAttempts; $attempt++) {
        if (-not (Test-Path -LiteralPath $Path)) {
            return
        }
        try {
            if ((Get-Item -LiteralPath $Path -Force).PSIsContainer) {
                Remove-Item -LiteralPath $Path -Recurse -Force -ErrorAction Stop
            } else {
                Remove-Item -LiteralPath $Path -Force -ErrorAction Stop
            }
            return
        } catch {
            if ((Test-Path -LiteralPath $Path) -and (Get-Item -LiteralPath $Path -Force -ErrorAction SilentlyContinue).PSIsContainer) {
                try {
                    [System.IO.Directory]::Delete($Path, $true)
                    return
                } catch {
                }
            }
            if ($attempt -ge $MaxAttempts) {
                throw
            }
            Start-Sleep -Milliseconds $DelayMs
        }
    }
}

Remove-PathWithRetry -Path $MainClassesDir
New-Item -ItemType Directory -Path $MainClassesDir -Force | Out-Null
New-Item -ItemType Directory -Path $LibsDir -Force | Out-Null

$JavaSources = @()
if (Test-Path -LiteralPath $SharedSrcDir) {
    $JavaSources += Get-ChildItem -LiteralPath $SharedSrcDir -Recurse -File -Filter "*.java"
}
$JavaSources += Get-ChildItem -LiteralPath $MainSrcDir -Recurse -File -Filter "*.java"
$JavaSources = $JavaSources | Sort-Object FullName
if (-not $JavaSources -or $JavaSources.Count -eq 0) {
    throw "No Java sources found under $MainSrcDir"
}

$MainArgFile = Join-Path $BuildDir "main-sources.txt"
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$QuotedSources = $JavaSources | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' }
[System.IO.File]::WriteAllLines($MainArgFile, $QuotedSources, $Utf8NoBom)

Write-Host "[build.ps1] Compiling $($JavaSources.Count) main source files with $Javac ..."
& $Javac --release 21 -encoding UTF-8 -proc:none -Xlint:unchecked -Xlint:deprecation -cp $Classpath -d $MainClassesDir "@$MainArgFile"
if ($LASTEXITCODE -ne 0) {
    Write-Error "javac failed with exit code $LASTEXITCODE"
    exit $LASTEXITCODE
}

if (Test-Path -LiteralPath $ResourceDir) {
    $Resources = Get-ChildItem -LiteralPath $ResourceDir -Recurse -File
    foreach ($res in $Resources) {
        $rel = $res.FullName.Substring($ResourceDir.Length).TrimStart('\', '/')
        $dest = Join-Path $MainClassesDir $rel
        $destParent = Split-Path -Parent $dest
        if (-not (Test-Path -LiteralPath $destParent)) {
            New-Item -ItemType Directory -Path $destParent -Force | Out-Null
        }
        Copy-Item -LiteralPath $res.FullName -Destination $dest -Force
    }
}

Remove-PathWithRetry -Path $OutputJar

$DeterministicJarDate = if ($env:SOURCE_DATE_EPOCH) {
    [DateTimeOffset]::FromUnixTimeSeconds([long]$env:SOURCE_DATE_EPOCH).UtcDateTime.ToString("yyyy-MM-ddTHH:mm:ssZ")
} else {
    "2026-01-01T00:00:00Z"
}
Write-Host "[build.ps1] Packaging $OutputJar (date=$DeterministicJarDate) ..."
& $JarTool --create --date=$DeterministicJarDate --file $OutputJar -C $MainClassesDir .
if ($LASTEXITCODE -ne 0) {
    Write-Error "jar packaging failed with exit code $LASTEXITCODE"
    exit $LASTEXITCODE
}

if (-not (Test-Path -LiteralPath $OutputJar)) {
    throw "Expected JAR was not created: $OutputJar"
}

Write-Host "[build.ps1] Build succeeded: $OutputJar"
exit 0
