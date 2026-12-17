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

function Test-LocalTcpPort([int]$LocalPort) {
    $client = [System.Net.Sockets.TcpClient]::new()
    try {
        $client.Connect('127.0.0.1', $LocalPort)
        return $true
    } catch [System.Net.Sockets.SocketException] {
        return $false
    } finally {
        $client.Dispose()
    }
}

if (Test-LocalTcpPort $Port) {
    $existingBackend = $null
    try {
        $existingBackend = Invoke-RestMethod -Uri "http://127.0.0.1:$Port/health" -TimeoutSec 2
    } catch {
        throw "Cổng $Port đã được chương trình khác sử dụng. Hãy dừng chương trình đó hoặc chọn -Port khác."
    }

    if ($existingBackend.success -ne $true -or $existingBackend.data.status -ne 'ok') {
        throw "Cổng $Port đã được sử dụng nhưng không phải Zolo backend khỏe mạnh. Hãy kiểm tra tiến trình đang giữ cổng."
    }
    if ($Migrate -or $Seed) {
        throw 'Zolo backend đã chạy. Hãy dừng cửa sổ backend cũ trước khi dùng -Migrate hoặc -Seed.'
    }
    if ($Memory -and $existingBackend.data.database -ne 'memory') {
        throw 'Zolo backend MySQL đã chạy. Hãy dừng cửa sổ backend cũ trước khi đổi sang -Memory.'
    }
    if (-not $Memory -and $existingBackend.data.database -ne 'mysql') {
        throw 'Zolo backend Memory đã chạy. Hãy dừng cửa sổ backend cũ trước khi đổi sang MySQL.'
    }
    Write-Host "Zolo backend đã chạy tại http://localhost:$Port (database: $($existingBackend.data.database)). Không cần khởi động thêm. Nếu vừa sửa .env, hãy dừng backend cũ rồi chạy lại."
    return
}

$localTurnConfig = Join-Path $projectRoot '.local-runtime\zolo-turn\settings.env'
if (-not $Memory -and -not $env:ZOLO_TURN_URLS -and -not $env:ZOLO_TURN_SECRET -and
    (Test-Path -LiteralPath $localTurnConfig) -and (Test-LocalTcpPort 3478)) {
    throw 'Cổng TURN 3478 đã được sử dụng. Hãy dừng backend/TURN cũ trước khi khởi động bản mới.'
}

$nodeCommand = Get-Command node.exe -CommandType Application -ErrorAction SilentlyContinue |
    Select-Object -First 1
$nodeExecutable = if ($nodeCommand) {
    $nodeCommand.Source
} elseif (Test-Path -LiteralPath (Join-Path $env:ProgramFiles 'nodejs\node.exe') -PathType Leaf) {
    Join-Path $env:ProgramFiles 'nodejs\node.exe'
} else {
    Join-Path $projectRoot '.local-runtime\node.exe'
}
if (-not (Test-Path -LiteralPath $nodeExecutable -PathType Leaf)) {
    throw 'Không tìm thấy Node.js. Hãy cài Node.js 20+ và mở lại PowerShell.'
}

$previousPath = $env:Path
Push-Location $backendDirectory
try {
    $env:Path = "$(Split-Path -Parent $nodeExecutable);$env:Path"
    Write-Host 'Đang đồng bộ dependency backend theo lockfile...'
    $pnpmCommand = Get-Command pnpm.cmd -CommandType Application -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if ($pnpmCommand) {
        & $pnpmCommand.Source install --frozen-lockfile
    } else {
        $npmCommand = Get-Command npm.cmd -CommandType Application -ErrorAction SilentlyContinue |
            Select-Object -First 1
        if (-not $npmCommand) {
            throw 'Cần pnpm hoặc npm để cài dependency backend.'
        }
        & $npmCommand.Source exec --yes --package=pnpm@10.34.0 -- pnpm install --frozen-lockfile
    }
    if ($LASTEXITCODE -ne 0) { throw 'pnpm install thất bại.' }

    # Parse with dotenv (same rules as the server); never print private configuration.
    $configPath = Join-Path $backendDirectory '.env'
    $configJson = & $nodeExecutable --input-type=module -e "import fs from 'node:fs'; import dotenv from 'dotenv'; const p=process.argv[1]; process.stdout.write(JSON.stringify(fs.existsSync(p)?dotenv.parse(fs.readFileSync(p)):{}));" $configPath
    if ($LASTEXITCODE -ne 0) { throw 'Không đọc được backend/.env.' }
    $localConfig = $configJson | ConvertFrom-Json
    foreach ($property in $localConfig.PSObject.Properties) {
        if ($null -eq [Environment]::GetEnvironmentVariable($property.Name, 'Process')) {
            [Environment]::SetEnvironmentVariable($property.Name, [string]$property.Value, 'Process')
        }
    }
    $configJson = $null
    $localConfig = $null

    if (-not $env:NODE_ENV) { $env:NODE_ENV = 'development' }
    if (-not $env:HOST) { $env:HOST = '0.0.0.0' }
    $env:PORT = [string]$Port
    $env:DB_HOST = if ($env:ZOLO_DB_HOST) { $env:ZOLO_DB_HOST } elseif ($env:DB_HOST) { $env:DB_HOST } else { '127.0.0.1' }
    $env:DB_PORT = if ($env:ZOLO_DB_PORT) { $env:ZOLO_DB_PORT } elseif ($env:DB_PORT) { $env:DB_PORT } else { '3306' }
    if (-not $env:DB_NAME) { $env:DB_NAME = 'zolo' }
    $env:DB_USER = if ($env:ZOLO_DB_USER) { $env:ZOLO_DB_USER } elseif ($env:DB_USER) { $env:DB_USER } else { 'root' }
    if (-not $env:OTP_DEV_ECHO) { $env:OTP_DEV_ECHO = 'true' }

    if (-not $env:JWT_ACCESS_SECRET -and $env:NODE_ENV -ne 'production') {
        $env:JWT_ACCESS_SECRET = 'zolo-local-access-secret-change-before-production-2026'
    }
    if (-not $env:JWT_OTP_SECRET -and $env:NODE_ENV -ne 'production') {
        $env:JWT_OTP_SECRET = 'zolo-local-otp-secret-change-before-production-2026'
    }

    $env:ZOLO_SEED_MEMORY = 'false'
    if ($Memory) {
        $env:DB_MODE = 'memory'
        $env:DB_PASSWORD = ''
        if ($Migrate) {
            throw 'Không thể dùng -Migrate cùng -Memory.'
        }
        if ($Seed) {
            $env:ZOLO_SEED_MEMORY = 'true'
        }
    } else {
        if ($env:ZOLO_DB_PASSWORD) { $env:DB_PASSWORD = $env:ZOLO_DB_PASSWORD }
        if ([string]::IsNullOrWhiteSpace($env:DB_PASSWORD)) {
            throw @'
Chưa đặt mật khẩu MySQL cho máy này. Có thể lưu DB_PASSWORD trong backend/.env.
Tại PowerShell ở thư mục gốc, chạy:
  $env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
  .\run-backend.ps1 -Migrate -Seed
'@
        }
        $env:DB_MODE = 'mysql'
    }


    if (-not $Memory) {
        Write-Host 'Đang kiểm tra kết nối MySQL...'
        & $nodeExecutable scripts/wait-for-mysql.js
        if ($LASTEXITCODE -ne 0) { throw 'Không thể kết nối MySQL.' }
    }

    if ($Migrate) {
        Write-Host 'Đang áp dụng schema chung database/zolo_mysql.sql...'
        & $nodeExecutable scripts/migrate.js
        if ($LASTEXITCODE -ne 0) { throw 'Migration MySQL thất bại.' }
        & $nodeExecutable scripts/migrate-collaboration.js
        if ($LASTEXITCODE -ne 0) { throw 'Migration vai trò Cộng tác thất bại.' }
    }

    if ($Seed -and -not $Memory) {
        Write-Host 'Đang thêm dữ liệu demo dùng chung...'
        & $nodeExecutable scripts/seed.js
        if ($LASTEXITCODE -ne 0) { throw 'Seed MySQL thất bại.' }
    }

    if (-not $Memory -and $env:NODE_ENV -ne 'production' -and
        -not $env:ZOLO_TLS_CERT -and -not $env:ZOLO_TLS_KEY -and
        (Test-Path (Join-Path $projectRoot '.local-runtime/android-lan-tls/xml/zolo_lan_tls.xml'))) {
        & (Join-Path $projectRoot 'sync-demo-lan.ps1')
    }
    Write-Host "Zolo backend: http://localhost:$Port"
    Write-Host "Android Emulator API: http://10.0.2.2:$Port/api/v1"
    $relayArgs = @()
    if (-not $Memory -and -not $env:ZOLO_TURN_URLS -and -not $env:ZOLO_TURN_SECRET -and
        (Test-Path -LiteralPath $localTurnConfig)) {
        $relayArgs = @('--env-file=../.local-runtime/zolo-turn/settings.env', '--import=./scripts/lan-turn.mjs')
    }
    if ($Memory) {
        & $nodeExecutable src/server.js
    } else {
        & $nodeExecutable @relayArgs --watch src/server.js
    }
    if ($LASTEXITCODE -ne 0) { throw 'Khởi động backend thất bại.' }
} finally {
    $env:Path = $previousPath
    Pop-Location
}
