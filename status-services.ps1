<#
.SYNOPSIS
    Convenience wrapper: .\service-manager.ps1 status
#>

& (Join-Path $PSScriptRoot "service-manager.ps1") status @args