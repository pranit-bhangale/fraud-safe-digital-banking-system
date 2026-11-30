<#
.SYNOPSIS
    Service Manager - Main entry point (project root wrapper).

.DESCRIPTION
    Forwards commands to bootstrap/ps-service-manager/service-manager.ps1

.EXAMPLE
    .\service-manager.ps1 start

.EXAMPLE
    .\service-manager.ps1 stop

.EXAMPLE
    .\service-manager.ps1 status

.EXAMPLE
    .\service-manager.ps1 restart

.EXAMPLE
    .\service-manager.ps1 logs user-service

.EXAMPLE
    .\service-manager.ps1 logs -Follow
#>

param(
    [Parameter(Mandatory=$true, Position=0)]
    [ValidateSet('start', 'stop', 'restart', 'status', 'logs')]
    [string]$Command,

    [Parameter(Mandatory=$false, ValueFromRemainingArguments=$true)]
    [string[]]$RemainingArgs
)

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Definition
$managerScript = Join-Path $scriptDir "bootstrap\ps-service-manager\service-manager.ps1"

if (-not (Test-Path $managerScript)) {
    Write-Error "Service manager not found at $managerScript"
    exit 1
}

# Forward all arguments
& $managerScript -Command $Command -RemainingArgs $RemainingArgs