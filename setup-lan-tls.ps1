param(
    [Parameter(Mandatory)]
    [System.Net.IPAddress]$LanIp,
    [switch]$BundleDebugCa
)

$ErrorActionPreference = 'Stop'
if ($LanIp.AddressFamily -ne [System.Net.Sockets.AddressFamily]::InterNetwork) {
    throw 'Provide the Windows PC IPv4 address.'
}
$openssl = (Get-Command openssl.exe -ErrorAction SilentlyContinue).Source
if (-not $openssl) { $openssl = Join-Path $env:ProgramFiles 'Git/usr/bin/openssl.exe' }
if (-not (Test-Path -LiteralPath $openssl)) { throw 'OpenSSL executable not found (Git for Windows includes it).' }

$directory = Join-Path $PSScriptRoot 'backend/certs/local'
New-Item -ItemType Directory -Path $directory -Force | Out-Null
Push-Location -LiteralPath $directory
try {
    if ((Test-Path 'ca.pem') -xor (Test-Path 'ca-key.pem')) {
        throw 'The local CA is incomplete. Restore the matching certificate and key first.'
    }
    if (-not (Test-Path 'ca.pem')) {
        & $openssl req -x509 -newkey rsa:3072 -noenc -sha256 -days 730 -keyout ca-key.pem -out ca.pem -subj '/CN=Zolo Local Demo CA' -addext 'basicConstraints=critical,CA:TRUE,pathlen:0' -addext 'keyUsage=critical,keyCertSign,cRLSign'
        if ($LASTEXITCODE -ne 0) { throw 'Could not create the local CA.' }
    }
    & $openssl x509 -in ca.pem -outform DER -out zolo-demo-ca.cer
    if ($LASTEXITCODE -ne 0) { throw 'Could not export the Android CA certificate.' }

    @"
basicConstraints=critical,CA:FALSE
keyUsage=critical,digitalSignature,keyEncipherment
extendedKeyUsage=serverAuth
subjectAltName=DNS:localhost,IP:127.0.0.1,IP:10.0.2.2,IP:$LanIp
"@ | Set-Content -LiteralPath 'server.ext' -Encoding ascii

    & $openssl req -new -newkey rsa:2048 -noenc -sha256 -keyout server-key.pem -out server.csr -subj "/CN=$LanIp"
    if ($LASTEXITCODE -ne 0) { throw 'Could not create the server key.' }
    & $openssl x509 -req -in server.csr -CA ca.pem -CAkey ca-key.pem -CAcreateserial -out server.pem -days 365 -sha256 -extfile server.ext
    if ($LASTEXITCODE -ne 0) { throw 'Could not sign the server certificate.' }
    & $openssl verify -CAfile ca.pem -verify_ip "$LanIp" server.pem
    if ($LASTEXITCODE -ne 0) { throw 'The server certificate did not pass verification.' }
    if ($BundleDebugCa) {
        $resources = Join-Path $PSScriptRoot '.local-runtime/android-lan-tls'
        New-Item -ItemType Directory -Path (Join-Path $resources 'raw'), (Join-Path $resources 'xml') -Force | Out-Null
        Copy-Item -LiteralPath 'zolo-demo-ca.cer' -Destination (Join-Path $resources 'raw/zolo_demo_ca.cer')
        $hosts = @("$LanIp", '10.0.2.2', '127.0.0.1') | Select-Object -Unique
        $domains = ($hosts | ForEach-Object { "        <domain includeSubdomains=""false"">$_</domain>" }) -join [Environment]::NewLine
        @"
<network-security-config>
    <base-config cleartextTrafficPermitted="true" />
    <domain-config cleartextTrafficPermitted="true">
$domains
        <trust-anchors>
            <certificates src="@raw/zolo_demo_ca" />
            <certificates src="system" />
        </trust-anchors>
    </domain-config>
</network-security-config>
"@ | Set-Content -LiteralPath (Join-Path $resources 'xml/zolo_lan_tls.xml') -Encoding utf8
    }
    Write-Host "Android CA certificate: $(Join-Path $directory 'zolo-demo-ca.cer')"
} finally {
    Pop-Location
}
