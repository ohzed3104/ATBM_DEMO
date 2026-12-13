param([string]$Adb)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$tls = $env:VAULT_TLS_DIR
if (!$tls) { $tls = Join-Path $root 'demo-tls' }
$cert = Join-Path $tls 'server.crt'
$base = 'https://localhost:8443'
$output = [IO.Path]::GetTempFileName()
$source = [IO.Path]::GetTempFileName()
function Check([string]$Path, [int]$Expected, [string[]]$Options = @()) {
    $code = & curl.exe -sS --cacert $cert @Options -o $output -w '%{http_code}' "$base/$Path"
    if ($LASTEXITCODE -ne 0 -or $code -ne [string]$Expected) { throw "HTTP $code at $Path, expected $Expected" }
}
function Json([hashtable]$Data) {
    @('-H', 'Content-Type: application/json', '--data-binary', ($Data | ConvertTo-Json -Compress))
}
function Account([string]$Email) {
    $payload = Json @{email = $Email; password = 'DemoPassword2026'}
    Check 'api/auth/register' 202 $payload
    Check 'api/auth/login' 200 $payload
    @('-H', "Authorization: Bearer $((Get-Content -Raw $output | ConvertFrom-Json).accessToken)")
}
function Find-AndroidText([string]$Text, [switch]$Tap) {
    for ($attempt = 0; $attempt -lt 8; $attempt++) {
        & $Adb shell uiautomator dump /sdcard/kma-window.xml | Out-Null
        [xml]$screen = (& $Adb shell cat /sdcard/kma-window.xml) -join ''
        $node = $screen.SelectSingleNode("//node[@text='$Text']")
        if ($node -and $node.bounds -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
            $x = [int](([int]$Matches[1] + [int]$Matches[3]) / 2)
            $y = [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
            if ($Tap) {
                & $Adb shell input tap $x $y
                if ($LASTEXITCODE -ne 0) { throw 'Lệnh adb tap thất bại' }
            }
            return
        }
        Start-Sleep -Milliseconds 500
    }
    throw "Không tìm thấy $Text trên emulator"
}
try {
    $ownerEmail = "owner-$([guid]::NewGuid().ToString('N'))@example.test"
    $owner = Account $ownerEmail
    $email = "receiver-$([guid]::NewGuid().ToString('N'))@example.test"
    $recipient = Account $email
    [IO.File]::WriteAllText($source, 'KMA document sharing fixture')
    $name = "share-$([guid]::NewGuid().ToString('N')).txt"
    Check 'api/documents' 201 ($owner + @('-F', "file=@$source;filename=$name"))
    $id = (Get-Content -Raw $output | ConvertFrom-Json).id
    $document = "api/documents/$id"
    Check "$document/grants" 202 ($owner + (Json @{email = $email; permission = 'VIEW'}))
    Check $document 200 $recipient
    Check "$document/preview" 200 $recipient
    if ((Get-Content -Raw $output | ConvertFrom-Json).text -ne [IO.File]::ReadAllText($source)) {
        throw 'Account preview mismatch'
    }
    Check "$document/content" 404 $recipient
    Check "$document/grants" 202 ($owner + (Json @{email = $email; permission = 'DOWNLOAD'}))
    Check "$document/content" 200 $recipient
    if ((Get-FileHash $source).Hash -ne (Get-FileHash $output).Hash) { throw 'Grant download mismatch' }

    Check 'share.html' 200
    Check 'share.js' 200
    Check "$document/links" 201 ($owner + (Json @{permission = 'VIEW'; minutes = 1}))
    $view = Get-Content -Raw $output | ConvertFrom-Json
    Check 'api/shared/detail' 200 (Json @{token = $view.token})
    Check 'api/shared/preview' 200 (Json @{token = $view.token})
    if ((Get-Content -Raw $output | ConvertFrom-Json).text -ne [IO.File]::ReadAllText($source)) {
        throw 'Anonymous preview mismatch'
    }
    Check 'api/shared/content' 404 (Json @{token = $view.token})
    Check "$document/links" 201 ($owner + (Json @{permission = 'DOWNLOAD'; minutes = 1}))
    $download = Get-Content -Raw $output | ConvertFrom-Json
    Check 'api/shared/content' 200 (Json @{token = $download.token})
    if ((Get-FileHash $source).Hash -ne (Get-FileHash $output).Hash) { throw 'Link download mismatch' }
    Check "$document/links/$($download.id)" 204 ($owner + @('-X', 'DELETE'))
    Check 'api/shared/detail' 404 (Json @{token = $download.token})
    Check 'api/shared/preview' 404 (Json @{token = $download.token})
    Check "$document/audit" 404 $recipient
    Check "$document/audit" 200 $owner
    $events = Get-Content -Raw $output | ConvertFrom-Json
    if (!($events | Where-Object { $_.linkId -eq $download.id -and $_.action -eq 'DOWNLOAD' -and $_.outcome -eq 'OK' })) {
        throw 'Anonymous download audit does not identify the link'
    }
    Write-Output 'PostgreSQL + HTTPS grants, anonymous links, revocation and audit passed'
    if ($Adb) {
        & $Adb shell am force-stop vn.kma.vault | Out-Null
        & $Adb shell am start -W -n vn.kma.vault/.MainActivity | Out-Null
        Find-AndroidText 'Mở liên kết chia sẻ' -Tap
        Find-AndroidText 'Dán liên kết' -Tap
        & $Adb shell input text $view.token
        & $Adb shell input keyevent 4
        Find-AndroidText 'Mở' -Tap
        Find-AndroidText 'Xem nội dung' -Tap
        Find-AndroidText 'KMA document sharing fixture'
        Find-AndroidText 'Đóng' -Tap
        Write-Output 'Anonymous TXT preview in Android passed'

        Check "$document/links" 201 ($owner + (Json @{permission = 'DOWNLOAD'; minutes = 10}))
        $androidLink = Get-Content -Raw $output | ConvertFrom-Json
        & $Adb shell am force-stop vn.kma.vault | Out-Null
        & $Adb shell am start -W -n vn.kma.vault/.MainActivity | Out-Null
        Find-AndroidText 'Mở liên kết chia sẻ' -Tap
        Find-AndroidText 'Dán liên kết' -Tap
        & $Adb shell input text $androidLink.token
        & $Adb shell input keyevent 4
        Find-AndroidText 'Mở' -Tap
        Find-AndroidText 'Tải xuống' -Tap
        Find-AndroidText 'SAVE' -Tap
        Find-AndroidText 'Đã lưu tài liệu.'
        & $Adb pull "/sdcard/Download/$name" $output | Out-Null
        if ($LASTEXITCODE -ne 0 -or (Get-FileHash $source).Hash -ne (Get-FileHash $output).Hash) {
            throw 'Android SAF download SHA-256 mismatch'
        }
        Write-Output 'Anonymous Android download through Storage Access Framework passed'

        Find-AndroidText 'Email' -Tap
        & $Adb shell input text $ownerEmail
        & $Adb shell input keyevent 4
        Find-AndroidText 'Mật khẩu' -Tap
        & $Adb shell input text 'DemoPassword2026'
        & $Adb shell input keyevent 4
        Find-AndroidText 'Đăng nhập' -Tap
        Find-AndroidText 'Tải lên' -Tap
        Find-AndroidText 'Chọn tệp' -Tap
        Find-AndroidText $name -Tap
        $uploaded = $false
        for ($attempt = 0; $attempt -lt 8; $attempt++) {
            Check 'api/documents' 200 $owner
            $match = Get-Content -Raw $output | ConvertFrom-Json |
                Where-Object { $_.name -eq $name -and $_.id -ne $id }
            if ($match) {
                Check "api/documents/$($match.id)/content" 200 $owner
                $uploaded = (Get-FileHash $source).Hash -eq (Get-FileHash $output).Hash
                break
            }
            Start-Sleep -Seconds 1
        }
        if (!$uploaded) { throw 'Android SAF upload SHA-256 mismatch' }
        Write-Output 'Android upload through Storage Access Framework passed'
    }
} finally {
    [IO.File]::Delete($source)
    [IO.File]::Delete($output)
}
