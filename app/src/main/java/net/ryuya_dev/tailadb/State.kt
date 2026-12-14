package net.ryuya_dev.tailadb

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import kotlin.jvm.JvmStatic

object State {
    const val ACTION: String = "net.ryuya_dev.tailadb.STATE"

    @JvmStatic
    fun prefs(c: Context): SharedPreferences? {
        return c.getSharedPreferences("state", Context.MODE_PRIVATE)
    }

    @JvmStatic
    fun set(c: Context, value: String?, detail: String?) {
        val preferences = prefs(c)!!
        val nextDetail = detail.orEmpty().take(1000)
        if (
            preferences.getString("state", null) == value &&
                preferences.getString("detail", "") == nextDetail
        )
            return
        preferences
            .edit()
            .putString("state", value)
            .putString(
                "detail",
                nextDetail,
            )
            .apply()
        c.sendBroadcast(Intent(State.ACTION).setPackage(c.getPackageName()))
    }

    @JvmStatic
    fun setPeer(c: Context, address: String?) {
        val preferences = prefs(c)!!
        val nextPeer = address.orEmpty()
        if (preferences.getString("peer", "") == nextPeer && !preferences.contains("peer_allowed"))
            return
        preferences.edit().putString("peer", nextPeer).remove("peer_allowed").apply()
        c.sendBroadcast(Intent(State.ACTION).setPackage(c.getPackageName()))
    }

    @JvmStatic
    fun setNetworkCheck(context: Context, detail: String) {
        val values = detail.split("\t".toRegex()).toTypedArray()
        if (
            values.size < 2 ||
                !values[1].matches("[0-9]{1,5}".toRegex()) ||
                !java.util.Set.of<String?>(
                        "READY",
                        "OTHER_USER",
                        "MULTIPLE",
                        "INSPECTION_ERROR",
                        "UNAVAILABLE",
                    )
                    .contains(values[0])
        )
            return
        State.prefs(context)!!.edit()
            .putString("network_state", values[0])
            .putInt("network_user", values[1].toInt())
            .putLong("network_time", SystemClock.elapsedRealtime())
            .apply()
        context.sendBroadcast(Intent(State.ACTION).setPackage(context.getPackageName()))
    }

    fun setDiagnosticState(context: Context, state: String) {
        prefs(context)!!.edit().putString("diagnostic_state", state)
            .remove("diagnostic_hash_adbd").remove("diagnostic_hash_auth")
            .remove("diagnostic_profile").remove("diagnostic_adbd_version").apply()
        context.sendBroadcast(Intent(ACTION).setPackage(context.packageName))
    }

    private val compatibilityWarnings = setOf("ABI_MISMATCH", "PROBE_OK", "PROBE_TIMEOUT", "PROBE_FAILED")
    private val daemonCheckResults =
        compatibilityWarnings + setOf("VERIFIED", "TRY_START", "ABI_AUDITED", "READ_FAILED")

    internal fun isBackendActive(state: String?): Boolean =
        state == "LISTENING" || state == "RETRYING" || state?.startsWith("WAITING_") == true

    internal fun canForceCompatStart(
        state: String?,
        detail: String?,
        diagnosticState: String?,
        serviceRunning: Boolean = false,
    ): Boolean {
        if (serviceRunning || isBackendActive(state) || state == "STARTING" ||
            state == "AUTO_STARTING" || state == "STOPPING") return false
        // 前回の診断と起動結果が食い違う場合も、読み取り失敗を優先する。
        if (detail == "READ_FAILED" || diagnosticState == "READ_FAILED") return false
        return state == "ERROR_COMPAT" || diagnosticState in compatibilityWarnings
    }

    internal data class DaemonCheck(
        val result: String,
        val adbdHash: String?,
        val authHash: String?,
        val profile: String,
        val version: String?,
    )

    internal fun parseDaemonCheck(detail: String): DaemonCheck? {
        val values = detail.split('\t', limit = 5)
        if (values.size != 5 || values[0] !in daemonCheckResults) return null
        val hash = Regex("[0-9a-f]{64}")
        val version = Regex("[0-9]{1,10}\\.[0-9]{1,10}\\.[0-9]{1,10}")
        return DaemonCheck(
            values[0],
            values[1].takeIf(hash::matches),
            values[2].takeIf(hash::matches),
            values[3].take(120),
            values[4].takeIf(version::matches),
        )
    }

    fun setDaemonCheck(context: Context, detail: String) {
        val check = parseDaemonCheck(detail) ?: return
        prefs(context)!!.edit().putString("diagnostic_state", check.result)
            .putString("diagnostic_hash_adbd", check.adbdHash)
            .putString("diagnostic_hash_auth", check.authHash)
            .putString("diagnostic_profile", check.profile)
            .putString("diagnostic_adbd_version", check.version)
            .apply()
        context.sendBroadcast(Intent(ACTION).setPackage(context.packageName))
    }

    @JvmStatic
    fun label(state: String?): Int {
        return when (state) {
            "LISTENING" -> R.string.state_listening
            "STARTING" -> R.string.state_starting
            "AUTO_STARTING" -> R.string.state_auto_starting
            "STOPPING" -> R.string.state_stopping
            "WAITING_TAILSCALE" -> R.string.state_waiting
            "WAITING_SELECTED_USER" -> R.string.state_selected_user
            "WAITING_MULTIPLE_TAILSCALE" -> R.string.state_multiple_tailscale
            "WAITING_NETWORK_INSPECTION" -> R.string.state_network_inspection
            "WAITING_NETWORK_RECOVERY" -> R.string.state_network_recovery
            "RETRYING" -> R.string.state_retrying
            "ERROR_ROOT" -> R.string.state_root
            "ERROR_COMPAT" -> R.string.state_compat
            "ERROR_ISOLATION" -> R.string.state_isolation
            "ERROR_BIND" -> R.string.state_bind
            "ERROR_CRASH_LOOP" -> R.string.state_crashes
            "ERROR_ALREADY_RUNNING" -> R.string.state_running
            "ERROR_BROKER",
            "ERROR_CONTROL" -> R.string.state_security
            "ERROR_AUTO_ROOT" -> R.string.state_auto_root
            "STOPPED" -> R.string.state_stopped
            else -> R.string.state_error
        }
    }
}
