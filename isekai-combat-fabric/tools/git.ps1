# 로컬 체크포인트용 git (JGit). 사용: powershell -File tools\git.ps1 status
param([Parameter(ValueFromRemainingArguments = $true)][string[]]$GitArgs)
$proj = "C:\Users\eerrt\OneDrive\Documents\마인크래프트\isekai-combat-phase1"
if (-not (Test-Path "I:\gradlew.bat")) { subst I: $proj | Out-Null }
$java = "C:\Users\eerrt\curseforge\minecraft\Install\runtime\java-runtime-delta\windows-x64\java-runtime-delta\bin\java.exe"
Push-Location "I:\"
try {
    & $java -cp "C:\isekai-build\jgit\*" org.eclipse.jgit.pgm.Main @GitArgs 2>$null
} finally { Pop-Location }
