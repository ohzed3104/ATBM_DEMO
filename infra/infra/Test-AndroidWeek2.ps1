param([string]$Adb = 'adb')
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$apk = Join-Path $root 'android/app/build/outputs/apk/debug/app-debug.apk'
$activity = 'vn.kma.vault/.MainActivity'
function Invoke-Adb {
    $output = & $Adb @args
    if ($LASTEXITCODE -ne 0) { throw 'Lệnh adb thất bại' }
    $output
}
function Screen {
    Invoke-Adb shell uiautomator dump /sdcard/kma-window.xml | Out-Null
    [xml]((Invoke-Adb shell cat /sdcard/kma-window.xml) -join '')
}
function Find-Text([string]$Text) {
    for ($attempt = 0; $attempt -lt 8; $attempt++) {
        $match = (Screen).SelectSingleNode("//node[@text='$Text']")
        if ($match) { return $match }
        if ($Text -eq 'Đăng xuất') { Invoke-Adb shell input swipe 360 1050 360 450 350 | Out-Null }
        Start-Sleep -Milliseconds 500
    }
    throw "Không tìm thấy $Text"
}
function Tap-Node($Node) {
    if ($Node.bounds -notmatch '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') { throw 'Không tìm được tọa độ' }
    $x = [int](([int]$Matches[1] + [int]$Matches[3]) / 2)
    $y = [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
    Invoke-Adb shell input tap $x $y | Out-Null
}
function Tap([string]$Text) { Tap-Node (Find-Text $Text) }
function Fill([int]$Index, [string]$Value) {
    $inputs = (Screen).SelectNodes('//node[@class="android.widget.EditText"]')
    if ($inputs.Count -le $Index) { throw 'Không tìm thấy ô nhập' }
    Tap-Node $inputs[$Index]
    Invoke-Adb shell input text $Value | Out-Null
    Invoke-Adb shell input keyevent 4 | Out-Null
}
Invoke-Adb install -r $apk | Out-Null
Invoke-Adb shell pm clear vn.kma.vault | Out-Null
Invoke-Adb shell am start -W -n $activity | Out-Null
Find-Text 'Đăng nhập' | Out-Null
Fill 0 "android-$([guid]::NewGuid().ToString('N'))@example.test"
Fill 1 'DemoPassword2026'
Tap 'Tạo tài khoản'
Tap 'Đăng ký'
Find-Text 'Đã tiếp nhận đăng ký. Bạn có thể đăng nhập.' | Out-Null
Tap 'Đăng nhập'
Find-Text 'Thư mục gốc' | Out-Null
Tap 'Tạo thư mục'
Fill 0 'KiemThu'
Tap 'Tạo'
Find-Text 'KiemThu' | Out-Null
$before = (Invoke-Adb shell run-as vn.kma.vault cat shared_prefs/vault.session.xml) -join ''
if ($before -notmatch '<string name="refresh">[A-Za-z0-9+/=]{80,}</string>') { throw 'Thiếu refresh token đã mã hóa' }
Invoke-Adb shell am force-stop vn.kma.vault | Out-Null
Invoke-Adb shell am start -W -n $activity | Out-Null
Find-Text 'KiemThu' | Out-Null
$after = (Invoke-Adb shell run-as vn.kma.vault cat shared_prefs/vault.session.xml) -join ''
if ($before -eq $after) { throw 'Khôi phục phiên chưa xoay refresh token' }
Tap 'Tùy chọn'
Tap 'Đăng xuất'
Find-Text 'Đăng nhập' | Out-Null
$afterLogout = (Invoke-Adb shell run-as vn.kma.vault cat shared_prefs/vault.session.xml) -join ''
if ($afterLogout -match '<string name="refresh">') { throw 'Refresh token vẫn còn sau khi đăng xuất' }
Write-Output 'Android registration, login, folders, refresh and logout passed'
