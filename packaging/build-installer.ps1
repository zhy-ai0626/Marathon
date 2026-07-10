# Builds a native Windows installer for YCOM with jpackage.
# Usage: powershell -ExecutionPolicy Bypass -File packaging\build-installer.ps1 [-Type msi|exe|app-image]
# msi/exe require the WiX Toolset (https://wixtoolset.org) on PATH.
param(
    [string]$Type = "msi"
)

$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

$Name = "YCOM"
$Version = "2.0.0"
$MainJar = "YCOM-$Version.jar"

if (-not (Get-Command jpackage -ErrorAction SilentlyContinue)) {
    Write-Error "jpackage not found on PATH (requires JDK 17+)"
}

Write-Host "==> Staging application jars (mvn -Pinstaller package)"
& .\mvnw.cmd -q -Pinstaller -DskipTests package
if ($LASTEXITCODE -ne 0) { Write-Error "Maven staging failed" }

if (-not (Test-Path "target\installer-input\$MainJar")) {
    Write-Error "target\installer-input\$MainJar was not produced"
}

Write-Host "==> Running jpackage (type: $Type)"
if (Test-Path dist) { Remove-Item -Recurse -Force dist }
New-Item -ItemType Directory -Path dist | Out-Null

& jpackage `
    --type $Type `
    --name $Name `
    --app-version $Version `
    --vendor "YCOM Team" `
    --input target\installer-input `
    --main-jar $MainJar `
    --main-class Launcher `
    --java-options "--enable-native-access=ALL-UNNAMED" `
    --win-menu `
    --win-shortcut `
    --win-dir-chooser `
    --dest dist
if ($LASTEXITCODE -ne 0) { Write-Error "jpackage failed" }

Write-Host "==> Done:"
Get-ChildItem dist
