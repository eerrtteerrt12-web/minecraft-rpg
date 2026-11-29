# Opaque-box E2E V1 Combat Test Suite entry point.
# Resolves py -3 (>= 3.10 with PIL + numpy) and JDK 21, then forwards all args to run_e2e_v1_combat.py.

$ErrorActionPreference = "Stop"

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
$env:PYTHONIOENCODING = "utf-8"
$env:PYTHONDONTWRITEBYTECODE = "1"

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RunnerPy = Join-Path $ScriptDir "run_e2e_v1_combat.py"

if (-not (Test-Path -LiteralPath $RunnerPy)) {
    Write-Error "Missing runner script: $RunnerPy"
    exit 2
}

function Resolve-PythonCommand {
    $candidates = @(
        @{ Exe = "py"; Prefix = @("-3", "-B") },
        @{ Exe = "python"; Prefix = @("-B") },
        @{ Exe = "python3"; Prefix = @("-B") }
    )
    foreach ($c in $candidates) {
        $cmd = Get-Command $c.Exe -ErrorAction SilentlyContinue
        if ($null -eq $cmd) { continue }
        try {
            $verCheck = & $cmd.Source @($c.Prefix + @("-c", "import sys, PIL, numpy; print(f'{sys.version_info[0]}.{sys.version_info[1]}'); sys.exit(0 if sys.version_info >= (3, 10) else 1)")) 2>$null
            if ($LASTEXITCODE -eq 0) {
                return @{ Source = $cmd.Source; Prefix = $c.Prefix; Version = ($verCheck | Select-Object -First 1) }
            }
        } catch {
            continue
        }
    }
    return $null
}

function Test-Jdk21Bin {
    param([string]$BinDir)
    if ([string]::IsNullOrWhiteSpace($BinDir)) { return $false }
    $javac = Join-Path $BinDir "javac.exe"
    $jar = Join-Path $BinDir "jar.exe"
    $java = Join-Path $BinDir "java.exe"
    if (-not ((Test-Path -LiteralPath $javac) -and (Test-Path -LiteralPath $jar) -and (Test-Path -LiteralPath $java))) {
        return $false
    }
    try {
        $out = & $javac -version 2>&1
        if ($LASTEXITCODE -eq 0 -and ($out -match "javac\s+(\d+)")) {
            $major = [int]$Matches[1]
            return ($major -ge 21)
        }
    } catch {
        return $false
    }
    return $false
}

function Resolve-Jdk21Bin {
    $candidates = @()
    if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
        $candidates += (Join-Path $env:JAVA_HOME "bin")
    }
    $javacCmd = Get-Command "javac.exe" -ErrorAction SilentlyContinue
    if ($null -eq $javacCmd) {
        $javacCmd = Get-Command "javac" -ErrorAction SilentlyContinue
    }
    if ($null -ne $javacCmd) {
        $candidates += (Split-Path -Parent $javacCmd.Source)
    }
    $mcRuntime = Join-Path $env:USERPROFILE "AppData\Local\Packages\Microsoft.4297127D64EC6_8wekyb3d8bbwe\LocalCache\Local\runtime\java-runtime-delta\windows-x64\java-runtime-delta\bin"
    $candidates += $mcRuntime

    foreach ($dir in $candidates) {
        if (Test-Jdk21Bin -BinDir $dir) {
            return $dir
        }
    }
    return $null
}

$pyInfo = Resolve-PythonCommand
if ($null -eq $pyInfo) {
    Write-Error "Python >= 3.10 with PIL and numpy (py -3) was not found."
    exit 2
}

$jdkBin = Resolve-Jdk21Bin
if ($null -ne $jdkBin) {
    $env:JAVA_BIN = $jdkBin
}

$forwardArgs = @($args)
$hasJavaBinArg = $false
foreach ($a in $forwardArgs) {
    if ($a -eq "--java-bin" -or $a -like "--java-bin=*") {
        $hasJavaBinArg = $true
        break
    }
}

$callArgs = @($pyInfo.Prefix) + @($RunnerPy) + $forwardArgs
if ((-not $hasJavaBinArg) -and (-not [string]::IsNullOrWhiteSpace($jdkBin))) {
    $callArgs += @("--java-bin", $jdkBin)
}

& $pyInfo.Source @callArgs
exit $LASTEXITCODE
