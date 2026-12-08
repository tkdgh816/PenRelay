package dev.penrelay.app.connection

import dev.penrelay.app.ui.PenRelayUi
import dev.penrelay.app.ui.PopupDialogBuilder
import dev.penrelay.app.ui.popupBody

import android.app.AlertDialog
import android.text.InputType
import android.widget.EditText
import androidx.activity.ComponentActivity
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dev.penrelay.session.ConnectionPath

// PC 초대를 QR 스캔이나 직접 입력으로 받아 등록 요청으로 넘긴다. Activity가 시작되기 전에 만들어야 한다.
internal class RegistrationFlow(private val activity: ComponentActivity, private val ui: PenRelayUi,
    private val applied: () -> ConnectionSettings, private val notice: (String) -> Unit,
    private val openSettings: () -> Unit, private val request: (PairingInvitation) -> Unit) {
    private val scanner = activity.registerForActivityResult(ScanContract()) { result -> readInvitation(result.contents) }

    fun scan() {
        scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt("PC에서 ‘기기 초대’를 누르고 QR 코드를 비추세요.")
            .setBeepEnabled(false).setBarcodeImageEnabled(false))
    }

    private fun readInvitation(scanned: String?) {
        val contents = scanned ?: run {
            notice("스캔을 마치지 못했습니다. 카메라 권한을 확인하거나 ‘연결 방식 변경’을 사용하세요.")
            return
        }
        try {
            val invitation = PairingInvitation.fromQr(contents)
            val invited = invitation.endpoint
            PopupDialogBuilder(activity).setTitle("이 PC를 등록할까요?")
                .setMessage("${invitation.pc} · ${invited.host}\n${invited.path.label} · 세션 ${invited.port} · 등록 ${invited.pairingPort}\nPC 지문 ${invitation.fingerprint}")
                .setNegativeButton("취소", null).setPositiveButton("등록 요청") { _, _ ->
                    request(invitation)
                }.show()
        } catch (_: Exception) { notice("이 앱의 PC 초대 코드를 읽을 수 없습니다. PC에서 새 초대를 열고 다시 스캔하세요.") }
    }

    fun enterManually() {
        val applied = applied()
        if (applied.host.isBlank() && applied.path != ConnectionPath.Direct) {
            notice("먼저 연결 방식을 선택하고 PC 주소를 적용하세요.")
            openSettings()
            return
        }
        val fields = ui.column().apply {
            ui.inset(this,20,8)
            addView(ui.label("${applied.path.label} · ${applied.host} · 등록 포트 ${applied.pairingPort}", 16, ui.ink)
                .apply { setPadding(0, 0, 0, ui.dp(8)) })
        }
        fun field(label: String, hidden: Boolean): EditText {
            fields.addView(ui.label(label))
            return EditText(activity).apply {
                setSingleLine()
                isSaveEnabled = false
                if (hidden) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                fields.addView(this)
            }
        }
        val pin = field("PC 공개키 지문",false)
        val secret = field("일회용 비밀",true)
        val dialog = PopupDialogBuilder(activity).setTitle("PC 수동 등록")
            .setView(popupBody(fields)).setNegativeButton("취소",null).setPositiveButton("등록 요청",null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val fingerprint = pin.text.toString().trim().uppercase()
            val token = secret.text.toString().trim()
            when {
                !PairingInvitation.validFingerprint(fingerprint) -> pin.error = "PC 초대 화면의 지문을 확인하세요."
                !PairingInvitation.validToken(token) -> secret.error = "PC 초대 화면의 일회용 비밀을 확인하세요."
                else -> { dialog.dismiss(); request(PairingInvitation(applied, fingerprint, token, applied.host)) }
            }
        }
    }
}
