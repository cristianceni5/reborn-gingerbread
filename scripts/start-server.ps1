$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$middleware = Join-Path $root 'middleware'
$port = if ($env:PORT) { [int]$env:PORT } else { 3000 }
$statusUrl = "http://127.0.0.1:$port/api/status"

function Show-LocalIps {
    Get-NetIPAddress -AddressFamily IPv4 |
        Where-Object {
            $_.IPAddress -notlike '127.*' -and
            $_.IPAddress -notlike '169.254.*' -and
            $_.PrefixOrigin -ne 'WellKnown'
        } |
        Select-Object InterfaceAlias, IPAddress |
        Format-Table -AutoSize
}

function Test-Status {
    try {
        Invoke-RestMethod -UseBasicParsing $statusUrl -TimeoutSec 3
    } catch {
        $null
    }
}

$status = Test-Status
if (-not $status) {
    $npm = (Get-Command npm.cmd).Source
    Start-Process -FilePath $npm -ArgumentList 'start' -WorkingDirectory $middleware -WindowStyle Hidden
    Write-Host "Middleware avviato su porta $port. Attendo status..."
} else {
    Write-Host "Middleware gia in ascolto su porta $port."
}

$readyStatus = $null
for ($i = 0; $i -lt 30; $i++) {
    Start-Sleep -Seconds 1
    $readyStatus = Test-Status
    if ($readyStatus) { break }
}

if (-not $readyStatus) {
    throw "Middleware non raggiungibile su $statusUrl"
}

Write-Host ""
Write-Host "Status WhatsApp: $($readyStatus.status)"
Write-Host "Ready: $($readyStatus.ready)"
Write-Host "QR disponibile: $($readyStatus.hasQr)"
Write-Host "Chat cache: $($readyStatus.chats)"
if ($readyStatus.error) {
    Write-Host "Errore: $($readyStatus.error)"
}

Write-Host ""
Write-Host "IP utili per Android:"
Show-LocalIps

Write-Host ""
Write-Host "Base URL Android tipico: http://<IP-PC>:$port/api"
