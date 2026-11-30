<#
.SYNOPSIS
    Convenience wrapper: .\service-manager.ps1 start
#>

& (Join-Path $PSScriptRoot "service-manager.ps1") start @args