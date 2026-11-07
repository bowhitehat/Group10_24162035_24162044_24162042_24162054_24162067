[CmdletBinding()]
param(
    [switch]$Migrate,
    [switch]$Seed,
    [switch]$Memory,
    [int]$Port = 3000
)

$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
$backendDirectory = Join-Path $projectRoot 'backend'

if (-not (Get-Command pnpm -ErrorAction SilentlyContinue)) {
    throw 'Không tìm thấy pnpm. Cài Node.js 20+ rồi chạy: npm install -g pnpm'
}

$env:NODE_ENV = 'development'
$env:HOST = '0.0.0.0'
$env:PORT = [string]$Port
$env:DB_HOST = if ($env:ZOLO_DB_HOST) { $env:ZOLO_DB_HOST } else { '127.0.0.1' }
$env:DB_PORT = if ($env:ZOLO_DB_PORT) { $env:ZOLO_DB_PORT } else { '3306' }
$env:DB_NAME = 'zolo'
$env:DB_USER = if ($env:ZOLO_DB_USER) { $env:ZOLO_DB_USER } else { 'root' }
$env:OTP_DEV_ECHO = 'true'

if (-not $env:JWT_ACCESS_SECRET) {
    $env:JWT_ACCESS_SECRET = 'zolo-local-access-secret-change-before-production-2026'
}
if (-not $env:JWT_OTP_SECRET) {
    $env:JWT_OTP_SECRET = 'zolo-local-otp-secret-change-before-production-2026'
}

if ($Memory) {
    $env:DB_MODE = 'memory'
    $env:DB_PASSWORD = ''
    if ($Migrate -or $Seed) {
        throw 'Không thể dùng -Migrate hoặc -Seed cùng -Memory.'
    }
} else {
    if ([string]::IsNullOrWhiteSpace($env:ZOLO_DB_PASSWORD)) {
        throw @'
Chưa đặt mật khẩu MySQL cho máy này.
Tại PowerShell ở thư mục gốc, chạy:
  $env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
  .\run-backend.ps1 -Migrate -Seed
'@
    }
    $env:DB_MODE = 'mysql'
    $env:DB_PASSWORD = $env:ZOLO_DB_PASSWORD
}

Push-Location $backendDirectory
try {
    if (-not (Test-Path (Join-Path $backendDirectory 'node_modules'))) {
        Write-Host 'Đang cài dependency backend...'
        pnpm install
        if ($LASTEXITCODE -ne 0) { throw 'pnpm install thất bại.' }
    }

    if ($Migrate) {
        Write-Host 'Đang áp dụng schema chung database/zolo_mysql.sql...'
        pnpm db:migrate
        if ($LASTEXITCODE -ne 0) { throw 'Migration MySQL thất bại.' }
    }

    if ($Seed) {
        Write-Host 'Đang thêm dữ liệu demo dùng chung...'
        pnpm db:seed
        if ($LASTEXITCODE -ne 0) { throw 'Seed MySQL thất bại.' }
    }

    Write-Host "Zolo backend: http://localhost:$Port"
    Write-Host "Android Emulator API: http://10.0.2.2:$Port/api/v1"
    pnpm dev
} finally {
    Pop-Location
}
