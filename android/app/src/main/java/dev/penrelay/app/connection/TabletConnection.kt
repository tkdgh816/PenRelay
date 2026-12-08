package dev.penrelay.app.connection

import android.app.Activity
import android.os.CancellationSignal
import dev.penrelay.session.*
import java.net.InetSocketAddress
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors

internal class TabletConnection(
    private val activity: Activity,
    private val directEndpoint: () -> DirectEndpoint,
    private val showDirectHost: (String) -> Unit,
    private val failed: (Exception) -> Unit,
    private val finished: () -> Unit
) {
    private val worker = Executors.newSingleThreadExecutor()
    private val closer = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    @Volatile private var connection: ManagedConnection? = null
    private var cancellation: CancellationSignal? = null
    val attemptActive get() = cancellation != null

    private inner class Attempt(val endpoint: ConnectionSettings, val port: Int, val generationId: Int, signal: CancellationSignal) {
        private var link: DirectEndpoint? = null
        val keys = if (endpoint.path == ConnectionPath.Direct) AndroidPairing(activity, signal, endpoint.path) { socket, peer ->
            requireNotNull(link).bind(socket, peer)
        } else AndroidPairing(activity, signal, endpoint.path)

        fun remote(): InetSocketAddress {
            if (endpoint.path != ConnectionPath.Direct) return InetSocketAddress(endpoint.host, port)
            val current = directEndpoint()
            link = current
            post { showDirectHost(current.owner.hostAddress.orEmpty()) }
            return InetSocketAddress(current.owner, port)
        }

        fun post(action: () -> Unit) = activity.runOnUiThread { if (generationId == generation) action() }
    }

    private fun begin(endpoint: ConnectionSettings, port: Int, work: Attempt.() -> Unit) {
        val current = generation
        val signal = CancellationSignal()
        cancellation = signal
        worker.execute {
            if (generation != current) return@execute
            try {
                Attempt(endpoint, port, current, signal).work()
            } catch (error: Exception) {
                activity.runOnUiThread { if (current == generation) failed(error) }
            } finally {
                activity.runOnUiThread {
                    if (current == generation) {
                        cancellation = null
                        connection = null
                        finished()
                    }
                }
            }
        }
    }

    fun registerDevice(endpoint: ConnectionSettings, invitation: PairingInvitation, showFingerprint: (String) -> Unit, result: (Boolean) -> Unit) =
        begin(endpoint, endpoint.pairingPort) {
            val fingerprint = keys.deviceFingerprint
            post { showFingerprint(fingerprint) }
            val accepted = keys.register(remote(), invitation.fingerprint, Base64.getDecoder().decode(invitation.token))
            post { result(accepted) }
        }

    fun connect(endpoint: ConnectionSettings, connecting: () -> Unit, event: (ConnectionEvent) -> Unit, received: (Frame) -> Unit) =
        begin(endpoint, endpoint.port) {
            val runner = ManagedConnection(
                { endpoint.path == ConnectionPath.Reverse || LanPermission.allowed(activity) },
                {
                    post(connecting)
                    keys.openSession(remote(), listOf("Canvas", "Digitizer"),
                        listOf("stylus", "optionalAxes", "pages-v1", "canvas-visibility-v1", "stroke-sync-v1"))
                },
                { next -> post { event(next) } },
                { frame -> post { received(frame) } }
            )
            connection = runner
            if (generationId == generation) runner.run() else runner.close()
        }

    fun retrySession(id: UUID) = closer.execute { connection?.retrySession(id) }

    fun disconnect() {
        generation++
        val oldConnection = connection
        val oldSignal = cancellation
        connection = null
        cancellation = null
        if (oldConnection != null || oldSignal != null) closer.execute {
            try { oldConnection?.close() } finally { oldSignal?.cancel() }
        }
    }

    fun close() {
        worker.shutdownNow()
        closer.shutdown()
    }
}
