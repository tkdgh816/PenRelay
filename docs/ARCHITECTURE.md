# 아키텍처

## 소유권과 호출 경로

```text
MotionEvent → PenSample 수집 → Android 모드 선택
  Digitizer → 정규화 → 인증된 세션 → TCP → Windows 세션 검사 → 좌표 매핑 → Win32 PT_PEN
  Canvas    → Android 문서·비트맵 → 태블릿 렌더
                                ├→ 미리보기 획 ─┐
                                └→ 확정 픽셀 ──┴→ TCP → Windows 읽기 전용 복제본 → Win2D
```

Android UI 스레드에서 이벤트가 재사용되기 전에 필요한 현재값과 history를 복사한다. 펜 ID는 pointer index와 구별한다. 제품에서는 기록·네트워크·압축을 별도 작업으로 넘긴다. 진단 앱의 동기 TSV 쓰기는 센서 확인용이다. Android 캔버스는 터치 즉시 그리며 전송 지연이 로컬 프레임을 막지 않게 한다.

Windows에서는 전송 어댑터가 바이트를 넘기고 세션 계층이 인증·버전·순서·모드를 검증한다. Digitizer 처리기만 주입기를 소유한다. Canvas 처리기는 복제본과 임시 획만 소유한다. UI 스레드는 뷰모델 상태와 뷰어 갱신 통지만 받는다. 연결 및 주입기는 XAML/Dispatcher를 참조하지 않는다. 단위 시험에는 바이트 스트림, 단조 시계와 주입기 대역만 둔다.

## 모니터와 입력 수명

1. 입력면에서 뷰 원점·inset을 제거하고 회전 방향을 적용한다. 보정은 세 개 이상의 비공선 기준점으로 구한 affine 변환을 사용한다. 대상과 방향이 바뀌면 보정을 무효화한다.
2. 종횡비 유지 시 태블릿 입력면 내부에 모니터 비율의 가장 큰 직사각형을 가운데 둔다. 사각형 안의 점을 `u,v ∈ [0,1]`로 정규화한다. 바깥 DOWN은 무시하고 진행 중 경계를 넘으면 취소 후 새 DOWN을 기다린다. 전체 영역 매핑은 별도 설정이다.
3. Per-Monitor V2 문맥에서 모니터의 전체 물리 픽셀 사각형을 구한다. 바탕 화면 좌표는 `desktopX = left + round(u × (width − 1))`이며 y도 동일하다. 이 단계에서는 음수 원점을 보존한다. 주입 어댑터에서 가상 화면 좌상단을 빼 `ptPixelLocation = (desktopX − virtualLeft, desktopY − virtualTop)`로 변환하고, 수신 앱이 보고한 바탕 화면 좌표와 비교한다. 창의 DIP나 작업 표시줄 제외 작업 영역을 대입하면 모서리 시험이 실패한다. [주입 좌표 기준](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-injectsyntheticpointerinput)
4. Windows의 단일 펜을 범위 밖 → 호버 → 접촉 → 호버/범위 밖으로 추적한다. 호버 없는 DOWN도 허용한다. pressure 유효 시 측정 범위로 정규화하고 0–1024에 제한한다. Android tilt/orientation에서 화면 회전 후의 펜 방향 벡터를 구하고 XZ/YZ 투영 각도를 Windows 도 단위로 변환한다. 방위의 기준·부호는 네 방향 실측으로 고정한다. 축이 없거나 확인되지 않으면 해당 penMask 비트를 비운다.
5. 모드 변경·연결 단절·포커스 정책에 따른 중지·모니터 제거 시 기존 주입 큐를 막고 마지막 위치에서 접촉을 해제한 뒤 장치를 폐기한다. 실패 시 오류와 Win32 코드를 기록하고 새 세션과 새 접촉을 요구한다.

합성 펜 장치는 PT_PEN 및 maxCount=1을 사용한다. 플래그와 수신 앱의 판정은 실측 대상이다. [장치 생성](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-createsyntheticpointerdevice) · [펜 속성](https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-pointer_pen_info)

## Canvas 복제

Android는 문서 ID, 단조 증가 revision, 확정 픽셀, 진행 중 획을 관리한다. Windows는 마지막 확정 버퍼 위에 임시 획을 겹쳐 그린다. 취소는 임시 획을 제거한다. 확정 델타는 더러워진 사각 영역, 기준 revision, 포함한 획 ID를 가진다. 전체 검증을 마치면 버퍼를 한 번에 교체하고 해당 미리보기를 제거한다. 델타가 유실되거나 접속이 바뀌면 Android에서 최신 전체 스냅샷을 받는다. 확대·DPI·GPU 장치 재생성은 표시 자원만 바꾸며 복제본에서 다시 그린다. GPU 색 변환 전의 픽셀 규약은 [프로토콜](PROTOCOL.md)에 있다. [Win2D DPI](https://learn.microsoft.com/en-us/windows/apps/develop/win2d/dpi-and-dips) · [픽셀 형식](https://learn.microsoft.com/en-us/windows/apps/develop/win2d/pixel-formats)

## 저장소와 UI 경계

| 수정할 기능 | 처음 읽을 코드 | 상태와 다음 호출 |
| --- | --- | --- |
| Android 연결·등록 | [ConnectionActivity](../android/app/src/main/java/dev/penrelay/app/ConnectionActivity.kt) → [TabletConnection](../android/app/src/main/java/dev/penrelay/app/connection/TabletConnection.kt) | Activity가 권한과 사용자 선택을 전달한다. 첫 화면 배치는 [HomeScreen](../android/app/src/main/java/dev/penrelay/app/HomeScreen.kt), PC 초대를 받는 대화상자는 [RegistrationFlow](../android/app/src/main/java/dev/penrelay/app/connection/RegistrationFlow.kt), 상태 문구는 [ConnectionStatusText](../android/app/src/main/java/dev/penrelay/app/connection/ConnectionStatusText.kt), 연결 중 실시간 송신과 보관함 동기화의 수명은 [CanvasLink](../android/app/src/main/java/dev/penrelay/app/canvas/sync/CanvasLink.kt)가 맡는다. TabletConnection이 연결 시도와 취소 수명을 소유하고, 세대가 일치하는 결과를 UI 스레드로 보낸다. `:session`이 인증·재접속·프레임 큐를 담당한다. |
| Android Digitizer | [DigitizerScreen](../android/app/src/main/java/dev/penrelay/app/digitizer/DigitizerScreen.kt) → [DigitizerSurface](../android/app/src/main/java/dev/penrelay/app/digitizer/DigitizerSurface.kt) | 모드 승인 시 받은 모니터 범위로 입력면을 만든다. 입력면이 접촉과 보정을 추적하고 화면이 해당 epoch의 펜 배치를 큐에 넣는다. |
| Android Canvas | [CanvasEditorScreen](../android/app/src/main/java/dev/penrelay/app/canvas/ui/CanvasEditorScreen.kt) → [CanvasSurface](../android/app/src/main/java/dev/penrelay/app/canvas/editor/CanvasSurface.kt) → [CanvasDocument](../android/app/src/main/java/dev/penrelay/app/canvas/editor/CanvasDocument.kt) | 진행 중 획은 View에 속한다. PageBook이 연결한 StrokeStore의 트랜잭션이 성공하면 문서가 확정 이미지와 편집 이력을 교체한다. |
| Canvas 동기화 | [LiveCanvasPublisher](../android/app/src/main/java/dev/penrelay/app/canvas/sync/LiveCanvasPublisher.kt) · [LibrarySyncPublisher](../android/app/src/main/java/dev/penrelay/app/canvas/sync/LibrarySyncPublisher.kt) | 실시간 게시자는 모드 epoch와 픽셀 ACK를 추적한다. 보관함 게시자는 세션에서 별도의 배치와 저장 커서를 추적한다. |
| Windows 호스트와 펜 입력 | [HostWindow 연결 화면](../windows/PenRelay.Desktop/Connection/HostWindow.Connection.cs) → [HostSession](../windows/PenRelay.Desktop/Connection/HostSession.cs) → [SessionListener](../windows/PenRelay.Host/Connection/SessionListener.cs) → [SessionControl](../windows/Core/Protocol/SessionControl.cs) | 리스너가 등록·인증 세션을 열고 Core가 인증 lease 안에서 모드와 순서를 검사한다. 호스트는 모드별 처리기를 `SessionRoutes`에 담아 넘긴다. 등록 승인 대기는 [PairingApproval](../windows/PenRelay.Host/Connection/PairingApproval.cs), 호스트 인증서는 [HostIdentity](../windows/PenRelay.Host/Connection/HostIdentity.cs)가 맡는다. DigitizerPen이 접촉 상태를 변경하고 MonitorPen이 선택한 모니터에 주입한다. |
| Windows Canvas | [CanvasReplica](../windows/Core/Canvas/Live/CanvasReplica.cs) · [PageLibrary](../windows/Core/Canvas/Library/PageLibrary.cs) → [CanvasWorkspace](../windows/PenRelay.Desktop/CanvasWorkspace.xaml.cs) | 실시간 복제본은 검증된 이미지와 임시 미리보기를 소유한다. 보관함 수신기는 기기별 확정 기록을 저장한다. 화면은 현재 페이지 선택과 읽기 요청의 취소를 담당한다. |

Android 앱은 `:session`을 참조한다. `:sensor-diagnostics`는 원시 센서 기록용 독립 앱이다. Windows의 Desktop과 SessionFixture는 모두 PenRelay.Host와 Core를 참조한다. SessionFixture의 CLI와 Desktop의 진단 창은 같은 진단 호스트 어댑터를 사용한다. PenFixture는 Win32 펜 구조체 선언을 제품과 공유하는 로컬 진단 실행기다.

제품 셸은 NavigationView와 Frame을 사용한다. Dashboard에서 페어링 상대·연결·활성 모드를 확인하고, Digitizer에서 모니터/비율/보정을 설정한다. Canvas는 읽기 전용, Settings는 네트워크·신뢰 기기 해제·테마, Diagnostics는 센서 유효성·지연·오류를 제공한다. 연결 실패 시 InfoBar에 원인과 재연결/재페어링 동작을 표시한다. 밝은/어두운/시스템 테마와 고대비는 테마 리소스를 따른다. 오버레이는 같은 CanvasReplica를 구독하는 별도 창이다. 항상 위와 클릭 통과는 본창에서 켜고 끄며 재실행 시 꺼진 상태로 시작한다. [NavigationView](https://learn.microsoft.com/en-us/windows/apps/design/controls/navigationview)
