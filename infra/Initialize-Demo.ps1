param([string]$OutputDirectory)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
if (!$OutputDirectory) { $OutputDirectory = $root }
[IO.Directory]::CreateDirectory($OutputDirectory) | Out-Null
$config = Join-Path $OutputDirectory '.env'
if (!(Test-Path $config)) {
    $lines = foreach ($name in 'DATABASE_PASSWORD', 'JWT_SECRET', 'VAULT_MASTER_KEY') {
        $bytes = [byte[]]::new(32)
        [System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
        "$name=$([Convert]::ToBase64String($bytes))"
    }
    [System.IO.File]::WriteAllLines($config, [string[]]$lines)
}
$env:VAULT_TLS_DIR = Join-Path $OutputDirectory 'demo-tls'
& "$PSScriptRoot/New-DemoTls.ps1" -OutputDirectory $env:VAULT_TLS_DIR
