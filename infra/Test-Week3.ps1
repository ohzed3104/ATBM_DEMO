$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$tls = $env:VAULT_TLS_DIR
if (!$tls) { $tls = Join-Path $root 'demo-tls' }
$certificate = Join-Path $tls 'server.crt'
$base = 'https://localhost:8443/api'
function Request([string]$Path, [int]$Expected, [string[]]$Options, [string]$Output) {
    $code = & curl.exe -sS --cacert $certificate @Options -o $Output -w '%{http_code}' "$base/$Path"
    if ($LASTEXITCODE -ne 0 -or $code -ne [string]$Expected) {
        throw "HTTP $code at $Path, expected $Expected"
    }
}
$source = [IO.Path]::GetTempFileName()
$received = [IO.Path]::GetTempFileName()
$oversized = [IO.Path]::GetTempFileName()
$response = [IO.Path]::GetTempFileName()
try {
    $contents = [byte[]]::new(2048)
    [Security.Cryptography.RandomNumberGenerator]::Fill($contents)
    [IO.File]::WriteAllBytes($source, $contents)
    $large = [IO.File]::OpenWrite($oversized)
    try { $large.SetLength(10MB + 1) } finally { $large.Dispose() }
    $accounts = foreach ($attempt in 1..2) {
        $credentials = @{ email = "week3-$([guid]::NewGuid().ToString('N'))@example.test"; password = 'DemoPassword2026' } |
            ConvertTo-Json -Compress
        $payload = @('-H', 'Content-Type: application/json', '--data-binary', $credentials)
        Request 'auth/register' 202 $payload $response
        Request 'auth/login' 200 $payload $response
        (Get-Content -Raw $response | ConvertFrom-Json).accessToken
    }
    $owner = @('-H', "Authorization: Bearer $($accounts[0])")
    $other = @('-H', "Authorization: Bearer $($accounts[1])")
    Request 'documents' 201 ($owner + @('-F', "file=@$source;filename=fixture.bin")) $response
    $id = (Get-Content -Raw $response | ConvertFrom-Json).id
    Request "documents/$id/content" 200 $owner $received
    if ((Get-FileHash $source).Hash -ne (Get-FileHash $received).Hash) { throw 'SHA-256 mismatch' }
    Request "documents/$id/content" 404 $other $response
    Request 'documents' 413 ($owner + @('-F', "file=@$oversized;filename=oversized.bin")) $response
    Request "documents/$id" 204 ($owner + @('-X', 'DELETE')) $response
    Write-Output 'PostgreSQL + HTTPS document round trip, isolation and multipart size limit passed'
} finally {
    [IO.File]::Delete($source)
    [IO.File]::Delete($received)
    [IO.File]::Delete($oversized)
    [IO.File]::Delete($response)
}
