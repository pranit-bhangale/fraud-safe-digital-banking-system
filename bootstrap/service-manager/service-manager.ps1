<#
.SYNOPSIS
  Sequential service manager driven by a YAML file (Windows / PowerShell 5.1+).

.USAGE
  service-manager.ps1 <config.yml> start
  service-manager.ps1 <config.yml> stop
  service-manager.ps1 <config.yml> status
  service-manager.ps1 <config.yml> restart
  Optional: -Delay <5-10>   seconds to wait between services (default 7)
#>
param(
    [Parameter(Position = 0)][string]$ConfigFile,
    [Parameter(Position = 1)][string]$Action,
    [ValidateRange(5, 10)][int]$Delay = 7
)

try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}

# ---------- glyphs (built from code points so file encoding never matters) ----------
$Spinner = @(0x280B,0x2819,0x2839,0x2838,0x283C,0x2834,0x2826,0x2827,0x2807,0x280F) | ForEach-Object { [string][char]$_ }
$G_OK    = [string][char]0x2714
$G_FAIL  = [string][char]0x2718
$G_ARROW = [string][char]0x25B6
$G_FULL  = [string][char]0x2588
$G_EMPTY = [string][char]0x2591
$G_DOT   = [string][char]0x25CF

# ---------- UI helpers ----------
function Get-Width { try { return [Math]::Max(40, $Host.UI.RawUI.WindowSize.Width - 1) } catch { return 100 } }
function Clear-Line { Write-Host ("`r" + (' ' * (Get-Width)) + "`r") -NoNewline }
function Write-Line($text, $color = 'Gray') { Write-Host $text -ForegroundColor $color }

function Show-Banner($title, $color = 'Cyan') {
    $line = '=' * 64
    Write-Host ''
    Write-Host $line -ForegroundColor DarkCyan
    Write-Host ("  $title") -ForegroundColor $color
    Write-Host $line -ForegroundColor DarkCyan
    Write-Host ''
}

function Show-Usage {
    Show-Banner 'SERVICE MANAGER' 'Cyan'
    Write-Host '  Usage:' -ForegroundColor Yellow
    Write-Host '    service-manager <config.yml> start    ' -NoNewline -ForegroundColor White; Write-Host 'start services in YAML order' -ForegroundColor DarkGray
    Write-Host '    service-manager <config.yml> stop     ' -NoNewline -ForegroundColor White; Write-Host 'stop services in reverse order' -ForegroundColor DarkGray
    Write-Host '    service-manager <config.yml> status   ' -NoNewline -ForegroundColor White; Write-Host 'show state of every service' -ForegroundColor DarkGray
    Write-Host '    service-manager <config.yml> restart  ' -NoNewline -ForegroundColor White; Write-Host 'stop then start' -ForegroundColor DarkGray
    Write-Host '    Optional: -Delay 5..10 (seconds between services, default 7)' -ForegroundColor DarkGray
    Write-Host ''
}

# ---------- minimal YAML parser (maps, lists of maps, lists of scalars) ----------
function Remove-YamlComment([string]$s) {
    $q = $null
    for ($k = 0; $k -lt $s.Length; $k++) {
        $c = $s[$k]
        if ($q) { if ($c -eq $q) { $q = $null } }
        elseif ($c -eq '"' -or $c -eq "'") { $q = $c }
        elseif ($c -eq '#' -and ($k -eq 0 -or $s[$k - 1] -match '\s')) { return $s.Substring(0, $k).TrimEnd() }
    }
    return $s.TrimEnd()
}

function Convert-Scalar([string]$v) {
    $v = $v.Trim()
    if ($v -match '^"(.*)"$') { return $Matches[1] }
    if ($v -match "^'(.*)'$") { return $Matches[1] }
    return $v
}

function Read-Block([int]$indent) {
    $Y = $script:Y
    if ($Y[$script:P].Text -match '^-(\s|$)') {
        $list = New-Object System.Collections.ArrayList
        while ($script:P -lt $Y.Count -and $Y[$script:P].Indent -eq $indent -and $Y[$script:P].Text -match '^-(\s|$)') {
            $ln = $Y[$script:P]
            $rest = ($ln.Text -replace '^-\s*', '')
            $offset = $ln.Text.Length - $rest.Length
            if ($rest -match '^[A-Za-z_][\w\-]*\s*:(\s|$)') {
                $ln.Indent = $indent + $offset
                $ln.Text = $rest
                [void]$list.Add((Read-Block ($indent + $offset)))
            } else {
                [void]$list.Add((Convert-Scalar $rest))
                $script:P++
            }
        }
        return , $list
    }
    $map = [ordered]@{}
    while ($script:P -lt $Y.Count -and $Y[$script:P].Indent -eq $indent -and $Y[$script:P].Text -notmatch '^-(\s|$)') {
        $ln = $Y[$script:P]
        if ($ln.Text -notmatch '^([^:]+?)\s*:(?:\s+(.*))?$') { throw "YAML parse error near: $($ln.Text)" }
        $key = $Matches[1].Trim(); $val = $Matches[2]
        $script:P++
        if ([string]::IsNullOrEmpty($val)) {
            if ($script:P -lt $Y.Count -and $Y[$script:P].Indent -gt $indent) { $map[$key] = Read-Block $Y[$script:P].Indent }
            elseif ($script:P -lt $Y.Count -and $Y[$script:P].Indent -eq $indent -and $Y[$script:P].Text -match '^-(\s|$)') { $map[$key] = Read-Block $indent }
            else { $map[$key] = '' }
        } else { $map[$key] = Convert-Scalar $val }
    }
    return $map
}

function Read-Yaml([string]$Path) {
    $script:Y = New-Object System.Collections.ArrayList
    foreach ($raw in (Get-Content -LiteralPath $Path)) {
        $t = Remove-YamlComment $raw
        if ([string]::IsNullOrWhiteSpace($t)) { continue }
        $indent = $t.Length - $t.TrimStart().Length
        [void]$script:Y.Add([pscustomobject]@{ Indent = $indent; Text = $t.Trim() })
    }
    $script:P = 0
    if ($script:Y.Count -eq 0) { throw 'YAML file is empty.' }
    return (Read-Block $script:Y[0].Indent)
}

# ---------- probes ----------
function Test-Port([int]$Port) {
    $c = New-Object System.Net.Sockets.TcpClient
    try {
        $iar = $c.BeginConnect('127.0.0.1', $Port, $null, $null)
        return ($iar.AsyncWaitHandle.WaitOne(500) -and $c.Connected)
    } catch { return $false } finally { $c.Close() }
}

function Test-Health([string]$Url) {
    if (-not $Url) { return $false }
    try {
        $r = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3 -ErrorAction Stop
        return ($r.StatusCode -eq 200)
    } catch { return $false }
}

function Test-PidAlive($procId) {
    if (-not $procId) { return $false }
    return [bool](Get-Process -Id $procId -ErrorAction SilentlyContinue)
}

function Stop-Tree($procId) {
    if ($procId) { & taskkill.exe /PID $procId /T /F 2>&1 | Out-Null }
}

function Get-PortOwners([int]$Port) {
    try {
        return @(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction Stop |
                 Select-Object -ExpandProperty OwningProcess -Unique | Where-Object { $_ -gt 4 })
    } catch { return @() }
}

# ---------- state (PIDs) ----------
function Get-State {
    if (Test-Path -LiteralPath $script:StateFile) {
        try {
            $o = Get-Content -LiteralPath $script:StateFile -Raw | ConvertFrom-Json
            $h = @{}
            $o.PSObject.Properties | ForEach-Object { $h[$_.Name] = $_.Value }
            return $h
        } catch { return @{} }
    }
    return @{}
}
function Save-State($h) { ($h | ConvertTo-Json) | Set-Content -LiteralPath $script:StateFile -Encoding UTF8 }

# ---------- animations ----------
function Wait-Countdown([int]$Seconds, [string]$NextName) {
    $total = $Seconds * 10
    for ($i = 0; $i -le $total; $i++) {
        $filled = [int](24 * $i / $total)
        $bar = ($G_FULL * $filled) + ($G_EMPTY * (24 - $filled))
        $left = [Math]::Ceiling(($total - $i) / 10)
        Write-Host "`r  " -NoNewline
        Write-Host $Spinner[$i % $Spinner.Count] -NoNewline -ForegroundColor Magenta
        Write-Host ' Cooling down ' -NoNewline -ForegroundColor DarkGray
        Write-Host "[$bar]" -NoNewline -ForegroundColor DarkCyan
        Write-Host " ${left}s " -NoNewline -ForegroundColor Yellow
        Write-Host "-> next: $NextName   " -NoNewline -ForegroundColor DarkGray
        Start-Sleep -Milliseconds 100
    }
    Clear-Line
}

function Wait-ForHealthy($svc, $proc) {
    $timeout = 120
    if ($svc['startup_timeout']) { $timeout = [int]$svc['startup_timeout'] }
    $port = [int]$svc['port']
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $frame = 0; $lastCheck = -5000; $healthy = $false
    while ($sw.Elapsed.TotalSeconds -lt $timeout) {
        if ($proc -and $proc.HasExited) { Clear-Line; return 'exited' }
        if (($sw.ElapsedMilliseconds - $lastCheck) -ge 2000) {
            $lastCheck = $sw.ElapsedMilliseconds
            if (Test-Health $svc['health_url']) { $healthy = $true; break }
        }
        $portUp = Test-Port $port
        $phase = if ($portUp) { 'port open, waiting for health' } else { 'booting' }
        $col = if ($portUp) { 'Yellow' } else { 'Cyan' }
        Write-Host "`r  " -NoNewline
        Write-Host $Spinner[$frame % $Spinner.Count] -NoNewline -ForegroundColor $col
        Write-Host " $($svc['display_name']) " -NoNewline -ForegroundColor White
        Write-Host "($phase) " -NoNewline -ForegroundColor $col
        Write-Host ("{0:00}s/{1}s     " -f [int]$sw.Elapsed.TotalSeconds, $timeout) -NoNewline -ForegroundColor DarkGray
        $frame++
        Start-Sleep -Milliseconds 100
    }
    Clear-Line
    if ($healthy) { return 'healthy' } else { return 'timeout' }
}

# ---------- actions ----------
function Show-StatusTable($services, $state, [bool]$Quiet = $false) {
    $allUp = $true
    Write-Host ('  {0,-24} {1,-6} {2,-8} {3}' -f 'SERVICE', 'PORT', 'PID', 'STATE') -ForegroundColor DarkCyan
    Write-Host ('  ' + ('-' * 58)) -ForegroundColor DarkGray
    foreach ($s in $services) {
        $port = [int]$s['port']
        $procId = $state[$s['name']]
        $portUp = Test-Port $port
        $healthy = if ($portUp) { Test-Health $s['health_url'] } else { $false }
        if ($healthy) { $txt = 'UP'; $col = 'Green'; $g = $G_DOT }
        elseif ($portUp) { $txt = 'STARTING / UNHEALTHY'; $col = 'Yellow'; $g = $G_DOT; $allUp = $false }
        else { $txt = 'DOWN'; $col = 'Red'; $g = $G_DOT; $allUp = $false }
        $pidTxt = if ($procId -and (Test-PidAlive $procId)) { "$procId" } else { '-' }
        Write-Host ('  {0,-24} {1,-6} {2,-8} ' -f $s['name'], $port, $pidTxt) -NoNewline -ForegroundColor Gray
        Write-Host "$g $txt" -ForegroundColor $col
    }
    Write-Host ''
    return $allUp
}

function Show-Endpoints($cfg) {
    if ($cfg.Contains('endpoints')) {
        Write-Host '  Endpoints:' -ForegroundColor Cyan
        foreach ($e in $cfg['endpoints']) { Write-Host "    $G_ARROW $e" -ForegroundColor DarkGray }
        Write-Host ''
    }
}

function Invoke-FinalCheck($cfg, $services) {
    Show-Banner 'FINAL VERIFICATION' 'Magenta'
    $ok = Show-StatusTable $services (Get-State)
    if ($ok) { Write-Host "  $G_OK ALL SERVICES ARE HEALTHY" -ForegroundColor Green }
    else { Write-Host "  $G_FAIL SOME SERVICES ARE NOT HEALTHY - run 'status' for details" -ForegroundColor Red }
    Write-Host ''
    Show-Endpoints $cfg
}

function Invoke-Start($cfg, $services) {
    Show-Banner "STARTING  $($cfg['project_name'])" 'Green'
    $root = $cfg['project_root']
    $state = Get-State
    $logDir = Join-Path $script:StateDir 'logs'
    New-Item -ItemType Directory -Force -Path $logDir | Out-Null
    $finalDone = $false
    $count = $services.Count

    for ($i = 0; $i -lt $count; $i++) {
        $svc = $services[$i]
        $name = $svc['name']
        Write-Host ("  [{0}/{1}] " -f ($i + 1), $count) -NoNewline -ForegroundColor DarkGray
        Write-Host "$G_ARROW $($svc['display_name'])" -ForegroundColor Cyan

        $port = [int]$svc['port']
        if ((Test-Port $port) -and (Test-Health $svc['health_url'])) {
            Write-Host "        already running on port $port - skipping" -ForegroundColor Yellow
            if ($svc['is_final_check'] -eq 'true') { Invoke-FinalCheck $cfg $services; $finalDone = $true }
            continue
        }

        $dir = Join-Path $root $svc['directory']
        if (-not (Test-Path -LiteralPath $dir)) { Write-Host "        $G_FAIL directory not found: $dir" -ForegroundColor Red; exit 1 }

        $exec = $svc['exec_start']
        $exec = $exec -replace '^\./gradlew(\.bat)?', 'gradlew.bat'
        $exec = $exec -replace '^\./', '.\'
        if ($exec -like 'gradlew.bat*' -and -not (Test-Path -LiteralPath (Join-Path $dir 'gradlew.bat'))) {
            Write-Host "        $G_FAIL gradlew.bat not found in $dir" -ForegroundColor Red; exit 1
        }

        # environment: global_env + service env (process scope, inherited by the child)
        $envMap = [ordered]@{}
        if ($cfg.Contains('global_env') -and $cfg['global_env'] -is [System.Collections.IDictionary]) {
            foreach ($k in $cfg['global_env'].Keys) { $envMap[$k] = $cfg['global_env'][$k] }
        }
        if ($svc.Contains('env') -and $svc['env'] -is [System.Collections.IDictionary]) {
            foreach ($k in $svc['env'].Keys) { $envMap[$k] = $svc['env'][$k] }
        }
        $saved = @{}
        foreach ($k in $envMap.Keys) {
            $saved[$k] = [Environment]::GetEnvironmentVariable($k, 'Process')
            [Environment]::SetEnvironmentVariable($k, [string]$envMap[$k], 'Process')
        }

        $log = Join-Path $logDir "$name.out.log"
        $argLine = '/c "{0} > "{1}" 2>&1"' -f $exec, $log
        try {
            $proc = Start-Process -FilePath 'cmd.exe' -ArgumentList $argLine -WorkingDirectory $dir -WindowStyle Hidden -PassThru
        } finally {
            foreach ($k in $envMap.Keys) { [Environment]::SetEnvironmentVariable($k, $saved[$k], 'Process') }
        }
        $state[$name] = $proc.Id
        Save-State $state

        $result = Wait-ForHealthy $svc $proc
        switch ($result) {
            'healthy' {
                Write-Host "        $G_OK " -NoNewline -ForegroundColor Green
                Write-Host "UP on port $port (PID $($proc.Id))" -ForegroundColor Green
            }
            default {
                $why = if ($result -eq 'exited') { 'process exited unexpectedly' } else { 'startup timeout' }
                Write-Host "        $G_FAIL FAILED: $why" -ForegroundColor Red
                Write-Host "        log: $log" -ForegroundColor DarkGray
                if (Test-Path -LiteralPath $log) {
                    Write-Host '        --- last log lines ---' -ForegroundColor DarkYellow
                    Get-Content -LiteralPath $log -Tail 15 | ForEach-Object { Write-Host "        $_" -ForegroundColor DarkGray }
                }
                Write-Host "`n  Aborting sequence. Services already started are still running (use 'stop')." -ForegroundColor Red
                exit 1
            }
        }

        if ($svc['is_final_check'] -eq 'true') { Invoke-FinalCheck $cfg $services; $finalDone = $true }
        elseif ($i -lt $count - 1) { Wait-Countdown $Delay $services[$i + 1]['display_name'] }
        Write-Host ''
    }
    if (-not $finalDone) { Invoke-FinalCheck $cfg $services }
}

function Invoke-Stop($cfg, $services) {
    Show-Banner "STOPPING  $($cfg['project_name'])" 'Yellow'
    $state = Get-State
    $rev = @($services); [Array]::Reverse($rev)
    $n = 0
    foreach ($svc in $rev) {
        $n++
        $name = $svc['name']; $port = [int]$svc['port']
        Write-Host ("  [{0}/{1}] " -f $n, $rev.Count) -NoNewline -ForegroundColor DarkGray
        Write-Host "$G_ARROW $($svc['display_name'])" -ForegroundColor Cyan

        $procId = $state[$name]
        if ($procId -and (Test-PidAlive $procId)) { Stop-Tree $procId }
        if (Test-Port $port) { foreach ($o in (Get-PortOwners $port)) { Stop-Tree $o } }

        $sw = [Diagnostics.Stopwatch]::StartNew(); $f = 0
        while ((Test-Port $port) -and $sw.Elapsed.TotalSeconds -lt 20) {
            Write-Host "`r  " -NoNewline
            Write-Host $Spinner[$f % $Spinner.Count] -NoNewline -ForegroundColor Yellow
            Write-Host " releasing port $port ..." -NoNewline -ForegroundColor DarkGray
            $f++; Start-Sleep -Milliseconds 100
        }
        Clear-Line
        if (Test-Port $port) { Write-Host "        $G_FAIL port $port still in use" -ForegroundColor Red }
        else { Write-Host "        $G_OK stopped" -ForegroundColor Green }
        $state.Remove($name)
    }
    Save-State $state
    Write-Host ''
    Write-Host '  All services stopped.' -ForegroundColor Green
    Write-Host ''
}

function Invoke-Status($cfg, $services) {
    Show-Banner "STATUS  $($cfg['project_name'])" 'Cyan'
    $null = Show-StatusTable $services (Get-State)
    Show-Endpoints $cfg
}

# ---------- main ----------
$valid = 'start', 'stop', 'status', 'restart'
if ($ConfigFile -and ($valid -contains $ConfigFile.ToLower()) -and -not $Action) { Show-Usage; exit 1 }
if ($ConfigFile -and ($valid -contains $ConfigFile.ToLower()) -and $Action) { $tmp = $ConfigFile; $ConfigFile = $Action; $Action = $tmp }
if (-not $ConfigFile -or -not $Action -or ($valid -notcontains $Action.ToLower())) { Show-Usage; exit 1 }
if (-not (Test-Path -LiteralPath $ConfigFile)) { Write-Host "Config file not found: $ConfigFile" -ForegroundColor Red; exit 1 }

try { [Console]::CursorVisible = $false } catch {}
try {
    $cfg = Read-Yaml (Resolve-Path -LiteralPath $ConfigFile).Path
    if (-not $cfg.Contains('local_services')) { throw "No 'local_services' section in YAML." }
    $services = @($cfg['local_services'])

    if ($cfg['service_manager'] -eq 'systemd') {
        Write-Host "  Note: 'systemd' is not available on Windows - using local_process mode." -ForegroundColor Yellow
    }

    $script:StateDir = Join-Path $cfg['project_root'] '.service-manager'
    New-Item -ItemType Directory -Force -Path $script:StateDir | Out-Null
    $script:StateFile = Join-Path $script:StateDir ([IO.Path]::GetFileNameWithoutExtension($ConfigFile) + '.pids.json')

    switch ($Action.ToLower()) {
        'start'   { Invoke-Start $cfg $services }
        'stop'    { Invoke-Stop $cfg $services }
        'status'  { Invoke-Status $cfg $services }
        'restart' { Invoke-Stop $cfg $services; Invoke-Start $cfg $services }
    }
} catch {
    Write-Host "`n  ERROR: $($_.Exception.Message)" -ForegroundColor Red
    exit 1
} finally {
    try { [Console]::CursorVisible = $true } catch {}
}