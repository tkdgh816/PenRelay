package dev.penrelay.app

import dev.penrelay.app.connection.ConnectionLibrary
import dev.penrelay.app.connection.ConnectionProfiles
import dev.penrelay.app.connection.ConnectionSettings
import dev.penrelay.app.connection.RouteEditor
import dev.penrelay.app.ui.PenRelayUi

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal class HomeActions(val openCanvas: () -> Unit, val openDigitizer: () -> Unit,
    val toggleConnection: () -> Unit, val showConnectionDetails: () -> Unit, val openSettings: () -> Unit,
    val joinDirect: (scan: Boolean) -> Unit, val applyEditor: () -> Unit,
    val settingsForProfile: () -> ConnectionSettings?, val scanInvitation: () -> Unit, val enterInvitation: () -> Unit)

// 첫 화면. 모드 선택, PC 연결 상태, 연결 프로필, PC 등록 카드를 배치한다.
internal class HomeScreen(activity: Activity, private val ui: PenRelayUi, prefs: SharedPreferences,
    canvasCaption: CharSequence, actions: HomeActions) {
    val form: ScrollView
    val canvasMode: Button
    val status: TextView
    val statusInfo: TextView
    val modeStatus: TextView
    val connectToggle: Button
    val settingsToggle: Button
    val editor: RouteEditor

    init {
        val resources = activity.resources
        val wide = resources.configuration.screenWidthDp >= 760
        val home = ui.column().apply {
            clipChildren = false
            clipToPadding = false
            val side = maxOf(if (wide) 32 else 16, (resources.configuration.screenWidthDp - 1120) / 2)
            ui.inset(this, side, if (wide) 24 else 16)
        }
        form = ScrollView(activity).apply { setBackgroundColor(ui.paper); addView(home) }
        home.addView(ui.pageTitle(activity.getString(R.string.app_name)))
        val body = LinearLayout(activity).apply {
            clipChildren = false
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = android.view.Gravity.TOP
        }
        home.addView(body)
        val workspace = ui.column()
        val connections = ui.column()
        fun addColumn(column: LinearLayout, weight: Float) {
            column.clipChildren = false
            val params = if (wide) LinearLayout.LayoutParams(0,-2,weight) else LinearLayout.LayoutParams(-1,-2)
            if (wide && column === connections) params.marginStart = ui.dp(16)
            body.addView(column, params)
        }
        fun section(parent: LinearLayout, view: View) {
            parent.addView(view, LinearLayout.LayoutParams(-1,-2).apply { topMargin = ui.dp(12) })
        }
        addColumn(workspace, 1.45f)
        addColumn(connections, 1f)
        canvasMode = ui.mode(canvasCaption, R.drawable.penrelay_nib, actions.openCanvas)
        section(workspace, canvasMode)
        section(workspace, ui.mode(ui.modeText("디지타이저", "선택한 PC 모니터에 펜 입력"), R.drawable.penrelay_monitor, actions.openDigitizer))

        val setup = ui.card("PC 연결")
        section(connections, setup)
        status = ui.label("", 22, ui.ink).also(setup::addView)
        statusInfo = ui.label("").also(setup::addView)
        modeStatus = ui.label("").also(setup::addView)
        val sessionActions = ui.row().also(ui::spaceActions)
        setup.addView(sessionActions, ui.afterDescription())
        connectToggle = ui.action("연결", actions.toggleConnection).apply { ui.primary(this) }
        sessionActions.addView(connectToggle)
        sessionActions.addView(ui.action("상세 정보", actions.showConnectionDetails))
        editor = RouteEditor(ui,prefs,{ actions.joinDirect(true) },{ actions.joinDirect(false) }) { actions.applyEditor() }
        settingsToggle = ui.action("연결 방식 변경", actions.openSettings)
        setup.addView(settingsToggle, LinearLayout.LayoutParams(-1,-2).apply {
            topMargin = resources.getDimensionPixelSize(R.dimen.action_gap)
        })
        setup.addView(editor.panel, LinearLayout.LayoutParams(-1,-2).apply {
            topMargin = resources.getDimensionPixelSize(R.dimen.action_gap)
        })

        val profiles = ui.card("연결 프로필", compact = true)
        section(connections, profiles)
        profiles.addView(ConnectionProfiles(ui, ConnectionLibrary(prefs), actions.settingsForProfile) { profile ->
            editor.show(profile)
            updateEditorToggle()
            settingsToggle.post {
                settingsToggle.requestRectangleOnScreen(android.graphics.Rect(0, 0, settingsToggle.width, settingsToggle.height))
            }
        }.actions)

        val registration = ui.card("PC 등록", compact = true)
        section(if (wide) workspace else connections, registration)
        registration.addView(ui.label("PC에서 ‘기기 초대’를 연 뒤 QR 코드를 스캔하세요."))
        registration.addView(ui.rail(ui.row().apply {
            ui.spaceActions(this)
            addView(ui.action("PC 초대 QR 스캔", actions.scanInvitation))
            addView(ui.action("수동 등록", actions.enterInvitation))
            addView(ui.action("권한 설정") {
                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
            })
        }), ui.afterDescription())
    }

    fun updateEditorToggle() {
        settingsToggle.text = if (editor.open) "연결 방식 접기" else "연결 방식 변경"
    }

    fun closeEditor() {
        editor.panel.visibility = View.GONE
        updateEditorToggle()
    }
}
