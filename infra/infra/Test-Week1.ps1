$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$tls = $env:VAULT_TLS_DIR
if (!$tls) { $tls = Join-Path $root 'demo-tls' }
$certificate = Join-Path $tls 'server.crt'
for ($attempt = 0; $attempt -lt 30; $attempt++) {
    $response = & curl.exe -fsS --cacert $certificate https://localhost:8443/api/health 2>$null
    if ($LASTEXITCODE -eq 0 -and ($response | ConvertFrom-Json).status -eq 'ok') {
        Write-Output 'HTTPS health check passed'
        exit 0
    }
    Start-Sleep -Seconds 2
}
throw 'HTTPS health check failed'
