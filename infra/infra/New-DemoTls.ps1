param([string]$OutputDirectory)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$tls = $OutputDirectory
if (!$tls) { $tls = Join-Path $root 'demo-tls' }
$raw = Join-Path $tls 'android-res/raw'
[IO.Directory]::CreateDirectory($tls) | Out-Null
[IO.Directory]::CreateDirectory($raw) | Out-Null
if (!(Test-Path "$tls/server.crt") -or !(Test-Path "$tls/server.key")) {
    $rsa = [Security.Cryptography.RSA]::Create(3072)
    $request = [Security.Cryptography.X509Certificates.CertificateRequest]::new(
        'CN=KMA Vault Demo', $rsa, [Security.Cryptography.HashAlgorithmName]::SHA256,
        [Security.Cryptography.RSASignaturePadding]::Pkcs1)
    $request.CertificateExtensions.Add(
        [Security.Cryptography.X509Certificates.X509BasicConstraintsExtension]::new($true, $false, 0, $true))
    $names = [Security.Cryptography.X509Certificates.SubjectAlternativeNameBuilder]::new()
    $names.AddDnsName('localhost')
    $names.AddIpAddress([Net.IPAddress]::Parse('127.0.0.1'))
    $names.AddIpAddress([Net.IPAddress]::Parse('10.0.2.2'))
    $request.CertificateExtensions.Add($names.Build())
    $now = [DateTimeOffset]::UtcNow
    $certificate = $request.CreateSelfSigned($now.AddMinutes(-5), $now.AddDays(30))
    [IO.File]::WriteAllText("$tls/server.key", $rsa.ExportPkcs8PrivateKeyPem())
    [IO.File]::WriteAllText("$tls/server.crt", $certificate.ExportCertificatePem())
    $certificate.Dispose()
    $rsa.Dispose()
}
[IO.File]::Copy("$tls/server.crt", "$raw/demo_ca.crt", $true)
