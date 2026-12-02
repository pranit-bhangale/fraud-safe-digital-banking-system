#!/usr/bin/env pwsh
# key-pilot.ps1 - PowerShell entry point for key-pilot RSA key management tool

$scriptDir = Split-Path $MyInvocation.MyCommand.Definition -Parent
$projectRoot = $scriptDir

# Set Python path
if (-not $env:PYTHONPATH) {
    $env:PYTHONPATH = Join-Path $scriptDir "src"
}

# Check for venv python
$venvPython = Join-Path $projectRoot ".venv/bin/python"
if (-not (Test-Path $venvPython)) {
    $venvPython = Join-Path $projectRoot ".venv/Scripts/python.exe"
}

if (Test-Path $venvPython) {
    & $venvPython "$scriptDir/main.py" @args
} else {
    python $scriptDir/main.py @args
}