package dev.penrelay.app.connection

import dev.penrelay.session.ConnectionPath
import org.json.JSONObject
import java.util.Base64

internal data class PairingInvitation(
    val endpoint: ConnectionSettings, val fingerprint: String, val token: String, val pc: String
) {
    companion object {
        fun fromQr(contents: String): PairingInvitation {
            require(contents.length <= 1024)
            val invite = JSONObject(contents)
            require(invite.getString("type") == "penrelay-invite-1")
            val route = ConnectionPath.valueOf(invite.getString("route"))
            val host = invite.getString("host")
            require(android.net.InetAddresses.isNumericAddress(host) && route.host(host) == host)
            fun port(key: String, default: Int): Int {
                if (!invite.has(key)) return default
                return requireNotNull(invite.get(key).toString().toIntOrNull()?.takeIf { it in 1..65535 })
            }
            val invited = ConnectionSettings(route,host,port("port",47120),port("pairingPort",47121))
            require(invited.port != invited.pairingPort)
            val fingerprint = invite.getString("pin")
            require(validFingerprint(fingerprint))
            val token = invite.getString("token")
            require(validToken(token))
            val name = invite.getString("pc").take(64)
            return PairingInvitation(invited, fingerprint, token, name)
        }

        private val fingerprintFormat = Regex("[A-F0-9]{64}")
        fun validFingerprint(value: String) = fingerprintFormat.matches(value)
        fun validToken(value: String) = runCatching { Base64.getDecoder().decode(value).size == 32 }.getOrDefault(false)
    }
}
