# 시험 기록

실행한 시험의 결과를 날짜순으로 적는다. 절차와 판정 기준은 [시험 계획](TEST_PLAN.md)에 있다. 0.11.24 이전 버전의 기록은 이 문서에서 지웠고 Git 이력에 남아 있다.

## 2026-12-08 자동 회귀 기준선과 획 보관함 수신 검사

Windows 11 Pro x64 빌드 26300, 커밋 `c7bf6c6`의 소스 폴더 재배치 이후 구조에서 실행했다. 태블릿은 연결하지 않았다. Android 세션 시험의 TLS 상대는 같은 PC에서 실행한 Windows 시험 호스트다.

| 대상 | 실행과 관찰 |
| --- | --- |
| 빌드 · ENV-01 | Windows `SessionFixture`와 `PenRelay.Desktop` x64 Debug 경고 0, 오류 0. Android `:app:assembleDebug`와 `:session:assembleDebug` 성공. SDK XML 버전 경고 1건 |
| 기존 자동 회귀 · NET-01, SEC-01, SES-01, DG-02, DG-03, CV-02 | `vectors`, `pairing-checks`, `pen-checks`, `canvas-checks`가 모두 종료 코드 0. `:session:testDebugUnitTest`에 `-Pp1Host`를 지정해 프레임 3개, TLS 루프백 1개, 전송 6개 통과, 실패·건너뜀 0개 |
| 획 보관함 수신 · CV-01, SES-01 | `canvas-checks`에 추가한 검사. 세션이 쓰는 `PageLibrary` 수신 경로에 64×48 캔버스와 두 표본짜리 획 다섯 개를 보냈다. 매 단계 뒤 보관함 파일을 복사해 디스크에 커밋된 획과 캔버스 버전을 읽었다 |

획 보관함 검사의 단계별 관찰은 다음과 같다.

| 조건 | 관찰 |
| --- | --- |
| 빈 보관함의 첫 전체 대조 | 시작 커서는 빈 ID와 순번 0. 획 두 개를 순서대로 요청했고, 한 획을 두 조각으로 나눠 보낸 중간에는 응답이 없었다. 마지막 획을 받기 전에는 목록을 게시하지 않았다 |
| 커서가 이어지는 변경 묶음 | 삭제 한 개와 추가 한 개를 보냈을 때 추가된 획 한 개만 요청했다. 열어 둔 페이지의 표시용 사본과 디스크 내용이 같은 두 획으로 바뀌었다 |
| 묶음 도중 세션 종료 | 삭제를 적용하고 새 획의 첫 조각만 보낸 뒤 세션을 닫았다. 다시 연 보관함의 커서, 캔버스 버전, 획이 직전 커밋과 같았다 |
| 어긋난 기준 | PC의 현재 커서와 다른 기준으로 시작한 묶음을 거부했다 |
| 해시가 다른 본문 | 목록의 해시와 한 비트 다른 본문을 거부했고 디스크 내용은 그대로였다 |
| 다른 보관함으로 전체 대조 | 해시가 같은 획은 다시 요청하지 않았고, 없는 획 한 개만 요청했다. 목록에 없는 획은 지워졌고 커서가 새 보관함으로 바뀌었다 |

검사가 실패를 잡는지 확인하려고 Windows의 획 해시 비교를 임시로 끈 빌드에서 같은 명령을 실행했다. 해시 거부 단계에서 예외로 끝났고, 코드를 되돌린 뒤 다시 통과했다. 이 검사는 Windows 수신 쪽만 다룬다. 태블릿의 `StrokeStore`가 변경 목록을 만드는 경로와 실제 네트워크의 단절은 [시험 계획](TEST_PLAN.md#아직-실행하지-않은-항목)의 미실행 항목으로 남는다.

## 2026-12-08 호환 분기 제거 뒤 자동 회귀 · 0.11.25

Windows 11 Pro x64 빌드 26300에서 [D-30](DECISIONS.md)의 변경을 단계마다 적용한 뒤 같은 명령을 실행했다. 태블릿은 연결하지 않았다.

| 대상 | 실행과 관찰 |
| --- | --- |
| 빌드 · ENV-01 | Windows `SessionFixture`와 `PenRelay.Desktop` x64 Debug 경고 0, 오류 0. Android `:app:assembleDebug`, `:session:assembleDebug`, `:app:compileDebugAndroidTestKotlin` 성공 |
| 자동 회귀 · NET-01, SEC-01, SES-01, DG-02, DG-03, CV-02 | `vectors`, `pairing-checks`, `pen-checks`, `canvas-checks`가 모두 종료 코드 0. `:session:testDebugUnitTest` 10개 통과, 실패·건너뜀 0개 |
| 실시간 미리보기 형식 · CV-02 | `canvas-checks`의 미리보기를 필압 포함 [x, y, p]와 `offset`, 브러시 속성으로 보냈다. 앞선 표본 수와 맞지 않는 `offset`의 조각은 무시되어 표본 수가 그대로였다 |
| 제목만 바뀐 묶음 · CV-01 | 획 보관함 검사의 일곱 번째 단계. 같은 커서에 제목만 넣은 묶음이 획 요청 없이 완료됐고, 캔버스 버전은 그대로였으며 보관함을 다시 열어도 제목이 남았다. 이전의 `pages.json` 방식 제목 검사를 대체한다 |
| 버전 협상 · NET-01 | 루프백에서 1.3과 1.1을 함께 제시하면 1.1을 선택했다. 2.0만 또는 1.0만 제시하면 Windows가 빈 세션 ID의 Close에 `reason: version`, 1, 1을 담아 보낸 뒤 닫았다. 다른 버전의 Welcome을 받은 Android 세션 API는 버전 불일치 오류를, 버전 필드가 없는 Welcome에는 형식 오류를 냈다 |

협상 시험을 추가하면서 결함 하나를 고쳤다. 버전 필드가 없는 Welcome을 버전 불일치로 분류하던 것을 형식 오류로 나눴다.

## 2026-12-08 구조 분해와 서명 방식 변경 · 0.11.26

Windows 11 Pro x64 빌드 26300. 동작을 바꾸지 않고 세션 처리와 연결 화면을 여러 파일로 나눈 뒤 실행했다.

| 대상 | 실행과 관찰 |
| --- | --- |
| 빌드 · ENV-01 | Windows `SessionFixture`와 `PenRelay.Desktop` x64 Debug 경고 0, 오류 0. Android `:app:assembleDebug`, `:app:compileDebugAndroidTestKotlin` 성공 |
| 자동 회귀 · NET-01, SEC-01, SES-01, DG-02, DG-03, CV-01, CV-02 | `vectors`, `pairing-checks`, `pen-checks`, `canvas-checks`가 모두 종료 코드 0. `:session:testDebugUnitTest` 10개 통과, 실패·건너뜀 0개 |
| 버전 안내 문구 · NET-01 | 루프백에서 상대가 2.0만 제시하면 태블릿 앱을, 1.0만 제시하면 PC 앱을 업데이트하라는 오류 문구가 나왔다 |
| 패키지 서명 · ENV-01 | APK를 Windows 인증서 저장소의 인증서로 서명했고 `apksigner verify`가 v3 서명과 서명자 1명을 확인했다 |
| 실기기 | 사용자가 0.11.25와 0.11.26을 태블릿과 PC에 설치해 연결 화면, 캔버스 필기와 보관함 동기화, 디지타이저 전환이 동작한다고 알렸다. 항목별 관찰값, 기기 모델과 OS 버전은 기록하지 않았다 |
