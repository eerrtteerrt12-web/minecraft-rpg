[CmdletBinding()]
param(
    [string]$ServerDir = "C:\마인크래프트 로컬"
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$PluginDir = $PSScriptRoot
$BuildScript = Join-Path $PluginDir "build.ps1"
$TestSrcDir = Join-Path $PluginDir "src\test\java"
$TestResDir = Join-Path $PluginDir "src\test\resources"
$BuildDir = Join-Path $PluginDir "build"
$MainClassesDir = Join-Path $BuildDir "classes\main"
$TestClassesDir = Join-Path $BuildDir "classes\test"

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

function Copy-DirWithRetry {
    param([string]$Source, [string]$Destination, [int]$MaxAttempts = 3, [int]$DelayMs = 250)
    for ($attempt = 1; $attempt -le $MaxAttempts; $attempt++) {
        try {
            Remove-PathWithRetry -Path $Destination
            Copy-Item -LiteralPath $Source -Destination $Destination -Recurse -Force -ErrorAction Stop
            return
        } catch {
            if ($attempt -ge $MaxAttempts) {
                throw
            }
            Start-Sleep -Milliseconds $DelayMs
        }
    }
}

& $BuildScript -ServerDir $ServerDir
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

$Sentinels = @(
    (Join-Path $MainClassesDir "com\isekai\rpg\defense\UnifiedDefenseService.class"),
    (Join-Path $MainClassesDir "com\isekai\combat\shared\joint\JointMotionSchema.class")
)
for ($poll = 1; $poll -le 10; $poll++) {
    $allReadable = $true
    foreach ($s in $Sentinels) {
        if (-not (Test-Path -LiteralPath $s)) {
            $allReadable = $false
            break
        }
        try {
            $fs = [System.IO.File]::OpenRead($s)
            $fs.Dispose()
        } catch {
            $allReadable = $false
            break
        }
    }
    if ($allReadable) {
        break
    }
    Start-Sleep -Milliseconds 200
}
Start-Sleep -Milliseconds 250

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

    throw "JDK 21 tool '$ToolName' could not be resolved."
}

$Javac = Resolve-JdkTool "javac.exe"
$Java = Resolve-JdkTool "java.exe"

$ServerLibDir = Join-Path $ServerDir "libraries"
$JarFiles = Get-ChildItem -LiteralPath $ServerLibDir -Recurse -File -Filter "*.jar" | Sort-Object FullName
$LibClasspath = ($JarFiles | ForEach-Object { $_.FullName }) -join ";"

Remove-PathWithRetry -Path $TestClassesDir
New-Item -ItemType Directory -Path $TestClassesDir -Force | Out-Null

$TestSources = Get-ChildItem -LiteralPath $TestSrcDir -Recurse -File -Filter "*.java" | Sort-Object FullName
if (-not $TestSources -or $TestSources.Count -eq 0) {
    throw "No test sources found under $TestSrcDir"
}

$TestArgFile = Join-Path $BuildDir "test-sources.txt"
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$QuotedTests = $TestSources | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' }
[System.IO.File]::WriteAllLines($TestArgFile, $QuotedTests, $Utf8NoBom)

$CompileCp = "$MainClassesDir;$LibClasspath"
Write-Host "[test.ps1] Compiling $($TestSources.Count) test source files ..."
& $Javac --release 21 -encoding UTF-8 -proc:none -Xlint:unchecked -Xlint:deprecation -cp $CompileCp -d $TestClassesDir "@$TestArgFile"
if ($LASTEXITCODE -ne 0) {
    Write-Warning "[test.ps1] Test javac failed with exit code $LASTEXITCODE; retrying once after OneDrive settle ..."
    Start-Sleep -Milliseconds 600
    Remove-PathWithRetry -Path $TestClassesDir
    New-Item -ItemType Directory -Path $TestClassesDir -Force | Out-Null
    & $Javac --release 21 -encoding UTF-8 -proc:none -Xlint:unchecked -Xlint:deprecation -cp $CompileCp -d $TestClassesDir "@$TestArgFile"
}
if ($LASTEXITCODE -ne 0) {
    Write-Error "Test compilation failed with exit code $LASTEXITCODE"
    exit $LASTEXITCODE
}

if (Test-Path -LiteralPath $TestResDir) {
    $TestResources = Get-ChildItem -LiteralPath $TestResDir -Recurse -File
    foreach ($res in $TestResources) {
        $rel = $res.FullName.Substring($TestResDir.Length).TrimStart('\', '/')
        $dest = Join-Path $TestClassesDir $rel
        $destParent = Split-Path -Parent $dest
        if (-not (Test-Path -LiteralPath $destParent)) {
            New-Item -ItemType Directory -Path $destParent -Force | Out-Null
        }
        Copy-Item -LiteralPath $res.FullName -Destination $dest -Force
    }
}

$M2OnlyMainDir = Join-Path $BuildDir "classes\main-m2-only"
Copy-DirWithRetry -Source $MainClassesDir -Destination $M2OnlyMainDir
$HookServiceFile = Join-Path $M2OnlyMainDir "META-INF\services\com.isekai.rpg.core.RpgModuleHook"
Remove-PathWithRetry -Path $HookServiceFile

$M2RunCp = "$TestClassesDir;$M2OnlyMainDir;$LibClasspath"
Write-Host "[test.ps1] Executing M2 suite com.isekai.rpg.AllTestsRunner (staged M2-only classpath) ..."
& $Java "-Dfile.encoding=UTF-8" "-Dsun.stdout.encoding=UTF-8" "-Dsun.stderr.encoding=UTF-8" -cp $M2RunCp com.isekai.rpg.AllTestsRunner
if ($LASTEXITCODE -ne 0) {
    Write-Error "M2 unit tests failed with exit code $LASTEXITCODE"
    exit $LASTEXITCODE
}

$M3RunCp = "$TestClassesDir;$MainClassesDir;$LibClasspath"
Write-Host "[test.ps1] Executing M3 suite com.isekai.rpg.M3AllTestsRunner (full classpath with ServiceLoader) ..."
& $Java "-Dfile.encoding=UTF-8" "-Dsun.stdout.encoding=UTF-8" "-Dsun.stderr.encoding=UTF-8" -cp $M3RunCp com.isekai.rpg.M3AllTestsRunner
if ($LASTEXITCODE -ne 0) {
    Write-Error "M3 unit tests failed with exit code $LASTEXITCODE"
    exit $LASTEXITCODE
}

exit 0
