# Only refresh a previously provisioned local Android demo.
$ErrorActionPreference = 'Stop'
$addresses = @([Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces() |
    Where-Object { $_.OperationalStatus -eq 'Up' -and $_.GetIPProperties().GatewayAddresses.Count -gt 0 } |
    ForEach-Object { $_.GetIPProperties().UnicastAddresses.Address.IPAddressToString } |
    Where-Object { $_ -match '^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)' } |
    Sort-Object -Unique)
if ($addresses.Count -ne 1) {
    Write-Warning 'Cannot select a unique private LAN IP. Check setup-lan-tls.ps1 before calling.'
    return
}
$ip = $addresses[0]
$xml = Join-Path $PSScriptRoot '.local-runtime/android-lan-tls/xml/zolo_lan_tls.xml'
$certDir = Join-Path $PSScriptRoot 'backend/certs/local'
if (-not (Test-Path $xml) -or -not (Test-Path "$certDir/ca-key.pem")) { return }
$domains = [xml](Get-Content -LiteralPath $xml -Raw)
$ext = "$certDir/server.ext"
if ($domains.SelectNodes('//domain').InnerText -notcontains $ip -or
    -not (Test-Path "$certDir/server.pem") -or -not (Test-Path $ext) -or
    (Get-Content $ext -Raw) -notmatch ('IP:' + [regex]::Escape($ip) + '(,|\s|$)')) {
    & (Join-Path $PSScriptRoot 'setup-lan-tls.ps1') -LanIp $ip -BundleDebugCa
    Write-Warning "New demo IP $ip. Rebuild and install the debug APK on your phone."
}
$turn = Join-Path $PSScriptRoot '.local-runtime/zolo-turn/settings.env'
if (-not $env:ZOLO_TURN_URLS -and -not $env:ZOLO_TURN_SECRET -and (Test-Path $turn)) {
    $old = [IO.File]::ReadAllText($turn)
    $updated = $old -replace '(?m)^ZOLO_LAN_RELAY_IP=[\d.]+(?=\r?$)', "ZOLO_LAN_RELAY_IP=$ip"
    $updated = $updated -replace '(?m)^ZOLO_TURN_URLS=turn:[\d.]+(?=:3478\?transport=tcp\r?$)', "ZOLO_TURN_URLS=turn:$ip"
    if ($old -ne $updated) { [IO.File]::WriteAllText($turn, $updated) }
}
