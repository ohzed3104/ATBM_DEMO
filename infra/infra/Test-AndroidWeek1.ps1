param([string]$Adb = 'adb')
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$apk = Join-Path $root 'android/app/build/outputs/apk/debug/app-debug.apk'
function Invoke-Adb {
    $output = & $Adb @args
    if ($LASTEXITCODE -ne 0) { throw 'Lệnh adb thất bại' }
    $output
}
function Read-Screen {
    Invoke-Adb shell uiautomator dump /sdcard/kma-window.xml | Out-Null
    [xml]((Invoke-Adb shell cat /sdcard/kma-window.xml) -join '')
}
Invoke-Adb install -r $apk | Out-Null
Invoke-Adb shell am force-stop vn.kma.vault | Out-Null
Invoke-Adb shell am start -W -n vn.kma.vault/.MainActivity | Out-Null
for ($attempt = 0; $attempt -lt 10; $attempt++) {
    $screen = Read-Screen
    $login = $screen.SelectSingleNode('//node[@text="Đăng nhập"]')
    $link = $screen.SelectSingleNode('//node[@text="Mở liên kết chia sẻ"]')
    $vault = $screen.SelectSingleNode('//node[@text="Kho tài liệu"]')
    $admin = $screen.SelectSingleNode('//node[@text="Quản trị tài khoản"]')
    if (($login -and $link) -or $vault -or $admin) {
        Write-Output 'Android startup check passed'
        exit 0
    }
    Start-Sleep -Seconds 1
}
throw 'Ứng dụng Android không mở được màn hình đăng nhập hoặc kho tài liệu'
