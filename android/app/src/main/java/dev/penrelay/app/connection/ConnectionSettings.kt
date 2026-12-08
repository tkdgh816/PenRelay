package dev.penrelay.app.connection


import android.content.SharedPreferences
import android.widget.*
import dev.penrelay.session.ConnectionPath

internal data class ConnectionSettings(val path: ConnectionPath, val host: String, val port: Int, val pairingPort: Int) {
    fun save(prefs: SharedPreferences) {
        prefs.edit().putString("applied-route",path.name).putString("applied-host",host)
            .putInt("applied-port",port).putInt("applied-pair-port",pairingPort)
            .putString(addressKey(path),host).apply()
    }
    companion object {
        fun addressKey(path: ConnectionPath) = when (path) {
            ConnectionPath.Direct -> "direct-address"
            ConnectionPath.Wifi -> "address"
            ConnectionPath.Tether -> "tether-address"
            ConnectionPath.Reverse -> "reverse-address"
        }
        fun load(prefs: SharedPreferences): ConnectionSettings {
            val name = prefs.getString("applied-route",null)
            val path = ConnectionPath.entries.firstOrNull { it.name == name } ?: ConnectionPath.Wifi
            val host = prefs.getString("applied-host",prefs.getString(addressKey(path),"")).orEmpty()
            return ConnectionSettings(path,path.host(host),prefs.getInt("applied-port",47120),prefs.getInt("applied-pair-port",47121))
        }
    }
}
