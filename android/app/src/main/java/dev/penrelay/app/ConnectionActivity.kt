package dev.penrelay.app

import dev.penrelay.app.canvas.library.CanvasBookViewModel
import dev.penrelay.app.canvas.library.PageEntry
import dev.penrelay.app.canvas.sync.LibrarySyncPublisher
import dev.penrelay.app.canvas.sync.LiveCanvasPublisher
import dev.penrelay.app.canvas.ui.CanvasEditorScreen
import dev.penrelay.app.connection.ConnectionLibrary
import dev.penrelay.app.connection.ConnectionProfiles
import dev.penrelay.app.connection.ConnectionSettings
import dev.penrelay.app.connection.PairingInvitation
import dev.penrelay.app.connection.RouteEditor
import dev.penrelay.app.connection.TabletConnection
import dev.penrelay.app.connection.WifiDirectLink
import dev.penrelay.app.digitizer.DigitizerScreen
import dev.penrelay.app.digitizer.DigitizerSurface
import dev.penrelay.app.ui.PenRelayUi
import dev.penrelay.app.ui.PopupDialogBuilder
import dev.penrelay.app.ui.WindowInsetsLayout
import dev.penrelay.app.ui.popupBody

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.WindowManager
import android.widget.*
import android.view.View
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.activity.result.contract.ActivityResultContracts
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONObject
import dev.penrelay.session.*

class ConnectionActivity : ComponentActivity() {
    private val scanner = registerForActivityResult(ScanContract()) { result -> readInvitation(result.contents) }
    private val lanPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val resume = pending
        pending = null
        if (granted) resume?.invoke()
        else notice("LAN 권한이 필요합니다. 권한 설정 후 다시 연결해 주세요.")
        refreshStatus()
    }
    private val direct by lazy { WifiDirectLink(this) }
    private var directHost = ""
    private val nearby = android.Manifest.permission.NEARBY_WIFI_DEVICES
    private val nearbyPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val resume = pending
        pending = null
        if (granted) resume?.invoke() else notice("주변 기기 권한이 필요합니다. 권한 설정에서 허용해 주세요.")
        refreshStatus()
    }
    private val directScanner = registerForActivityResult(ScanContract()) { result ->
        if (path == ConnectionPath.Direct) {
            val contents = result.contents
            if (contents == null) {
                if (!editor.open) openSettings()
            } else permitted { direct.scanResult(contents, ::onDirectReady, ::directFailure) }
        }
    }
    private fun directPermission() = checkSelfPermission(nearby) == android.content.pm.PackageManager.PERMISSION_GRANTED
    private val tabletConnection by lazy {
        TabletConnection(this, direct::endpoint, { directHost = it }, { failure("연결 실패 · PC의 대기 주소를 확인하세요.\n${it.localizedMessage}") }) {
            registeringAt = null
            modeStatus.text = ""
            refreshStatus()
        }
    }
    private val ui by lazy { PenRelayUi(this) }
    private val prefs by lazy { getPreferences(MODE_PRIVATE) }
    private lateinit var applied: ConnectionSettings
    private val path get() = applied.path
    private lateinit var editor: RouteEditor
    private lateinit var settingsToggle: Button
    private lateinit var connectToggle: Button
    private var workStatus: Button? = null
    private lateinit var status: TextView
    private lateinit var statusInfo: TextView
    private lateinit var modeStatus: TextView
    private var registeredPc: String? = null
    private var pairingNeeded = false
    private var registeringAt: ConnectionSettings? = null
    private val pairing get() = registeringAt != null
    private var registered = false
    private var disconnectedByUser: Boolean
        get() = prefs.getBoolean("disconnected-by-user",false)
        set(value) { prefs.edit().putBoolean("disconnected-by-user",value).apply() }
    private var pending: (() -> Unit)? = null
    private lateinit var canvasMode: Button
    private fun canvasModeText() = ui.modeText("캔버스", "오프라인 필기 · ${book.title(book.selected)}")
    private lateinit var form: ScrollView
    @Volatile internal var outbox: SessionOutbox? = null
        private set
    internal var onRoundTrip: ((Long) -> Unit)? = null
    private var desired: TransportMode? = null
    private var surface: DigitizerSurface? = null
    private val canvasView get() = canvasEditor.canvasView
    private var liveCanvas: LiveCanvasPublisher? = null
    private lateinit var edges: WindowInsetsLayout
    private fun showContent(view: View) {
        edges.removeAllViews()
        edges.addView(view)
    }
    internal var canvasAck = ""
        private set
    internal var onCanvasAck: ((Long,String) -> Unit)? = null
    private var canvasNotice = ""
    private var statusDialog: AlertDialog? = null
    private var lastFailure = ""
    private val book by lazy { ViewModelProvider(this)[CanvasBookViewModel::class.java].book }
    private val document get() = book.document
    private var librarySync: LibrarySyncPublisher? = null
    private var syncStatus = ""
    private var connectionLabel = "연결 대기 중"
    private val canvasEditor: CanvasEditorScreen by lazy {
        CanvasEditorScreen(this, ui, book, { liveCanvas }, ::onCommittedEdit, ::selectPage,
            ::workCommands, ::returnHome) { requestMode(TransportMode.Digitizer) }
    }
    private val pageActions get() = canvasEditor.pageActions
    private fun onCommittedEdit(deferEdits: Boolean = true) {
        canvasEditor.refreshCommittedPage()
        liveCanvas?.notifyOverlayEdit()
        librarySync?.scheduleLibrarySync(deferEdits)
        liveCanvas?.requestPixelPublish()
        updateCanvasStatus()
    }
    private var restartCanvasMode = false
    private fun selectPage(page: PageEntry) {
        book.select(page)
        librarySync?.selectionChanged()
        if (canvasView == null) return
        val live = liveCanvas != null || restartCanvasMode
        canvasView?.cancelStroke()
        closeLiveCanvas()
        canvasEditor.detach()
        showCanvas()
        val queue = outbox
        if (live && queue != null) {
            restartCanvasMode = true
            fun request() {
                if (outbox !== queue || desired != TransportMode.Canvas || book.selected !== page) return
                when (queue.selectMode(TransportMode.Canvas)) {
                    OfferResult.BUSY -> canvasView?.postDelayed({ request() },32)
                    else -> restartCanvasMode = false
                }
            }
            request()
        }
    }
    private fun returnHome() {
        if (surface != null) disconnect() else { desired = null; showForm() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pageActions.exportId = savedInstanceState?.getString("export-id")
        pageActions.exportRevision = savedInstanceState?.getLong("export-revision", -1) ?: -1
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (surface != null || canvasView != null) returnHome()
                else if (editor.open) finishEditing {}
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
            }
        })
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val wide = resources.configuration.screenWidthDp >= 760
        val home = ui.column().apply {
            clipChildren = false
            clipToPadding = false
            val side = maxOf(if (wide) 32 else 16, (resources.configuration.screenWidthDp - 1120) / 2)
            ui.inset(this, side, if (wide) 24 else 16)
        }
        form = ScrollView(this).apply { setBackgroundColor(ui.paper); addView(home) }
        edges = WindowInsetsLayout(this)
        setContentView(edges)
        showContent(form)
        canvasEditor.notesOpen = savedInstanceState?.getBoolean("notes-open") ?: false
        canvasEditor.filmstripOpen = savedInstanceState?.getBoolean("filmstrip") ?: false
        // 모든 모드가 같은 Activity 콘텐츠 루트를 쓰므로 전환·회전 때에도 버튼을 시스템 바 아래에 둔다.
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
        val lightBars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (resources.getBoolean(R.bool.light_system_bars)) lightBars else 0,lightBars)
        edges.requestApplyInsets()
        val hostKey = AndroidPairing.registeredHost(this)
        registered = hostKey != null
        applied = ConnectionSettings.load(prefs)
        registeredPc = prefs.getString("pc-name",null)
        home.addView(ui.pageTitle(getString(R.string.app_name)))
        val body = LinearLayout(this).apply {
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
        canvasMode = ui.mode(canvasModeText(), R.drawable.penrelay_nib) {
            finishEditing { requestMode(TransportMode.Canvas) }
        }
        section(workspace, canvasMode)
        section(workspace, ui.mode(ui.modeText("디지타이저", "선택한 PC 모니터에 펜 입력"), R.drawable.penrelay_monitor) {
            finishEditing { requestMode(TransportMode.Digitizer) }
        })

        val setup = ui.card("PC 연결")
        section(connections, setup)
        status = ui.label("", 22, ui.ink).also(setup::addView)
        statusInfo = ui.label("").also(setup::addView)
        modeStatus = ui.label("").also(setup::addView)
        val sessionActions = ui.row().also(ui::spaceActions)
        setup.addView(sessionActions, ui.afterDescription())
        connectToggle = ui.action("연결", ::toggleConnection).apply { ui.primary(this) }
        sessionActions.addView(connectToggle)
        sessionActions.addView(ui.action("상세 정보", ::showConnectionDetails))
        editor = RouteEditor(ui,prefs,{ beginDirectJoin(scan = true) },{ beginDirectJoin(scan = false) }) { applyEditor() }
        settingsToggle = ui.action("연결 방식 변경",::openSettings)
        setup.addView(settingsToggle, LinearLayout.LayoutParams(-1,-2).apply {
            topMargin = resources.getDimensionPixelSize(R.dimen.action_gap)
        })
        setup.addView(editor.panel, LinearLayout.LayoutParams(-1,-2).apply {
            topMargin = resources.getDimensionPixelSize(R.dimen.action_gap)
        })

        val profiles = ui.card("연결 프로필", compact = true)
        section(connections, profiles)
        profiles.addView(ConnectionProfiles(ui, ConnectionLibrary(prefs), ::settingsForProfile) { profile ->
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
            addView(ui.action("PC 초대 QR 스캔") { finishEditing(::scanInvitation) })
            addView(ui.action("수동 등록") { finishEditing(::manualRegistration) })
            addView(ui.action("권한 설정") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            })
        }), ui.afterDescription())
        savedInstanceState?.getBundle("route-draft")?.let { editor.show(applied,it); updateEditorToggle() }
        connectionLabel = ""
        refreshStatus()
        if (savedInstanceState?.getBoolean("canvas-open") == true) {
            desired = TransportMode.Canvas
            showCanvas()
        }
        if (registered && !disconnectedByUser && (if (path == ConnectionPath.Direct) direct.connected else applied.host.isNotBlank()) &&
            (path == ConnectionPath.Reverse || LanPermission.allowed(this))) beginConnectionAttempt(keepCanvas = canvasView != null)
    }

    private fun scanInvitation() {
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
            PopupDialogBuilder(this).setTitle("이 PC를 등록할까요?")
                .setMessage("${invitation.pc} · ${invited.host}\n${invited.path.label} · 세션 ${invited.port} · 등록 ${invited.pairingPort}\nPC 지문 ${invitation.fingerprint}")
                .setNegativeButton("취소", null).setPositiveButton("등록 요청") { _, _ ->
                    requestRegistration(invitation)
                }.show()
        } catch (_: Exception) { notice("이 앱의 PC 초대 코드를 읽을 수 없습니다. PC에서 새 초대를 열고 다시 스캔하세요.") }
    }

    private fun manualRegistration() {
        if (applied.host.isBlank() && path != ConnectionPath.Direct) {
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
            return EditText(this).apply {
                setSingleLine()
                isSaveEnabled = false
                if (hidden) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                fields.addView(this)
            }
        }
        val pin = field("PC 공개키 지문",false)
        val secret = field("일회용 비밀",true)
        val dialog = PopupDialogBuilder(this).setTitle("PC 수동 등록")
            .setView(popupBody(fields)).setNegativeButton("취소",null).setPositiveButton("등록 요청",null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val fingerprint = pin.text.toString().trim().uppercase()
            val token = secret.text.toString().trim()
            when {
                !PairingInvitation.validFingerprint(fingerprint) -> pin.error = "PC 초대 화면의 지문을 확인하세요."
                !PairingInvitation.validToken(token) -> secret.error = "PC 초대 화면의 일회용 비밀을 확인하세요."
                else -> { dialog.dismiss(); requestRegistration(PairingInvitation(applied, fingerprint, token, applied.host)) }
            }
        }
    }
    private fun requestRegistration(invitation: PairingInvitation) {
        permitted(invitation.endpoint.path) {
            disconnectedByUser = false
            beginConnectionAttempt(endpoint = invitation.endpoint, invitation = invitation)
        }
    }
    private fun updateEditorToggle() {
        settingsToggle.text = if (editor.open) "연결 방식 접기" else "연결 방식 변경"
    }
    private fun closeEditor() {
        editor.panel.visibility = View.GONE
        updateEditorToggle()
    }
    private fun settingsForProfile(): ConnectionSettings? {
        if (!editor.open) {
            if (path == ConnectionPath.Direct || applied.host.isNotBlank()) return applied
            openSettings()
        }
        return editor.read()
    }
    private fun openSettings() {
        if (editor.open) { finishEditing {}; return }
        desired = null
        showForm()
        editor.show(applied)
        updateEditorToggle()
    }
    private fun beginDirectJoin(scan: Boolean) {
        val next = editor.read() ?: return
        if (next.path != ConnectionPath.Direct) return
        disconnect(keepCanvas = canvasView != null)
        applied = next
        next.save(prefs)
        closeEditor()
        permitted(ConnectionPath.Direct) {
            if (scan) {
                directScanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt("PC 대시보드의 Wi-Fi Direct 연결 QR을 비추세요.")
                    .setBeepEnabled(false).setBarcodeImageEnabled(false))
            } else direct.askCode(::onDirectReady, ::directFailure)
        }
    }
    private fun onDirectReady() {
        disconnectedByUser = false
        if (registered && !pairingNeeded) beginConnectionAttempt(keepCanvas = canvasView != null)
        else notice("무선 연결 완료. PC에서 기기 초대를 열고 등록 QR을 스캔하세요.")
    }
    private fun directFailure(message: String) {
        if (!editor.open) openSettings()
        notice(message)
    }
    private fun applyEditor(after: () -> Unit = {}) {
        if (!editor.changed(applied)) { closeEditor(); after(); return }
        val next = editor.read() ?: return
        val reconnect = tabletConnection.attemptActive && !pairing &&
            (next.path != path || next.host != applied.host || next.port != applied.port)
        val mode = desired
        if (reconnect || pairing) disconnect(keepCanvas = canvasView != null)
        if (path == ConnectionPath.Direct && next.path != path) direct.release()
        applied = next
        ConnectionLibrary(prefs).remember(next)
        next.save(prefs)
        closeEditor()
        connectionLabel = ""
        lastFailure = ""
        canvasNotice = ""
        refreshStatus()
        if (reconnect) permitted {
            val resumeMode = desired ?: mode
            beginConnectionAttempt(keepCanvas = canvasView != null)
            desired = resumeMode
        }
        after()
    }
    private fun finishEditing(after: () -> Unit) {
        if (!editor.open) { after(); return }
        if (!editor.changed(applied)) { closeEditor(); after(); return }
        PopupDialogBuilder(this).setTitle("연결 방식 변경을 적용할까요?")
            .setMessage("적용하면 새 연결 설정을 사용합니다. 현재 연결 중이면 변경한 주소와 방식으로 다시 연결합니다.")
            .setPositiveButton("적용") { _,_ -> applyEditor(after) }
            .setNegativeButton("변경 버리기") { _,_ -> closeEditor(); after() }
            .setNeutralButton("계속 편집",null).show()
    }
    private fun toggleConnection() {
        if (tabletConnection.attemptActive || outbox != null || pending != null) {
            disconnectedByUser = true
            if (path == ConnectionPath.Direct) direct.release()
            disconnect(keepCanvas = canvasView != null)
            return
        }
        finishEditing {
            when {
                path == ConnectionPath.Direct && !direct.connected -> openSettings()
                !registered || pairingNeeded -> PopupDialogBuilder(this)
                    .setTitle(if (registered) "PC를 다시 등록해 주세요" else "연결할 PC를 등록해 주세요")
                    .setMessage("PC에서 ‘기기 초대’를 연 뒤 QR 코드를 스캔하거나 초대 정보를 직접 입력하세요.")
                    .setPositiveButton("QR 스캔") { _,_ -> scanInvitation() }
                    .setNeutralButton("수동 등록") { _,_ -> manualRegistration() }
                    .setNegativeButton("취소",null).show()
                applied.host.isBlank() && path != ConnectionPath.Direct -> openSettings()
                else -> permitted { disconnectedByUser = false; beginConnectionAttempt(keepCanvas = canvasView != null) }
            }
        }
    }
    private fun failure(message: String, disconnected: Boolean = false) {
        connectionLabel = if (disconnected) "연결 끊김" else "연결 실패"
        lastFailure = message
        refreshStatus()
    }
    private fun requestMode(mode: TransportMode) {
        val queue = outbox
        if (mode == TransportMode.Canvas && queue == null) {
            desired = mode
            showCanvas()
            if (registered && !disconnectedByUser && !tabletConnection.attemptActive && pending == null &&
                (path != ConnectionPath.Direct || direct.connected) &&
                (path == ConnectionPath.Reverse || LanPermission.allowed(this))) beginConnectionAttempt(keepCanvas = true)
            return
        }
        if (queue == null) {
            if (registered && (tabletConnection.attemptActive || pending != null)) { desired = mode; return }
            if (path == ConnectionPath.Direct && !direct.connected) { openSettings(); return }
            if (registered) permitted { disconnectedByUser = false; beginConnectionAttempt(); desired = mode }
            else notice("PC에서 기기를 초대하고 이 태블릿을 등록한 뒤 연결하세요.")
            return
        }
        when (queue.selectMode(mode)) {
            OfferResult.ACCEPTED -> {
                desired = mode
                closeLiveCanvas()
                if (mode == TransportMode.Canvas) showCanvas() else showForm()
                modeStatus.text = "모드 전환 중"
            }
            OfferResult.BUSY -> { disconnect(); notice("송신 대기열이 가득 차 연결을 중지했습니다.") }
            else -> notice("연결 또는 모드 승인을 기다려 주세요.")
        }
    }
    private fun showForm() {
        if (surface != null || canvasView != null) {
            surface = null
            canvasEditor.detach()
            workStatus = null
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            canvasMode.text = canvasModeText()
            showContent(form)
        }
    }
    private fun closeLibrarySync() {
        librarySync?.close()
        librarySync = null
        syncStatus = ""
    }

    private fun closeLiveCanvas() {
        liveCanvas?.close()
        liveCanvas = null
        canvasAck = ""
        updateCanvasStatus()
    }
    private val connectionSummary get() = when {
        outbox != null -> "연결됨"
        pending != null -> "권한 요청 중"
        pairing -> "PC 등록 중"
        tabletConnection.attemptActive -> "연결 시도 중"
        else -> "연결되지 않음"
    }
    private val actionLabel get() = when {
        outbox != null -> "연결 해제"
        tabletConnection.attemptActive || pending != null -> "연결 취소"
        else -> "연결"
    }
    private fun connectionInfo(): String {
        val endpoint = registeringAt ?: applied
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
            connectionLabel,lastFailure,syncStatus,canvasAck,canvasNotice).filter { it.isNotBlank() }.distinct().joinToString("\n")
    }
    private fun showConnectionDetails() {
        statusDialog = PopupDialogBuilder(this).setTitle(connectionSummary).setMessage(connectionInfo())
            .setPositiveButton("닫기",null)
            .setNegativeButton("연결 방식 변경") { _,_ -> openSettings() }
            .setNeutralButton(actionLabel) { _,_ -> toggleConnection() }
            .show().apply { setOnDismissListener { if (statusDialog === this) statusDialog = null } }
    }
    private val workStatusText get() = if (outbox != null) "연결됨" else "연결 안 됨"
    private fun workConnectionButton() = ui.toolbarAction(workStatusText,::showConnectionDetails).apply {
        setSingleLine()
        ui.insetButton(this,8,4)
        minWidth = maxOf(ui.actionMinWidth, kotlin.math.ceil(paint.measureText("연결 안 됨")).toInt() + paddingLeft + paddingRight)
        tooltipText = "연결 정보"
        workStatus = this
    }
    private fun workCommands(sidebar: Boolean, showMenu: (View) -> Unit) = ui.commandGroup(sidebar).apply {
        addView(workConnectionButton())
        addView(ui.toolbarAction("메뉴") {}.apply { setOnClickListener { showMenu(it) } })
    }
    private fun updateCanvasStatus() {
        val summary = connectionSummary
        if (status.text != summary) status.text = summary
        workStatus?.let { if (it.text != workStatusText) it.text = workStatusText }
        val info = connectionInfo()
        val endpoint = registeringAt ?: applied
        val overview = listOf(endpoint.path.label, connectionLabel, lastFailure, canvasNotice)
            .filter { it.isNotBlank() && it != summary }.distinct().joinToString("\n")
        if (statusInfo.text != overview) statusInfo.text = overview
        if (connectToggle.text != actionLabel) connectToggle.text = actionLabel
        statusDialog?.let {
            it.setTitle(summary); it.setMessage(info)
            it.getButton(AlertDialog.BUTTON_NEUTRAL).text = actionLabel
        }
    }
    private fun refreshStatus() = updateCanvasStatus()
    private fun notice(message: String) {
        canvasNotice = message
        refreshStatus()
    }
    private fun showCanvas() {
        if (canvasView == null) {
            surface = null
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            showContent(canvasEditor.build())
        }
        updateCanvasStatus()
    }
    private fun openAcknowledgedMode(frame: Frame) {
        val queue = outbox ?: return
        if (queue.id != frame.sessionId) return
        val ack = JSONObject(frame.payload.decodeToString())
        if (ack.getString("mode") == "Canvas") {
            restartCanvasMode = false
            closeLiveCanvas()
            canvasNotice = ""
            val epoch = ack.getString("modeEpoch")
            liveCanvas = LiveCanvasPublisher(document, queue, epoch, ack.getBoolean("liveCanvas"),
                loadFailed = { message -> runOnUiThread { if (liveCanvas?.epoch == epoch) notice(message) } }) { revision, hash ->
                canvasAck = "PC r$revision · $hash"; onCanvasAck?.invoke(revision,hash); updateCanvasStatus()
            }
            if (desired == TransportMode.Canvas) showCanvas()
            modeStatus.text = "캔버스 모드"
            return
        }
        val screen = DigitizerScreen(ui, ack)
        if (screen.width <= 0 || screen.height <= 0) {
            desired = null
            notice("PC에서 대상 모니터를 선택하고 디지타이저 호스트를 실행해 주세요.")
            return
        }
        val pen = screen.createInputSurface(queue) {
            disconnect()
            notice("송신 지연으로 접촉을 종료했습니다. 다시 연결해 주세요.")
        }
        showForm()
        surface = pen
        modeStatus.text = "디지타이저 모드"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showContent(screen.build(pen, ::workCommands, ::returnHome) { requestMode(TransportMode.Canvas) })
    }
    private fun permitted(route: ConnectionPath = path, action: () -> Unit) {
        if (route == ConnectionPath.Direct && !directPermission()) {
            if (pending == null) { pending = { permitted(route, action) }; refreshStatus(); nearbyPermission.launch(nearby) }
        } else if (route == ConnectionPath.Reverse || LanPermission.allowed(this)) action()
        else if (pending == null) { pending = action; refreshStatus(); lanPermission.launch(LanPermission.NAME) }
    }
    private fun disconnect(keepCanvas: Boolean = false) {
        tabletConnection.disconnect()
        directHost = ""
        connectionLabel = ""
        lastFailure = ""
        closeLibrarySync()
        closeLiveCanvas()
        canvasNotice = ""
        outbox = null
        desired = if (keepCanvas) TransportMode.Canvas else null
        modeStatus.text = ""
        if (!keepCanvas) showForm()
        pending = null
        registeringAt = null
        refreshStatus()
    }
    private fun beginConnectionAttempt(keepCanvas: Boolean = false, endpoint: ConnectionSettings = applied, invitation: PairingInvitation? = null) {
        disconnect(keepCanvas)
        val port = if (invitation == null) endpoint.port else endpoint.pairingPort
        if ((endpoint.path != ConnectionPath.Direct && endpoint.host.isBlank()) || port !in 1..65535) {
            failure("연결 방식 변경에서 PC 주소와 포트를 확인해 주세요.")
            return
        }
        registeringAt = if (invitation != null) endpoint else null
        if (invitation == null) {
            tabletConnection.connect(endpoint, { connectionLabel = ""; refreshStatus() },
                { event -> showConnectionEvent(endpoint, event) }, ::dispatchSessionFrame)
        } else {
            tabletConnection.registerDevice(endpoint, invitation,
                { fingerprint -> modeStatus.text = "PC에서 이 기기 지문을 확인해 주세요.\n$fingerprint" },
                { accepted -> finishRegistration(endpoint, invitation, accepted) })
        }
        refreshStatus()
    }

    private fun finishRegistration(endpoint: ConnectionSettings, invitation: PairingInvitation, accepted: Boolean) {
        if (accepted) {
            registered = true
            registeredPc = invitation.pc
            pairingNeeded = false
            prefs.edit().putString("pc-name",invitation.pc).apply()
            applied = if (endpoint.path == ConnectionPath.Direct) endpoint.copy(host = "") else endpoint
            ConnectionLibrary(prefs).remember(applied)
            applied.save(prefs)
            beginConnectionAttempt(keepCanvas = canvasView != null)
        } else failure("등록 거부. PC에서 새 초대를 열어 주세요.")
    }

    private fun showConnectionEvent(endpoint: ConnectionSettings, event: ConnectionEvent) {
        if (event is ConnectionEvent.RoundTrip) {
            onRoundTrip?.invoke(event.micros)
            return
        }
        if (event is ConnectionEvent.Online) {
            ConnectionLibrary(prefs).remember(endpoint)
            event.pc?.let { registeredPc = it; prefs.edit().putString("pc-name",it).apply() }
            pairingNeeded = false
            canvasNotice = ""
            lastFailure = ""
            outbox = event.outbox
            desired?.let { event.outbox.selectMode(it) }
            connectionLabel = ""
            refreshStatus()
            return
        }
        val wasOnline = outbox != null
        closeLibrarySync()
        outbox = null
        restartCanvasMode = false
        closeLiveCanvas()
        if (desired != TransportMode.Canvas) showForm()
        val message = when (event) {
            is ConnectionEvent.Retry -> {
                val hint = when (endpoint.path) {
                    ConnectionPath.Reverse -> " · 케이블과 PC의 USB 포트 도구를 확인해 주세요."
                    ConnectionPath.Tether -> " · USB 테더링과 PC의 USB 주소를 확인해 주세요."
                    ConnectionPath.Direct -> " · 무선 그룹이 끊겼으면 연결 방식 변경에서 PC 연결 QR을 다시 스캔하거나 코드를 입력하세요."
                    ConnectionPath.Wifi -> " · 두 기기가 같은 Wi-Fi인지, PC의 연결 대기와 방화벽 허용 여부를 확인하세요."
                }
                "${event.reason} · ${event.delayMillis} ms 후 재시도$hint"
            }
            ConnectionEvent.PermissionRequired -> "LAN 권한 설정 후 다시 연결해 주세요."
            ConnectionEvent.PairingRequired -> { pairingNeeded = true; "PC에서 새 초대를 열고 태블릿으로 스캔하세요." }
            ConnectionEvent.VersionMismatch -> "두 앱의 버전을 맞춰 주세요. 태블릿 앱과 PC 앱을 같은 버전으로 설치한 뒤 다시 연결해 주세요."
            else -> return
        }
        failure(message, wasOnline)
    }

    private fun dispatchSessionFrame(frame: Frame) {
        if (outbox?.id != frame.sessionId) return
        when (frame.kind) {
            FrameKind.PAGE_REPLY -> {
                val reply = JSONObject(frame.payload.decodeToString())
                if (reply.has("liveCanvas")) {
                    liveCanvas?.takeIf { it.epoch == reply.optString("epoch") }
                        ?.setVisible(reply.getBoolean("liveCanvas"))
                } else if (reply.optBoolean("ready")) {
                    librarySync?.close()
                    librarySync = LibrarySyncPublisher(book,outbox!!,reply.getJSONObject("strokeSync"),
                        reconnect = { tabletConnection.retrySession(frame.sessionId) }) { syncStatus = it; refreshStatus() }
                    librarySync?.scheduleLibrarySync()
                } else if (reply.has("select")) {
                    val target = book.documents().firstOrNull { it.id == reply.optString("select") }
                    if (target != null && target !== book.selected) selectPage(target)
                    else librarySync?.selectionChanged()
                } else librarySync?.reply(reply)
            }
            FrameKind.MODE_ACK -> openAcknowledgedMode(frame)
            FrameKind.CANVAS_ACK, FrameKind.REQUEST_SNAPSHOT -> {
                val body = try { JSONObject(frame.payload.decodeToString()) }
                catch (_: org.json.JSONException) {
                    disconnect(keepCanvas = canvasView != null)
                    notice("PC의 캔버스 응답을 읽을 수 없어 연결을 중지했습니다.")
                    return
                }
                if (liveCanvas?.epoch == body.optString("epoch")) {
                    liveCanvas?.reply(frame.kind, body)
                    updateCanvasStatus()
                }
            }
            else -> Unit
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("notes-open",canvasEditor.notesOpen)
        outState.putBoolean("filmstrip",canvasEditor.filmstripOpen)
        if (editor.open) outState.putBundle("route-draft",editor.snapshot())
        outState.putString("export-id",pageActions.exportId)
        outState.putLong("export-revision",pageActions.exportRevision)
        outState.putBoolean("canvas-open", canvasView != null)
    }
    override fun onPause() {
        if (desired == TransportMode.Canvas) canvasView?.cancelStroke()
        else if (desired != null) disconnect()
        super.onPause()
    }
    override fun onDestroy() { direct.release(); disconnect(); tabletConnection.close(); pageActions.close(); super.onDestroy() }
}
