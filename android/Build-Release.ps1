param([Parameter(Mandatory)][string]$CertificateThumbprint, [string]$BuildTools)
$ErrorActionPreference = 'Stop'
if (!$BuildTools) {
    if (!$env:ANDROID_HOME) { throw '공용 Android SDK 경로를 ANDROID_HOME에 지정하세요.' }
    $BuildTools = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
}
$signer = (Resolve-Path -LiteralPath (Join-Path $BuildTools 'apksigner.bat')).Path
# 서명 키는 Windows 인증서 저장소(CurrentUser\My)에 두고 지문으로 고른다. 암호는 쓰지 않는다.
$thumbprint = $CertificateThumbprint -replace '[^0-9A-Fa-f]'
$certificate = Get-Item -LiteralPath "Cert:\CurrentUser\My\$thumbprint" -ErrorAction SilentlyContinue
if (!$certificate -or !$certificate.HasPrivateKey) { throw "개인 키가 있는 서명 인증서를 찾을 수 없습니다: $thumbprint" }
# Java는 저장소의 인증서를 표시 이름 별칭으로 부르므로 SHA-256 지문이 같은 별칭을 찾는다.
$digest = [BitConverter]::ToString([Security.Cryptography.SHA256]::HashData($certificate.RawData)) -replace '-', ':'
$entries = & keytool '-J-Duser.language=en' -list -storetype Windows-MY -keystore NONE 2>$null
$alias = for ($i = 1; $i -lt $entries.Count; $i++) {
    if ($entries[$i] -like "*$digest*") { $entries[$i - 1] -replace ', PrivateKeyEntry,\s*$' }
}
if (@($alias).Count -ne 1) { throw "Java에서 서명 인증서의 별칭을 하나로 정할 수 없습니다: $thumbprint" }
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
    # 인증서 저장소는 암호를 받지 않는다. apksigner가 입력을 기다리지 않도록 빈 값을 넘긴다.
    & $signer sign --ks NONE --ks-type Windows-MY --ks-key-alias $alias --ks-pass pass: --key-pass pass: --v4-signing-enabled false --out $apk (Join-Path $release $output.outputFile)
    if ($LASTEXITCODE) { throw 'APK 서명 실패' }
    & $signer verify --verbose $apk
    if ($LASTEXITCODE) { throw 'APK 서명 검증 실패' }
    Get-Item $apk
} finally { Pop-Location }
