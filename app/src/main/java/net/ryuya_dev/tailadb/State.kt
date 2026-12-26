package net.ryuya_dev.tailadb

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import kotlin.jvm.JvmStatic

private val tailnetPattern = Regex("""100\.(?:6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])\.[0-9]{1,3}\.[0-9]{1,3}""")

internal fun isTailnetAddress(value: String) =
    tailnetPattern.matches(value) && value.split('.').all { it.toInt() <= 255 }

internal data class BackendStatus(
    val code: String,
    val detail: String = "",
    val peer: String = "",
    val peerAccess: String = "",
) {
    val fields = detail.split('\t')
    val endpoint = if (code == "LISTENING") fields.first().takeIf {
        val port = it.substringAfter(':', "")
        isTailnetAddress(it.substringBefore(':')) && port.length in 4..5 &&
            port.all { digit -> digit in '0'..'9' } && port.toInt() in 1024..65535
    } else null

    // 複数の接続元を一括で許可したり、不正な一覧の一部だけを許可したりしない。
    val peers = if (code == "LISTENING" && peer.isNotEmpty()) {
        peer.split(',').takeIf { it.size <= 8 && it.all(::isTailnetAddress) }.orEmpty()
    } else emptyList()
    val singlePeer = peers.singleOrNull()

    fun matchesUser(user: Int) = code == "LISTENING" && fields.getOrNull(2) == user.toString()

    fun copyableEndpoint(user: Int, companion: Boolean): String? {
        if (!matchesUser(user)) return null
        if (companion && fields.getOrNull(4)?.toIntOrNull() !in 1024..65535) return null
        return endpoint
    }

    fun networkResult(user: Int, cached: String?): String? = when (code) {
        "LISTENING" -> if (matchesUser(user)) cached ?: "READY" else "MISMATCH"
        "WAITING_SELECTED_USER" -> "OTHER_USER"
        "WAITING_MULTIPLE_TAILSCALE" -> "MULTIPLE"
        "WAITING_TAILSCALE" -> "UNAVAILABLE"
        "WAITING_NETWORK_RECOVERY" -> "RECOVERY"
        "WAITING_NETWORK_INSPECTION" -> "INSPECTION_ERROR"
        else -> cached
    }
}

internal data class NetworkCheck(val result: String, val user: Int, val boot: Int, val time: Long) {
    fun validResult(selected: Int, currentBoot: Int, now: Long): String? =
        result.takeIf { boot >= 0 && boot == currentBoot && user == selected && now - time in 0L until 45_000L }
}

internal enum class WirelessAdbState {
    ENABLED, DISABLED, UNKNOWN, ERROR;

    companion object {
        fun parse(value: String): WirelessAdbState? = entries.firstOrNull { it.name == value }
    }
}

object State {
    const val ACTION = "net.ryuya_dev.tailadb.STATE"
    private var currentStatus: BackendStatus? = null
    private var currentBoot: Int? = null
    @Volatile
    internal var rootAvailable = false
        private set
    // Android 側でも変わる設定なので、前回のプロセスの値は復元しない。
    internal var wirelessAdb = WirelessAdbState.UNKNOWN
        private set

    internal fun setWirelessAdb(context: Context, state: WirelessAdbState) {
        if (wirelessAdb == state) return
        wirelessAdb = state
        notifyChange(context)
    }

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("state", Context.MODE_PRIVATE)

    internal fun notifyChange(context: Context) {
        context.sendBroadcast(Intent(ACTION).setPackage(context.packageName))
    }

    internal fun isTransient(code: String) =
        code == "STARTING" || code == "STOPPING" || code == "AUTO_STARTING" || code == "CHECKING"

    internal fun diagnosticState(saved: String?, checking: Boolean): String =
        if (checking) "CHECKING" else saved.orEmpty().takeUnless(::isTransient).orEmpty()

    // メインスレッドで確定した状態を共有し、同じ詳細を描画のたびに解析し直さない。
    internal fun backend(context: Context): BackendStatus {
        currentStatus?.let { return it }
        val saved = prefs(context)
        val stored = saved.getString("state", "STOPPED").orEmpty()
        val code = stored.takeUnless(::isTransient) ?: "STOPPED"
        // 旧版で処理中に終了した場合に残っている値も初回に取り除く。
        val staleDiagnostic = saved.getString("diagnostic_state", null) == "CHECKING"
        if (code != stored || staleDiagnostic) {
            val cleanup = saved.edit()
            if (code != stored) cleanup.remove("state").remove("detail").remove("peer").remove("peer_access")
            if (staleDiagnostic) cleanup.remove("diagnostic_state")
            cleanup.apply()
        }
        val initial = BackendStatus(
            code,
            if (code == "STOPPED") "" else saved.getString("detail", "").orEmpty(),
            if (code == "LISTENING") saved.getString("peer", "").orEmpty() else "",
            if (code == "LISTENING") saved.getString("peer_access", "").orEmpty() else "",
        )
        currentStatus = initial
        return initial
    }

    internal fun setBackend(context: Context, status: BackendStatus) {
        if (status.code == "ERROR_ROOT" || status.code == "ERROR_AUTO_ROOT") rootAvailable = false
        val previous = backend(context)
        if (previous == status) return
        currentStatus = status
        if (isTransient(status.code)) {
            // 処理途中で終了しても前の接続先や一時状態を復元しない。
            if (!isTransient(previous.code) && previous.code != "STOPPED") {
                prefs(context).edit().remove("state").remove("detail").remove("peer")
                    .remove("peer_access").remove("peer_allowed").apply()
            }
        } else {
            prefs(context).edit()
                .putString("state", status.code)
                .putString("detail", status.detail.take(1000))
                .putString("peer", if (status.code == "LISTENING") status.peer else "")
                .putString("peer_access", if (status.code == "LISTENING") status.peerAccess else "")
                .remove("peer_allowed").apply()
        }
        notifyChange(context)
    }

    internal fun confirmRoot(context: Context) {
        if (!rootAvailable) {
            rootAvailable = true
            notifyChange(context)
        }
    }

    private fun session(context: Context) = currentBoot ?: bootCount(context).also { currentBoot = it }

    internal fun networkResult(context: Context, selected: Int): String? {
        val saved = prefs(context)
        val check = NetworkCheck(
            saved.getString("network_state", null) ?: return null,
            saved.getInt("network_user", -1),
            saved.getInt("network_boot", -1),
            saved.getLong("network_time", 0L),
        )
        return check.validResult(selected, session(context), SystemClock.elapsedRealtime())
    }

    private val networkResults = setOf("READY", "OTHER_USER", "MULTIPLE", "INSPECTION_ERROR", "UNAVAILABLE")

    internal fun setNetworkCheck(context: Context, detail: String) {
        val values = detail.split('\t', limit = 3)
        val user = values.getOrNull(1)?.toIntOrNull() ?: return
        if (user !in 0..21474 || values.first() !in networkResults) return
        prefs(context).edit()
            .putString("network_state", values.first())
            .putInt("network_user", user)
            .putInt("network_boot", session(context))
            .putLong("network_time", SystemClock.elapsedRealtime()).apply()
        notifyChange(context)
    }

    internal fun setDiagnosticFailure(context: Context, error: String) {
        require(!isTransient(error))
        prefs(context).edit().putString("diagnostic_state", error)
            .remove("diagnostic_hash_adbd").remove("diagnostic_hash_auth")
            .remove("diagnostic_profile").remove("diagnostic_adbd_version").apply()
        notifyChange(context)
    }

    private val compatibilityWarnings = setOf("ABI_MISMATCH", "PROBE_OK", "PROBE_TIMEOUT", "PROBE_FAILED")
    private val daemonCheckResults =
        compatibilityWarnings + setOf("VERIFIED", "TRY_START", "ABI_AUDITED", "READ_FAILED")

    internal fun isBusy(code: String) = isTransient(code) || code == "RETRYING"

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

    internal fun setDaemonCheck(context: Context, check: DaemonCheck) {
        prefs(context).edit().putString("diagnostic_state", check.result)
            .putString("diagnostic_hash_adbd", check.adbdHash)
            .putString("diagnostic_hash_auth", check.authHash)
            .putString("diagnostic_profile", check.profile)
            .putString("diagnostic_adbd_version", check.version)
            .apply()
        notifyChange(context)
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
            "ERROR_STORAGE" -> R.string.state_storage
            "ERROR_PIPE", "ERROR_FORK", "ERROR_PROCESS" -> R.string.state_process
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
