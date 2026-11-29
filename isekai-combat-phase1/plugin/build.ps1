#!/usr/bin/env pwsh
$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Push-Location $RepoRoot
try {
    if (Test-Path "./gradlew.bat") {
        ./gradlew.bat :plugin:clean :plugin:build :plugin:test
    } else {
        ./gradlew :plugin:clean :plugin:build :plugin:test
    }
} finally {
    Pop-Location
}
