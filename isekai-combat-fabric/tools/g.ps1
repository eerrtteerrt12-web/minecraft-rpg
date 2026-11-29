# 빌드 도우미: 한글 경로 문제를 피하려고 I: 드라이브(subst)에서 gradle을 실행한다.
# 사용: powershell -File tools\g.ps1 :plugin:build :plugin:test
param([Parameter(ValueFromRemainingArguments = $true)][string[]]$GradleArgs)
$ErrorActionPreference = "Continue"
$proj = "C:\Users\eerrt\OneDrive\Documents\마인크래프트\isekai-combat-phase1"
if (-not (Test-Path "I:\gradlew.bat")) { subst I: $proj | Out-Null }
$env:JAVA_HOME = "C:\Users\eerrt\curseforge\minecraft\Install\runtime\java-runtime-delta\windows-x64\java-runtime-delta"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
Push-Location "I:\"
try {
    & .\gradlew.bat --no-daemon --console=plain --project-cache-dir C:/isekai-build/.gradle-project @GradleArgs
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
