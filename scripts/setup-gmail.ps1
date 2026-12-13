[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$backendPath = Join-Path (Split-Path -Parent $PSScriptRoot) 'backend'
$configPath = Join-Path $backendPath '.env'
$gmailAddress = (Read-Host 'Gmail dùng để gửi OTP').Trim()
if ($gmailAddress -notmatch '^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}$') {
    throw 'Địa chỉ email không hợp lệ.'
}
Write-Host 'Nhập mật khẩu ứng dụng Google 16 ký tự. Nội dung sẽ được ẩn khi nhập.'
$gmailSecurePassword = Read-Host 'Mật khẩu ứng dụng' -AsSecureString
$gmailPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($gmailSecurePassword)
try {
    $gmailAppPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($gmailPointer) -replace '\s', ''
    if ($gmailAppPassword -notmatch '^[a-zA-Z0-9]{16}$') {
        throw 'Cần mật khẩu ứng dụng 16 ký tự do Google tạo, không phải mật khẩu Gmail thường.'
    }
    $configText = if (Test-Path -LiteralPath $configPath) {
        [IO.File]::ReadAllText($configPath)
    } else { "# Cấu hình riêng trên máy này. Không commit hoặc gửi file này cho người khác.`n" }
    $settings = [ordered]@{
        SMTP_HOST = 'smtp.gmail.com'
        SMTP_PORT = '465'
        SMTP_SECURE = 'true'
        SMTP_USER = $gmailAddress
        SMTP_PASSWORD = $gmailAppPassword
        SMTP_FROM = "`"Zolo <$gmailAddress>`""
        OTP_DEV_ECHO = 'false'
    }
    foreach ($key in $settings.Keys) {
        $configText = [regex]::Replace($configText, "(?m)^[ \t]*(?:export[ \t]+)?${key}[ \t]*=.*(?:\r?\n|$)", '')
    }
    $configText = $configText.TrimEnd() + "`n" + (($settings.GetEnumerator() | ForEach-Object {
        $_.Key + '=' + $_.Value
    }) -join "`n") + "`n"
    [IO.File]::WriteAllText($configPath, $configText, [Text.UTF8Encoding]::new($false))
    # Match the saved settings in this terminal too; discard stale demo/SMTP overrides.
    foreach ($key in $settings.Keys) {
        [Environment]::SetEnvironmentVariable($key, $settings[$key].Trim('"'), 'Process')
    }
    Write-Host 'Đã lưu cấu hình vào backend/.env (đã được Git bỏ qua).'
    Write-Host 'Dừng backend đang chạy bằng Ctrl+C, rồi chạy lại .\run-backend.ps1.'
    Write-Host 'Kiểm tra SMTP: cd backend; npm run smtp:check (không gửi email).'
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($gmailPointer)
    $gmailSecurePassword.Dispose()
    $gmailAppPassword = $null
    $settings = $null
    $configText = $null
}
