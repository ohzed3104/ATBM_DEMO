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
$button = (Read-Screen).SelectSingleNode('//node[@text="Kiểm tra kết nối"]')
if (!$button -or $button.bounds -notmatch '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
    throw 'Không tìm được nút kiểm tra kết nối'
}
$x = [int](([int]$Matches[1] + [int]$Matches[3]) / 2)
$y = [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
Invoke-Adb shell input tap $x $y | Out-Null
for ($attempt = 0; $attempt -lt 10; $attempt++) {
    $nodes = (Read-Screen).SelectNodes('//node[@text]')
    foreach ($node in $nodes) {
        if ($node.text -match '"status"\s*:\s*"ok"') {
            Write-Output 'Android HTTPS health check passed'
            exit 0
        }
    }
    Start-Sleep -Seconds 1
}
throw 'Ứng dụng Android không nhận được health status=ok'
