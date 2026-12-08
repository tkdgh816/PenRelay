# 시험 계획

시험마다 준비물, 재현 명령, 판정 기준을 적는다. 실행한 결과는 [시험 기록](TEST_LOG.md)에 날짜별로 남긴다. 판정 수치와 반복 횟수 중 제품 목표로 합의되지 않은 값은 제안값이다.

## P0-E · 도구와 빌드 재현

[개발 환경과 빌드](DEVELOPMENT.md)의 플랫폼별 명령을 독립적으로 실행한다. Android는 `sensor-diagnostics-debug.apk` 생성, 실행 Activity 등록 및 서명된 debug APK 여부를 확인한다. Windows는 빌드 후 생성된 exe를 `--diagnostics`로 실행하고 창 제목·장치 상태·대각선을 확인한다. 빌드, 창 실행, 장치 생성, 이벤트 수신은 각각 다른 결과 칸에 기록한다. 새 PC에서는 Gradle Wrapper의 JAR/배포판 해시, Android SDK 경로, dotnet SDK/런타임·Windows SDK·App Runtime x64 버전을 먼저 확인한다. [Gradle 공식 체크섬](https://gradle.org/release-checksums/)

## P0-S · Galaxy Tab S9 FE+와 실제 S펜 필요

### 반복 시험 절차

1. 모델, Android/API, One UI 빌드, S펜 종류, 에어 커맨드/버튼 설정, 화면 방향·해상도와 주사율을 기록한다. 앱은 루팅 없이 debug APK로 설치한다. 준비물은 S펜, 승인된 USB 디버깅 연결 및 로컬 adb다.
2. **기록 시작** 후 검은 면을 사용한다. 펜을 멀리서 접근→호버 이동→접촉→해제→범위 밖으로 이동하는 동작을 10회 수행한다. 닿지 않은 호버와 접촉이 구분되는지, DOWN/UP/CANCEL이 짝을 이루는지 본다.
3. 약·중·강 필압으로 각 10개 선을 긋는다. 펜을 수직으로 세우고 상·하·좌·우로 기울여 같은 선을 긋는다. 세로와 가로에서 반복한다. tilt와 orientation은 라디안, x/y는 검은 뷰의 픽셀이다. 강도별 중앙값과 축별 min/max를 계산하고 회전 전후 부호를 비교한다.
4. 호버 중/접촉 중 배럴 버튼 누르기·떼기, 손가락만 대기, 손바닥을 둔 채 필기, 두 포인터 중 하나 떼기, 그리는 중 앱 전환을 각각 5회 기록한다. 앱 전환·회전 시 파일이 닫힌다. 복귀하면 새 기록을 시작한다. 플랫폼이 취소 이벤트를 주지 않은 경우와 앱이 이를 받은 경우를 구분한다.
5. **기록 종료** 후 다음 명령으로 파일 목록을 읽고 선택한 파일을 시험 폴더로 복사한다. PowerShell에서 저장소 루트 기준으로 실행한다.

```powershell
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
& $adb -d shell run-as dev.penrelay.diagnostics ls files
$name = Read-Host '방금 기록한 pen-*.tsv 파일명'
New-Item -ItemType Directory -Force artifacts | Out-Null
& $adb -d exec-out run-as dev.penrelay.diagnostics cat "files/$name" |
    Set-Content -Encoding utf8 (Join-Path artifacts $name)
```

TSV의 `#range`는 device/source별 축 ID·최솟값·최댓값·resolution이다. 샘플은 pointer ID별로 읽는다. history 행의 batchAction/buttons/flags는 그 배치 메타데이터다. 경계 동작은 마지막 현재 행의 actionPointerId에만 적용한다. ACTION_CANCEL이면 해당 제스처 전체를 정리한다. 취소된 POINTER_UP은 해당 포인터만 롤백한다. 정규 캡처 분석에서는 toolType STYLUS/ERASER와 손가락을 구별한다. [MotionRange](https://developer.android.com/reference/android/view/InputDevice.MotionRange) · [Android 취소와 손바닥 거부](https://developer.android.com/develop/ui/views/touch-and-input/stylus-input/advanced-stylus-features)

**판정**은 축별로 한다. 좌표·접촉은 10회 모두 복원되어야 하며, 압력은 강도별 변화와 접촉 경계를 보여야 한다. tilt·방위·호버·버튼은 지원, 조건부, 미관찰로 분류하고 근거 행을 붙인다. 미관찰을 지원으로 올리지 않는다. 사용자 요구에 필요한 속성이 빠지면 미충족 ID와 대안을 결정 기록에 남긴다. 샘플 수/초와 history 비율은 수집된 값이며 패널의 물리 샘플링 주파수와 구별한다.

## P0-W 로컬 펜 주입과 수신

### 고정 궤적 재현

`windows` 폴더에서 아래 PowerShell을 실행한다. 로그는 실행별 새 디렉터리에 생성된다. 송신기는 대상이 전면에 오기를 최대 30초 기다린다. 수신 창의 제목 표시줄을 클릭해 활성화하고 흰 시험면이 보이는 상태로 둔다. 창이 가려지거나 대상이 바뀌면 송신을 중단한다.

```powershell
dotnet build ./PenRelay.Desktop/PenRelay.Desktop.csproj -p:Platform=x64
dotnet build ./PenFixture/PenFixture.csproj
$out = (New-Item -ItemType Directory -Path "../artifacts/P0-W-$(Get-Date -Format yyyyMMdd-HHmmss-fff)").FullName
$exe = './PenRelay.Desktop/bin/x64/Debug/net10.0-windows10.0.26100.0/win-x64/PenRelay.Desktop.exe'
$rx = Start-Process $exe -ArgumentList "--p0-receive `"$out/received.tsv`"" -PassThru
$null = $rx.WaitForInputIdle(10000)
./PenFixture/bin/Debug/net10.0/PenFixture.exe $rx.Id 80 105 "$out/sent.tsv"
./PenFixture/Compare-Receiver.ps1 "$out/sent.tsv" "$out/received.tsv"
```

앱 비교는 이름에 `P0-W-pressure`가 들어간 새 빈 이미지를 그림판 또는 Krita에서 연다. 송신기에 해당 앱의 PID, **세 획 전체가 캔버스 안에 들어가는 클라이언트 시작 좌표**와 새 TSV 경로를 전달한다. 시작점에서 오른쪽 120 px, 아래쪽 96 px 및 브러시 반지름만큼 여유를 둔다. PNG로 저장한 뒤 같은 열에서 세 획의 굵기를 비교한다.

### 접촉 중 중단·취소 복구 · DG-03

PowerShell 7에서 앞 절의 두 프로젝트를 빌드한 뒤 `windows` 폴더에서 실행한다. 스크립트는 새 결과 폴더와 수신 창을 만든다. 수신 창을 전면에 두고 흰 입력면이 보이도록 한다. 호스트 강제 종료 대상은 스크립트가 해당 회차에 시작한 시험 프로세스다.

```powershell
$rx = './PenRelay.Desktop/bin/x64/Debug/net10.0-windows10.0.26100.0/win-x64/PenRelay.Desktop.exe'
$tx = './PenFixture/bin/Debug/net10.0/PenFixture.exe'
$out = "../artifacts/P0-W-recovery-$(Get-Date -Format yyyyMMdd-HHmmss-fff)"
./PenFixture/Invoke-RecoveryTest.ps1 -ReceiverExe $rx -SenderExe $tx -OutputDirectory $out
```

### 전체 P0-W 시험 항목

1. 수신 창을 일반 사용자 권한으로 열고 사용자 시작 동작으로 시험한다. 테스트 지점이 수신 창 안에 있을 때만 진행한다. 송신기에서 SDK 헤더와 C# x64 ABI의 POINTER_INFO, POINTER_PEN_INFO, POINTER_TYPE_INFO union의 크기·필드 오프셋을 대조한다. 오류는 호출 직후 GetLastError로 기록한다.
2. PT_PEN, maxCount=1을 생성하고 고정 ID로 호버 UPDATE(INRANGE) → DOWN(INRANGE, INCONTACT) → UPDATE(INRANGE, INCONTACT) → UP → 범위 이탈 순서를 재생한다. 수직 펜, X/Y 각각 양·음 기울기, 배럴 눌림/해제, 압력 128/512/896을 개별 시험한다. mask가 없는 축과 실제 0인 축도 별도 벡터로 구분한다.
3. 수신 창은 WM_POINTER 계열 메시지의 ID로 즉시 GetPointerType/GetPointerPenInfo를 읽는다. 병합된 MOVE는 GetPointerPenInfoHistory로 비교한다. 각 경계, 펜 mask/flags, 픽셀 위치, pressure, tiltX/Y와 송신 값을 함께 저장한다. 이어 실제 설치된 Windows Ink 드로잉 앱 한 개에서 같은 브러시와 속도로 필압 단계를 그려 앱 이름·버전·설정·선 굵기 변화를 기록한다.
4. 접촉 중 전송 중단, 취소, 호스트 중지, 모드 변경을 각각 10회 반복한다. 활성 접촉이 0으로 돌아오고 새 DOWN 전에는 선이 이어지지 않아야 한다. 종료 주입 실패도 장치 정리와 복구 상태로 이어져야 한다.

**판정**은 생성, API 호출 성공, 수신기의 PT_PEN/속성 일치, 대상 앱에서의 동작을 각각 기록한다. 수신기 경계 누락·중복 0건, 고정 압력과 유효 기울기의 수신값 일치가 기준이다. 앱의 브러시가 필압을 무시하면 해당 앱 결과를 조건부 또는 미지원으로 둔다. [Microsoft 주입 규약](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-injectsyntheticpointerinput) · [수신 및 history](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-getpointerpeninfo)

## P0-M · 좌표, 회전과 DPI

순수 매핑 함수에는 좌상/우상/중앙/좌하/우하, 여백 접촉, 음수 원점, 마지막 픽셀, 세로 회전 fixture를 넣는다. 예를 들어 1920×1080 모니터의 left=-1920, top=0이면 좌우 끝의 바탕 화면 x는 -1920과 -1이다. 가상 화면 left도 -1920일 때 주입 x는 0과 1919다. 자동 시험 기준은 반올림 오차 1픽셀 이내다.

**실물 모니터 2대가 필요한 시험**은 좌측/상단 보조 화면, 서로 다른 DPI(예: 100%와 150%), 세로 회전, 주입 중 디스플레이 분리다. 각 지점의 예상/실제 데스크톱 좌표를 저장한다. 합성 지점 오차 1픽셀 이내, 여백에서 DOWN 0건, 화면 분리 뒤 눌림 0건을 확인한다. 사람의 펜 보정 오차는 별도로 9점 실측해 중앙값과 최댓값을 남긴다.

## P0-C · 확정 픽셀과 Win2D

양단 파일 기반 실험으로 시작한다. 16×16 투명/반투명/불투명 RGBA fixture에 네 모서리 표식과 겹치는 획을 넣는다. Android에서 full 한 번, 사각 영역 delta 두 번을 내보내고 Windows에서 각 revision을 적용한다. 중간 조각 누락, 잘못된 baseRev, 취소된 획, 중복 End를 재생한다. 수신 확인 전의 버퍼가 화면에 게시되는지 센다.

각 정상 revision 및 full 복구 후 두 정규 버퍼의 바이트 차이 0, 잘못된 revision 게시 0, 확정 후 중복 미리보기 0이 통과 조건이다. Win2D 실제 뷰어는 100% 및 150% DPI에서 모서리·색상·투명 합성을 확인한다. CPU 버퍼 일치와 GPU 표시 결과를 따로 기록한다.

## P0-L · 지연 기준선

동일 장치 안에서 Android eventTime→처리 시작(uptime 시간축), 복사→큐→송신, Windows 수신→디코드→주입 반환/그리기 제출 구간을 측정한다. 시계 단위와 실제 해상도를 기록한다. 양단 시간은 Ping/Pong 4개 시각으로 RTT = (t4−t1)−(t3−t2)를 구한다. 원격 시계 오프셋 추정은 ((t2−t1)+(t3−t4))/2이며 비대칭 경로 오차가 남는다. 편도 추정에는 RTT/2 수준의 불확실성과 보정 시점을 표시한다.

로컬 재생 및 **실제 Wi-Fi/기기**에서 워밍업 후 각각 30초씩 3회 실행한다. 입력 수, queue depth, p50/p95/p99, 드롭·연결 종료 수, AP 조건·해상도·로그 쓰기 유무를 남긴다. TSV 동기 기록의 비용이 포함된 수치는 제품 지연으로 사용하지 않는다. 펜촉부터 실제 픽셀 발광까지는 두 화면과 펜을 한 프레임에 담는 고속 카메라 시험으로 분리한다. Phase 0 완료 조건은 재현 가능한 기준선과 오차 기록이다. 성능 목표치는 측정 후 결정한다.

## P1-L 통신 기준선

저장소 루트에서 PowerShell로 재현한다.

```powershell
Set-Location windows
dotnet build .\SessionFixture\SessionFixture.csproj
.\SessionFixture\bin\Debug\net10.0\SessionFixture.exe vectors ..\tests\fixtures\p1-frames.tsv
.\SessionFixture\bin\Debug\net10.0\SessionFixture.exe pairing-checks
Set-Location ..\android
.\gradlew.bat :session:assembleDebug :session:testDebugUnitTest '-Pp1Host=../windows/SessionFixture/bin/Debug/net10.0/SessionFixture.exe'
```

C# 벡터 시험과 등록 상태 시험은 각각 독립 실행할 수 있다. Android 쪽 명령에서 `-Pp1Host`를 생략하면 TLS 루프백 시험을 건너뛴다.

실기기 자동 시험은 PC와 태블릿이 같은 LAN에 있고 USB 디버깅을 승인한 상태에서 아래와 같이 재현한다. Python 3 시험 도구가 임시 사용자 키와 신뢰 목록을 만들고 USB로 확인한 기기 지문과 TLS 후보가 일치할 때만 승인한다.

```powershell
# 저장소 루트에서 시작. PC 호스트는 위의 Windows 명령으로 빌드한다.
Set-Location android
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
Set-Location ..
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
& $adb -d install -r android/app/build/outputs/apk/debug/app-debug.apk
& $adb -d install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
$pcAddress = Read-Host '태블릿에서 접근할 PC LAN 주소'
python -X utf8 tests/wifi_check.py $pcAddress --host windows/SessionFixture/bin/Debug/net10.0/SessionFixture.exe
```

API 37 권한 시험은 위 APK 두 개를 설치한 권한 초기 상태의 전용 AVD에서 `adb -e shell am instrument -w -r -e check permission dev.penrelay.app.test/dev.penrelay.app.WifiCheck`로 실행한다. `PERMISSION-DENIED 0`, `PERMISSION-GRANTED`, `PASS`를 확인한다. 허용 후 네트워크 시험은 같은 Python 명령에 PC 주소 `127.0.0.1`, `--serial <에뮬레이터 ID> --device-address 10.0.2.2`를 사용한다.
연결 앱의 등록·연결·중지 버튼 검증은 같은 전용 AVD 명령에 `--ui`를 추가해 실행한다.

## P2-A 디지타이저

### 재현

1. Windows에서 `dotnet build .\PenRelay.Desktop\PenRelay.Desktop.csproj -p:Platform=x64`를 실행한다. `SessionFixture\bin\x64\Debug\net10.0\SessionFixture.exe monitors`와 `pen-checks`로 화면 이름과 모의 시험 결과를 확인한다.
2. 태블릿 잠금을 해제한다. 저장소의 `android` 폴더에서 `.\gradlew.bat :app:installDebug :app:installDebugAndroidTest -Pp2Lab`를 실행한다. 시험 APK는 일반 앱과 별개의 앱 ID와 키 저장소를 사용한다. 입력면 독립 시험은 `adb -d shell am instrument -w -r -e check pen-geometry dev.penrelay.app.p2lab.test/dev.penrelay.app.WifiCheck`로 실행한다.
3. 저장소 루트에서 아래 PowerShell을 실행한다. 시험 동안 수신 창이 각 모니터를 덮는다. 실시간 시험은 태블릿의 세 단계 안내를 따르고, 재생 시험은 태블릿에서 펜을 떨어뜨린 상태로 실행한다.

   ```powershell
   $pc = Read-Host '태블릿에서 접근할 PC 주소'
   $monitor = Read-Host 'monitors 출력의 모니터 이름'
   $options = @('--host', 'windows/SessionFixture/bin/x64/Debug/net10.0/SessionFixture.exe',
       '--receiver', 'windows/PenRelay.Desktop/bin/x64/Debug/net10.0-windows10.0.26100.0/win-x64/PenRelay.Desktop.exe')
   $run = Get-Date -Format yyyyMMdd-HHmmss
   python -X utf8 tests/p2_check.py $pc $monitor "artifacts/P2-live-$run" @options
   $recording = Read-Host 'P0-S에서 기록한 S펜 3획 TSV 경로'
   python -X utf8 tests/p2_check.py $pc $monitor "artifacts/P2-replay-$run" @options --replay $recording
   ```

## P3-C Canvas

재현하려면 Android 폴더에서 `.\gradlew.bat -Pp2Lab :app:installDebug :app:installDebugAndroidTest`, Windows 폴더에서 `dotnet build ./PenRelay.Desktop/PenRelay.Desktop.csproj -p:Platform=x64`를 실행한다. Windows 고정 픽셀 검사는 같은 폴더에서 `.\SessionFixture\bin\x64\Debug\net10.0\SessionFixture.exe canvas-checks`로 실행한다. 실기기 시험은 저장소 루트에서 아래 명령을 사용한다. Python과 Pillow, USB 디버깅을 승인한 태블릿 한 대가 필요하다.

```powershell
$pc = Read-Host '태블릿에서 접속할 PC의 LAN 주소'
python -X utf8 -u tests/p3_check.py $pc --fixture
python -X utf8 -u tests/p3_check.py $pc
```

두 번째 실행에서는 태블릿 안내에 맞춰 왼쪽에 한 획을 긋고, 오프라인 안내가 뜨면 오른쪽에 한 획을 긋는다. 시험기가 연결 중단·재접속, 양단 해시, 이전 획의 보존, 창 픽셀 증가를 판정한다.

## P4-U USB

### 재현

P3-C와 같은 WinUI 빌드 및 `-Pp2Lab` 앱·계측 APK를 설치한다. USB 디버깅을 승인한 태블릿 한 대를 연결하고 화면을 켠 채 저장소 루트에서 실행한다. 결과 디렉터리는 새 경로를 사용한다.

```powershell
$pc = Read-Host '태블릿의 Wi-Fi에서 접속할 PC 주소'
python -X utf8 -u tests/p4_check.py $pc artifacts/P4-comparison-new
python -X utf8 -u tests/p4_check.py $pc artifacts/P4-cable-new --recovery physical
```

두 번째 명령이 `READY-CABLE`을 출력하면 케이블을 뽑고 8초 이상 지난 뒤 다시 연결한다. USB 테더링을 제공하는 기기는 첫 명령에 `--tether <PC의 USB IPv4 주소>`를 추가한다. 시험기는 경로마다 실제 Android 라우팅 인터페이스와 양단 해시를 확인한다.

테더링 케이블 시험은 두 번째 명령에 `--tether <PC의 USB IPv4 주소>`도 지정한다. 재인식 직후 태블릿이 제공한 USB 기능을 기록하고 테더링이 꺼진 경우 켜 달라고 안내한다. 수동으로 켠 시점과 새 세션이 열린 시점을 별도로 기록한다.

디지타이저 측정에는 P2-A 재현 절차의 모니터·수신기·원본 TSV를 사용한다. 다음 세 명령은 같은 모니터에 전용 수신 창을 열고, 원본 3획에 이어 두 번째 획을 원래 시간 간격과 history로 재생한다. 원본 USB 주소는 시험할 때마다 해당 PC의 주소로 지정한다.

```powershell
python -X utf8 -u tests/p2_check.py $pc $monitor artifacts/P4-pen-wifi-new @options --replay $recording --latency
python -X utf8 -u tests/p2_check.py 127.0.0.1 $monitor artifacts/P4-pen-adb-new @options --path Reverse --replay $recording --latency
$usb = Read-Host 'PC의 USB 네트워크 어댑터 주소'
python -X utf8 -u tests/p2_check.py $usb $monitor artifacts/P4-pen-tether-new @options --path Tether --replay $recording --latency
```

## P5-D · Windows 제품 셸과 실제 태블릿

재현 시 Android 폴더에서 `.\gradlew.bat -Pp2Lab :app:installDebug :app:installDebugAndroidTest`를 실행한다. Windows에서 기본 제품 창을 열고 호스트를 중지한 상태에서 저장소 루트의 PowerShell로 다음을 실행한다. `$monitor`는 앱에서 표시한 실제 디스플레이 이름이다. 필기 기록, 페어링 비밀 및 SDK는 Git에서 제외한다.

```powershell
$app = Get-Process PenRelay.Desktop | Where-Object MainWindowTitle -in '펜 릴레이','Pen Relay'
$monitor = Read-Host '시험할 디스플레이 이름'
.\tests\Invoke-P5Tablet.ps1 -ProcessId $app.Id -Monitor $monitor
# 자동 재생은 -Recording <실제 S펜 TSV>, 오버레이 픽셀 시험은 -VerifyOverlay 추가
# Wi-Fi와 테더링은 -Route Wifi 또는 Tether 및 -Address <PC의 해당 IPv4> 지정
.\tests\Invoke-P5Accessibility.ps1 -ProcessId $app.Id -TemporaryHighContrast
# 이미 등록한 일반 앱을 연결 설정 화면으로 연 뒤 실제 버튼 중앙을 탭하는 회귀 시험
python -X utf8 tests/p5_android_controls.py
```

## P4-D Wi-Fi Direct

- Windows에서 Wi-Fi Direct 대기를 시작한 뒤 태블릿에서 PC 연결 QR 스캔과 20자리 수동 입력을 각각 시도한다. 수동 입력에서 코드 표시를 켰다가 끄고 입력값이 유지되는지 확인한다. Windows에서 해당 태블릿을 승인한다.
- 무선 그룹 연결 QR과 기기 등록 QR을 바꿔 스캔했을 때 잘못된 용도가 안내되는지, 대기를 다시 시작하면 새 코드와 QR이 생성되는지 확인한다.
- 그룹 소유자와 클라이언트의 실제 IP, 인터페이스, 두 TCP 포트와 인증 상태를 대조한다. 처음 등록할 때는 양쪽 지문을 대조하고, 등록된 기기는 기존 키로 세션이 열리는지 확인한다.
- Canvas의 오프라인 변경이 PC에 반영되는지, Digitizer의 모드 승인과 펜 수신이 이루어지는지 확인한다. 무선 그룹을 해제하고 다시 형성한 뒤 재등록 없이 새 세션을 열어 확인한다.

## 이후 단계의 독립 시험

| 시험 | 입력과 실패 조건 | 완료 증거 |
| --- | --- | --- |
| P1-L | 메모리 스트림 및 TLS loopback에 헤더를 1바이트씩 전달, 연속 프레임, 과대 길이, 잘린 EOF, 키 폐기, 동일 비밀 재사용, major 불일치, 구세션 재생, LAN 권한 거부 | 양 언어 동일 벡터, 무인증 데이터 수락 0, 재연결 시 ID 변경, 대기열 상한 준수 |
| P2-A | 펜 TSV 재생, 가짜 주입기와 실제 모니터에서 접촉 중 끊기/모드 전환 | 선택 모니터로만 전달, 눌림과 이전 epoch 재생 0건, Canvas에 주입기 호출 0회 |
| P3-C | 네트워크 없는 Android 필기, 수신기 느리게 하기, 중도 종료 후 재접속 | Android 입력 지속, 마지막 revision 전체 해시 일치, 부분 게시 0, 시스템 주입 0 |
| P4-U | 같은 기록을 Wi-Fi·USB 후보에 각각 재생, 케이블 분리와 재연결 | 같은 이벤트 경계/픽셀 해시, RTT·큐·CPU·대역폭 비교표, 필요한 권한/설정 명시 |
| P5-D | 깨끗한 Windows 프로필에서 설치·업데이트·제거, 키보드 탐색·고대비, 오류 복구, 오버레이 전환 | 5개 화면 접근, 설정 복원, 복구 동작 성공, 클릭 통과 해제 가능 |

## 결과 기록 형식

실행 결과는 [시험 기록](TEST_LOG.md)에 날짜, 버전, 환경과 함께 적는다. 한 실행마다 `artifacts/<날짜>-<시험ID>/`에 원본을 보관하고 공유용 기록에서는 기기 일련번호·주소·필기 내용을 제거한다. 결과표 열은 시험 ID, 요구사항 ID, 버전/환경, 입력 fixture, 기대값, 관찰값, 판정(통과/실패/조건부/미실행), 증거 파일, 다음 조치다. Phase 0 종료 검토에서 P0-E/S/W/M/C/L을 모두 판정하고 미지원 요구와 남은 장비 시험을 승인 없이 완료로 승격하지 않는다.

## 아직 실행하지 않은 항목

태블릿이나 수동 확인이 필요한데 결과를 기록하지 않은 항목이다. 코드에 해당 경로가 있다는 사실을 통과 근거로 쓰지 않는다. 실행하면 [시험 기록](TEST_LOG.md)에 남기고 이 표에서 지운다.

| 시험 | 요구사항 | 미실행 항목과 확인할 관찰 | 가장 가까운 기존 기록 |
| --- | --- | --- | --- |
| P3-C | CV-02 | 0.11.3 필압·질감 미리보기, 0.11.5 저장 직후 획 표시, 0.11.7 지우개 미리보기의 실기기 관찰. [캔버스의 PC 필기 표시](CANVAS_PREVIEW.md#완료-기준)의 네 상황(1초 전후의 뗌과 멈춤, 긴 곡선·반투명 마커·질감 펜의 배치 경계, 뗌·취소·페이지 변경·연결 해제 뒤 잔류 미리보기 0개, 서로 다른 버전 연결)을 각각 기록한다 | P3-C의 첫 획 관찰은 기본 좌표 미리보기 1개와 확정 뒤 0개까지다 |
| P3-C | CV-02 | 확대했거나 표시 배율이 100%를 넘는 창에서, 벡터 동기화를 기다리는 동안 유지되는 미리보기와 확정 화면의 겹침·깜빡임. DPI 100%와 150%에서 각각 확인한다 | DPI 100%·150% 간 비교는 P3-C에서 범위 밖으로 명시 |
| P3-C | CV-02, SES-01 | 발표 중 재접속 시 첫 전체 스냅샷이 확정될 때까지 PC에 진행 중인 획이 보이지 않는 시간 | 재접속 후 해시 일치는 확인했고 공백 시간은 측정하지 않았다 |
| P3-C | CV-01, SES-01 | 0.11.0 획 단위 보관함의 태블릿 쪽과 양단 동작. 태블릿이 PC 커서에 맞춰 변경분 또는 전체 목록을 만드는지, 묶음 전송 중 단절 뒤 다음 접속에서 이어받는지를 실기기 두 대로 확인한다. 태블릿의 목록 생성을 직접 검사하는 시험 코드는 없다 | Windows 수신 쪽은 [시험 기록](TEST_LOG.md)의 2026-12-08 자동 검사로 확인했다. 오프라인 r2 복구 기록은 픽셀·PNG 전송 방식에서 얻었다 |
| P3-C | CV-01 | 태블릿 앱 프로세스를 종료하고 다시 연 뒤 획이 복원되는지 | P3-C에서 범위 밖으로 명시. 재시작 후 복원 기록은 페이지 제목뿐이다 |
| P3-C | CV-01 | PC가 꺼진 상태에서 그리고 태블릿 앱을 닫은 뒤, PC를 켜고 태블릿 앱을 다시 열었을 때 전송 조작 없이 PC 보관함에 반영되는지. 태블릿 앱이 닫힌 채 PC만 켠 경우에 PC에 보이는 내용과 안내도 기록한다 | 단절 중 앱을 열어 둔 채 그린 획의 복구만 확인했다 |
| P5-D | 명세 ID 없음 | Windows 캔버스의 **복사** 뒤 이미지 입력을 받는 대화창, 오피스 문서, 브라우저 편집기에 붙여넣기. 대상 앱과 버전, 붙여넣은 이미지의 크기와 배경을 기록한다 | 캔버스 회귀 검증에서 별도의 수동 시험 항목으로 남겼다 |
| P2-A | DG-03 | S펜을 누른 채 종료 신호 없이 무선 연결이 끊기는 경우. 3초 감시가 세션을 닫은 뒤 수신 창의 잔류 접촉 0건과, 끊긴 시점부터 UP까지의 시간을 기록한다 | 실기기 단절 조건은 PC가 소켓을 닫는 경우였다. 3초 종료는 루프백에서 3,005 ms로 측정했다 |
| P2-A | DG-02, DG-03 | 모니터 구성이 바뀐 뒤 태블릿이 디지타이저를 다시 요청할 때 양쪽 화면에 표시되는 안내와, 대기를 다시 시작한 뒤의 복구 | 케이블 분리 중 잔류 접촉은 P2-A에서 미실측으로 명시 |
| P2-A | DG-01, IN-01 | 태블릿의 물리 S펜으로 Windows Ink 드로잉 앱에 그린 획의 필압별 굵기 | 드로잉 앱의 굵기 변화는 P0-W의 로컬 합성 입력에서만 확인했다 |
| P4-D | NET-02, CV-01 | Wi-Fi Direct 경로에서 물리 S펜 필압, 새 기기의 QR 등록, 캔버스의 오프라인 변경 반영 | 2026-11-23 회차에 합성 스타일러스 한 획과 기존 등록의 재인증까지 확인했다 |
| P2-A부터 P5-D | 전체 | 소스 폴더를 재배치한 구조에서 태블릿이 필요한 시험(`androidTest`의 `canvas-editor`, `pen-geometry`, `canvas-offline`과 `tests/`의 실기기 스크립트)의 재실행 | PC에서 도는 자동 회귀 시험은 [시험 기록](TEST_LOG.md)의 2026-12-08 실행에서 통과했다 |

0.11.25에서 호환 분기를 제거한 뒤([D-30](DECISIONS.md)) 다시 확인할 항목이다.

| 시험 | 요구사항 | 미실행 항목과 확인할 관찰 |
| --- | --- | --- |
| P3-C | CV-02 | 펜·연필·형광펜 필기, 부분 지우개, 획 지우개, 실행 취소·다시 실행이 PC 화면에 이전과 같이 보이는지. 플래그 대신 PC의 첫 화면 요청을 기준으로 송신을 시작하도록 바꿨다 |
| P3-C | CV-01, SES-01 | 태블릿의 보관함 송신. 첫 연결의 전체 대조, 필기 뒤 변경분 전송, 페이지 추가·삭제·제목 변경, 전송 중 단절 뒤 재접속에서 PC 보관함이 태블릿과 같아지는지. `LibrarySyncPublisher`와 `StrokeStore`의 페이지 파일 전송 분기를 제거했고 이 경로에는 PC에서 도는 자동 시험이 없다 |
| P1-L | NET-01 | 프로토콜 버전이 다른 두 앱을 연결했을 때 양쪽 화면에 업데이트할 앱이 맞게 표시되는지. 프로토콜 버전이 같으면 안내 없이 연결되는지 |
| P4-D | NET-02 | 초대 QR 등록. 포트 두 개를 필수로 읽도록 바꿨다 |
