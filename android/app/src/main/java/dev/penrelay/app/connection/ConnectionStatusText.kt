package dev.penrelay.app.connection

import dev.penrelay.session.ConnectionPath

// 연결 화면과 상세 정보 창에 표시할 문구를 현재 상태에서 만든다.
internal data class ConnectionStatusText(
    val online: Boolean, val permissionPending: Boolean, val pairing: Boolean, val attempting: Boolean,
    val endpoint: ConnectionSettings, val registered: Boolean, val registeredPc: String?, val directHost: String,
    val label: String, val failure: String, val sync: String, val canvasAck: String, val notice: String) {
    val summary get() = when {
        online -> "연결됨"
        permissionPending -> "권한 요청 중"
        pairing -> "PC 등록 중"
        attempting -> "연결 시도 중"
        else -> "연결되지 않음"
    }
    val action get() = when {
        online -> "연결 해제"
        attempting || permissionPending -> "연결 취소"
        else -> "연결"
    }
    // 상세 정보 창의 본문
    val details: String get() {
        val addressLabel = when (endpoint.path) {
            ConnectionPath.Direct -> "Wi-Fi Direct PC 주소"
            ConnectionPath.Wifi -> "Wi-Fi PC 주소"
            ConnectionPath.Reverse -> "ADB 루프백 주소"
            ConnectionPath.Tether -> "USB 테더링 PC 주소"
        }
        val pc = if (registered) registeredPc ?: "등록된 PC" else "없음"
        return listOf("연결 방식 · ${endpoint.path.label}", "등록된 PC · $pc",
            "$addressLabel · ${if (endpoint.path == ConnectionPath.Direct) directHost.ifBlank { "그룹 연결 시 확인" } else endpoint.host.ifBlank { "미설정" }}",
            "세션 포트 · ${endpoint.port}     등록 포트 · ${endpoint.pairingPort}",
            label,failure,sync,canvasAck,notice).filter { it.isNotBlank() }.distinct().joinToString("\n")
    }
    // 첫 화면의 연결 카드에서 요약 아래에 두는 줄
    val overview get() = listOf(endpoint.path.label, label, failure, notice)
        .filter { it.isNotBlank() && it != summary }.distinct().joinToString("\n")

    companion object {
        fun retryHint(path: ConnectionPath) = when (path) {
            ConnectionPath.Reverse -> " · 케이블과 PC의 USB 포트 도구를 확인해 주세요."
            ConnectionPath.Tether -> " · USB 테더링과 PC의 USB 주소를 확인해 주세요."
            ConnectionPath.Direct -> " · 무선 그룹이 끊겼으면 연결 방식 변경에서 PC 연결 QR을 다시 스캔하거나 코드를 입력하세요."
            ConnectionPath.Wifi -> " · 두 기기가 같은 Wi-Fi인지, PC의 연결 대기와 방화벽 허용 여부를 확인하세요."
        }
    }
}
