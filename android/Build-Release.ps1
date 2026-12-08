param([Parameter(Mandatory)][string]$KeyStore, [string]$Alias = 'penrelay',
    [string]$BuildTools)
$ErrorActionPreference = 'Stop'
if (!$BuildTools) {
    if (!$env:ANDROID_HOME) { throw '공용 Android SDK 경로를 ANDROID_HOME에 지정하세요.' }
    $BuildTools = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
}
$signer = (Resolve-Path -LiteralPath (Join-Path $BuildTools 'apksigner.bat')).Path
if (!$env:PENRELAY_KEYSTORE_PASSWORD) { throw 'PENRELAY_KEYSTORE_PASSWORD 환경 변수에 릴리스 키 암호를 지정하세요.' }
$key = (Resolve-Path $KeyStore).Path
Push-Location $PSScriptRoot
try {
    .\gradlew.bat :app:assembleRelease
    if ($LASTEXITCODE) { throw 'Android 릴리스 빌드 실패' }
    $release = Join-Path $PSScriptRoot 'app/build/outputs/apk/release'
    $metadata = Get-Content -Raw -LiteralPath (Join-Path $release 'output-metadata.json') | ConvertFrom-Json
    $output = $metadata.elements | Where-Object type -eq 'SINGLE'
    if (@($output).Count -ne 1 -or $output.versionName -notmatch '^\d+\.\d+\.\d+$') { throw '단일 릴리스 APK의 버전을 확인할 수 없습니다.' }
    $version = $output.versionName
    $out = New-Item -ItemType Directory -Force "$PSScriptRoot/../artifacts/direct/$version.0"
    $apk = Join-Path $out "PenRelay-$version.apk"
    & $signer sign --ks $key --ks-key-alias $Alias --ks-pass env:PENRELAY_KEYSTORE_PASSWORD --v4-signing-enabled false --out $apk (Join-Path $release $output.outputFile)
    if ($LASTEXITCODE) { throw 'APK 서명 실패' }
    & $signer verify --verbose $apk
    if ($LASTEXITCODE) { throw 'APK 서명 검증 실패' }
    Get-Item $apk
} finally { Pop-Location }
