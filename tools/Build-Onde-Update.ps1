[CmdletBinding()]
param([string]$OutputDirectory = 'dist/onde-update', [switch]$UseLocalDebugKey)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Android-Deployment.ps1"
$repo = Split-Path $PSScriptRoot
$android = Find-AndroidEnvironment $repo
if ($UseLocalDebugKey) {
    $store = Join-Path $env:USERPROFILE '.android/debug.keystore'
    $alias = 'androiddebugkey'
    $passwordArguments = @('--ks-pass', 'pass:android', '--key-pass', 'pass:android')
} else {
    $store = $env:PLUXY_ONDE_KEYSTORE
    $alias = $env:PLUXY_ONDE_KEY_ALIAS
    if (!$store -or !$alias -or !$env:PLUXY_ONDE_STORE_PASSWORD -or !$env:PLUXY_ONDE_KEY_PASSWORD) {
        throw 'Configurez PLUXY_ONDE_KEYSTORE, PLUXY_ONDE_KEY_ALIAS, PLUXY_ONDE_STORE_PASSWORD et PLUXY_ONDE_KEY_PASSWORD.'
    }
    $passwordArguments = @('--ks-pass', 'env:PLUXY_ONDE_STORE_PASSWORD', '--key-pass', 'env:PLUXY_ONDE_KEY_PASSWORD')
}
$store = (Resolve-Path -LiteralPath $store).Path
$output = if ([IO.Path]::IsPathRooted($OutputDirectory)) { $OutputDirectory } else { Join-Path $repo $OutputDirectory }
[void][IO.Directory]::CreateDirectory($output)
Push-Location (Join-Path $repo 'client')
try {
    & ./gradlew.bat :onde:assembleRelease :onde:lintRelease --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Échec de compilation Onde.' }
} finally { Pop-Location }

$unsigned = Join-Path $repo 'client/onde/build/outputs/apk/release/onde-release-unsigned.apk'
$partial = Join-Path $output ("onde-" + [Guid]::NewGuid().ToString('N') + '.apk')
try {
    $sign = Invoke-AndroidCommand $android.Java (@('-jar', $android.Signer, 'sign', '--v4-signing-enabled', 'false',
        '--ks', $store, '--ks-key-alias', $alias) + $passwordArguments + @('--out', $partial, $unsigned))
    if ($sign.Code -ne 0) { throw "Échec de signature Onde.`n$($sign.Text)" }
    $info = Get-AndroidApkInfo $partial $android
    if ($info.Package -ne 'com.pluxy.onde') { throw 'Identité APK Onde incorrecte.' }

    $apkPath = Join-Path $output 'Pluxy-Onde.apk'
    if (Test-Path -LiteralPath $apkPath) {
        $prior = Get-AndroidApkInfo $apkPath $android
        if (Compare-Object @($prior.Certificates) @($info.Certificates)) { throw 'La clé de signature Onde a changé.' }
        if ($info.VersionCode -lt $prior.VersionCode) { throw 'Version antérieure à celle déjà préparée.' }
    }
    $manifest = [ordered]@{
        schema = 1
        apk = [ordered]@{
            name = 'Pluxy-Onde.apk'
            package = $info.Package
            version_name = $info.VersionName
            version_code = $info.VersionCode
            min_sdk = $info.MinSdk
            sha256 = $info.Sha256
            signing_cert_sha256 = @($info.Certificates)
        }
    }
    Move-Item -LiteralPath $partial -Destination $apkPath -Force
    [IO.File]::WriteAllText((Join-Path $output 'ONDE_BUILD_INFO.json'), ($manifest | ConvertTo-Json -Depth 4))
    Write-Output "Onde $($info.VersionName) : $apkPath"
} finally {
    if (Test-Path -LiteralPath $partial) { Remove-Item -LiteralPath $partial }
}