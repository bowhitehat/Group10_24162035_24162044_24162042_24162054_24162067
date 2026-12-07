[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [System.Net.IPAddress]$LanIp
)

$ErrorActionPreference = 'Stop'
if ($LanIp.AddressFamily -ne [System.Net.Sockets.AddressFamily]::InterNetwork) {
    throw 'Provide the Windows Wi-Fi IPv4 address.'
}
$directory = Join-Path $PSScriptRoot '.local-runtime/zolo-turn'
New-Item -ItemType Directory -Path $directory -Force | Out-Null
$npm = (Get-Command npm.cmd -ErrorAction Stop).Source
& $npm install --prefix $directory --ignore-scripts --no-audit --no-fund --save-exact turn-server@0.10.0
if ($LASTEXITCODE -ne 0) { throw 'Could not install the local TURN dependency.' }

$settings = Join-Path $directory 'settings.env'
$secret = if (Test-Path -LiteralPath $settings) {
    $line = Get-Content -LiteralPath $settings | Where-Object { $_ -match '^ZOLO_TURN_SECRET=[a-f0-9]{64}$' } | Select-Object -First 1
    if ($line) { $line.Substring('ZOLO_TURN_SECRET='.Length) }
}
if (-not $secret) {
    $bytes = New-Object byte[] 32
    $random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $random.GetBytes($bytes) } finally { $random.Dispose() }
    $secret = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
}
@(
    "ZOLO_LAN_RELAY_IP=$LanIp"
    "ZOLO_TURN_URLS=turn:${LanIp}:3478?transport=tcp"
    "ZOLO_TURN_SECRET=$secret"
    'ZOLO_TURN_RELAY_ONLY=true'
) | Set-Content -LiteralPath $settings -Encoding ascii
Write-Host 'Local TURN is configured. Restart the Zolo backend to use it.'
