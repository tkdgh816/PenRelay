# 변경 이력

버전마다 사용자에게 보이는 변화와 구조 변경을 적는다. 0.11.24 이전의 변경은 Git 이력에 있다.

## 0.11.26 · 2026-12-08

- 동작은 그대로 두고 Windows의 세션 처리와 연결 대기, 태블릿의 연결 화면을 역할별 파일로 나눴다. 구성은 [아키텍처](ARCHITECTURE.md)에 있다.
- 줄바꿈과 들여쓰기 규칙을 `.gitattributes`와 `.editorconfig`로 저장소에 고정했다.
- 패키지 · `artifacts/direct/0.11.26.0/PenRelay-0.11.26.apk`, `artifacts/direct/0.11.26.0/PenRelay-0.11.26.0-x64-Dev.msix`

## 0.11.25 · 2026-12-08

- 이전 버전의 상대 앱과 통신하려고 남겨 둔 분기를 제거하고 협상 프로토콜 버전을 1.1로 올렸다. 근거는 [D-30](DECISIONS.md)에 있다.
- 프로토콜 버전이 다른 앱이 연결하면 양쪽 화면에 어느 앱을 업데이트해야 하는지 표시한다.
- APK를 MSIX와 같은 Windows 인증서 저장소의 인증서로 서명한다. 서명 키가 바뀌어 0.11.24 이하의 태블릿 앱은 지우고 다시 설치해야 한다. 절차는 [개발 환경과 빌드](DEVELOPMENT.md)에 있다.
- 패키지 · `artifacts/direct/0.11.25.0/PenRelay-0.11.25.apk`, `artifacts/direct/0.11.25.0/PenRelay-0.11.25.0-x64-Dev.msix`
