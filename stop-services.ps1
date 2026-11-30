<#
.SYNOPSIS
    Convenience wrapper: .\service-manager.ps1 stop
#>

& (Join-Path $PSScriptRoot "service-manager.ps1") stop @args