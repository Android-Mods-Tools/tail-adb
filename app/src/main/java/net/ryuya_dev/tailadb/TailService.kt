package net.ryuya_dev.tailadb

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal fun serialExecutor(name: String) =
    ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
        Thread(task, name).apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }

internal data class NativeResult(
    val backend: BackendStatus? = null,
    val network: String? = null,
    val diagnostic: State.DaemonCheck? = null,
    val wirelessAdb: WirelessAdbState? = null,
) {
    val failed get() = backend?.code?.startsWith("ERROR_") == true || wirelessAdb == WirelessAdbState.ERROR

    fun completed(exitCode: Int): NativeResult {
        // su が拒否したときも、監視プロセス自身が報告したエラーは保持する。
        if (backend?.code?.startsWith("ERROR_") == true) return copy(wirelessAdb = null)
        if (wirelessAdb != null) return if (exitCode == 0) this else copy(wirelessAdb = WirelessAdbState.ERROR)
        if (exitCode != 0 || (backend == null && network == null && diagnostic == null))
            return error("ERROR_ROOT")
        return this
    }

    companion object {
        private val stateName = Regex("[A-Z_]{2,40}")

        // 出力を読み切るまでは設定も画面も変更しない。
        fun parse(lines: Sequence<String>): NativeResult {
            var status: BackendStatus? = null
            var network: String? = null
            var diagnostic: State.DaemonCheck? = null
            var wirelessAdb: WirelessAdbState? = null
            for (line in lines) {
                if (!line.startsWith("TAILADB\t")) continue
                val fields = line.split('\t', limit = 3)
                val code = fields[1]
                if (!stateName.matches(code)) continue
                val detail = fields.getOrNull(2).orEmpty().take(1000)
                when (code) {
                    "NETWORK_CHECK" -> network = detail
                    "DAEMON_CHECK" -> diagnostic = State.parseDaemonCheck(detail)
                    "WIRELESS_ADB" -> wirelessAdb = WirelessAdbState.parse(detail)
                    "PEER", "PEER_CLOSED" -> if (status?.code == "LISTENING") {
                        val record = if (code == "PEER") detail else ""
                        status = status.copy(
                            peer = record.substringBefore('\t'),
                            peerAccess = record.substringAfter('\t', ""),
                        )
                    }
                    else -> if (code == "ERROR_ROOT" || status?.code?.startsWith("ERROR_") != true) {
                        status = BackendStatus(code, detail)
                    }
                }
            }
            return NativeResult(status, network, diagnostic, wirelessAdb)
        }

        fun error(code: String, detail: String = "") = NativeResult(BackendStatus(code, detail))
    }
}

internal data class StatusPoll(val revision: Long, val result: NativeResult)

class TailService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val command = Command.fromAction(intent?.action)
        val context = applicationContext
        if (command == Command.STOP) BootReceiver.recordManualStop(context)
        if (!running && command == Command.APPLY_ACCESS && !canApplyAccess(context)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // 自動起動中に届いた要求も、保留分の完了までサービスを維持する。
        onIdle = { stopSelf(startId) }
        if (commands.begin(command)) startCommand(context, command)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_APPLY_ACCESS = "APPLY_ACCESS"
        const val ACTION_RESTART = "RESTART"
        const val ACTION_FORCE_START = "FORCE_START"
        const val ACTION_ENABLE_WIRELESS_ADB = "ENABLE_WIRELESS_ADB"
        const val ACTION_DISABLE_WIRELESS_ADB = "DISABLE_WIRELESS_ADB"
        const val ACTION_CHECK_WIRELESS_ADB = "CHECK_WIRELESS_ADB"
        const val AUTO_DISABLE_WIRELESS_ADB = "auto_disable_wireless_adb"
        const val ROOT_DIRECTORY = "/data/local/tmp/net.ryuya_dev.tailadb"
        const val REQUIRE_PAIRED_KEY = "require_paired_key"
        private val commands = CommandQueue()
        private val work = serialExecutor("TailAdbCommands")
        // 待機中も標準出力を排出するため、コマンド実行とは別の直列スレッドを共有する。
        private val output = serialExecutor("TailAdbOutput")
        private val main by lazy { Handler(Looper.getMainLooper()) }
        private var onIdle: (() -> Unit)? = null
        private var compatOverrideActive = false
        val running get() = commands.current != null
        val checking get() = commands.current == Command.DIAGNOSE
        val applyingAccess get() = commands.current == Command.APPLY_ACCESS
        internal var updatingPeer: BackendStatus? = null
            private set

        internal fun autoStart(context: Context, finished: () -> Unit) {
            if (commands.begin(Command.AUTO_START)) startCommand(context, Command.AUTO_START, finished)
            else finished()
        }

        private fun canApplyAccess(context: Context): Boolean {
            val code = State.backend(context).code
            return code == "STARTING" || code == "AUTO_STARTING" || State.isBackendActive(code)
        }

        private fun startCommand(context: Context, command: Command, finished: (() -> Unit)? = null) {
            val restart = command == Command.RESTART || command == Command.APPLY_ACCESS
            val previous = State.backend(context)
            if (command == Command.APPLY_ACCESS) updatingPeer = previous
            when {
                command == Command.FORCE_START -> compatOverrideActive = true
                restart -> compatOverrideActive = compatOverrideActive && canApplyAccess(context)
                command == Command.START || command == Command.AUTO_START || command == Command.STOP ->
                    compatOverrideActive = false
            }
            val forceCompat = compatOverrideActive
            val transition = when (command) {
                Command.AUTO_START -> "AUTO_STARTING"
                Command.STOP, Command.RESTART, Command.APPLY_ACCESS -> "STOPPING"
                Command.START, Command.FORCE_START -> "STARTING"
                else -> null
            }
            if (transition == null || previous.code == transition) State.notifyChange(context)
            else State.setBackend(context, BackendStatus(transition))
            work.execute {
                val result = try {
                    executeCommand(context, command, forceCompat)
                } catch (error: Exception) {
                    NativeResult.error("ERROR_PROCESS", error.javaClass.simpleName)
                }
                main.post {
                    try {
                        applyResult(context, result, command)
                    } finally {
                        updatingPeer = null
                        val next = commands.finish(canApplyAccess(context))
                        finished?.invoke()
                        if (next != null) startCommand(context, next)
                        else {
                            State.notifyChange(context)
                            val release = onIdle
                            onIdle = null
                            release?.invoke()
                        }
                    }
                }
            }
        }

        private fun executeCommand(context: Context, command: Command, forceCompat: Boolean): NativeResult {
            if (command.wirelessOperation != null) return runWirelessAdb(context, command)
            val diagnose = command == Command.DIAGNOSE
            if (diagnose || command == Command.VERIFY_NETWORK) {
                val helper = context.applicationInfo.nativeLibraryDir + "/libtailadb_exec.so"
                val selectedUser = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                    .getInt("tailscale_user", android.os.Process.myUid() / 100000)
                val operation = if (diagnose) "--diagnose" else "--network-check"
                val query = "exec ${quote(helper)} $operation $selectedUser"
                val result = runRoot(ProcessBuilder("su", "-c", query), if (diagnose) 12 else 8)
                if (diagnose || result.failed) return result
                return fetchStatus(context).copy(network = result.network)
            }
            if (command == Command.STOP) return runBackendCommand(context, true)
            if (command == Command.RESTART || command == Command.APPLY_ACCESS) {
                val stopped = runBackendCommand(context, true)
                if (stopped.failed) return stopped
                main.post { State.setBackend(context, BackendStatus("STARTING")) }
            }
            val auto = command == Command.AUTO_START
            val started = runBackendCommand(context, false, if (auto) 8 else 30, forceCompat)
            // ロック取得前の失敗は状態ファイルに残らないので、直後の照会で消さない。
            if (started.failed) return started
            if (command == Command.APPLY_ACCESS) {
                val deadline = SystemClock.elapsedRealtime() + 5_000
                do {
                    val status = fetchStatus(context, 2)
                    if (status.backend?.code != "STARTING") return status
                    Thread.sleep(200)
                } while (SystemClock.elapsedRealtime() < deadline)
                return started
            }
            Thread.sleep(300)
            return fetchStatus(context, if (auto) 2 else 10)
        }

        private fun applyResult(context: Context, result: NativeResult, command: Command? = null) {
            val status = result.backend
            val denied = status?.code == "ERROR_ROOT"
            if (!denied && status?.code != "ERROR_PROCESS") State.confirmRoot(context)
            // ワイヤレスデバッグの操作失敗で、独立した待受や接続元の情報を消さない。
            if (command?.wirelessOperation != null) {
                State.setWirelessAdb(context, result.wirelessAdb ?: WirelessAdbState.ERROR)
                return
            }
            result.wirelessAdb?.let { State.setWirelessAdb(context, it) }
            result.network?.let { State.setNetworkCheck(context, it) }
            if (command == Command.DIAGNOSE) {
                if (result.diagnostic != null && !result.failed) State.setDaemonCheck(context, result.diagnostic)
                else State.setDiagnosticFailure(context, if (denied) "ERROR_ROOT" else "FAILED")
                if (!denied) return
            }
            if (status != null) {
                if (command == null && status.code == "STOPPED" &&
                    State.backend(context).code in startupErrors) return
                val next = if (denied && command == Command.AUTO_START) BackendStatus("ERROR_AUTO_ROOT") else status
                State.setBackend(context, next)
            }
        }

        private val startupErrors = setOf("ERROR_PIPE", "ERROR_FORK", "ERROR_PROCESS", "ERROR_STORAGE", "ERROR_ARGUMENT")

        private fun quote(text: String): String {
            return "'" + text.replace("'", "'\\''") + "'"
        }

        private fun runBackendCommand(
            context: Context,
            stop: Boolean,
            timeoutSeconds: Long = 30,
            forceCompat: Boolean = false,
        ): NativeResult {
            val folder = context.getApplicationInfo().nativeLibraryDir
            val helper = File(folder, "libtailadb_exec.so")
            if (!helper.canExecute()) throw IOException("Missing native backend")
            val command: String
            if (stop) {
                command =
                    "exec " +
                        TailService.quote(helper.getAbsolutePath()) +
                        " --stop " +
                        TailService.quote(TailService.ROOT_DIRECTORY)
            } else {
                val shim = File(folder, "libtailadb_policy.so")
                val su = File(folder, "libtailadb_su.so")
                if (!shim.isFile() || !su.canExecute()) throw IOException("Missing native policy")
                val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                val port = settings.getInt("port", 5555)
                val currentUser: Int = android.os.Process.myUid() / 100000
                val selectedUser = settings.getInt("tailscale_user", currentUser)
                // 権限変更と重なっても shell と root は同じ時点の設定を使う。
                val access = settings.all
                val shellAllowed = access["shell_hosts"] as? String ?: ""
                val rootAllowed = access["allowed_hosts"] as? String ?: ""
                val authMode =
                    if (settings.getBoolean(REQUIRE_PAIRED_KEY, false)) "paired-key" else "host"
                val wirelessMode = if (settings.getBoolean(AUTO_DISABLE_WIRELESS_ADB, true))
                    "auto-disable-wifi-adb" else "keep-wifi-adb"
                command =
                    ("exec " +
                        TailService.quote(helper.getAbsolutePath()) +
                        (if (forceCompat) " --start-force-compat " else " --start ") +
                        TailService.quote(shim.getAbsolutePath()) +
                        " " +
                        TailService.quote(su.getAbsolutePath()) +
                        " " +
                        TailService.quote(TailService.ROOT_DIRECTORY) +
                        " " +
                        port +
                        " " +
                        selectedUser +
                        " " +
                        TailService.quote(shellAllowed) +
                        " " +
                        TailService.quote(rootAllowed) +
                        " " + authMode + " " + wirelessMode)
            }
            val builder = if (stop) ProcessBuilder("su", "-c", command)
                else ProcessBuilder("su", "--ksu-no-new-privs", "-c", command)
            return runRoot(builder, timeoutSeconds)
        }

        private fun fetchStatus(context: Context, timeoutSeconds: Long = 10): NativeResult {
            val helper = context.applicationInfo.nativeLibraryDir + "/libtailadb_exec.so"
            val command = "exec ${quote(helper)} --status ${quote(ROOT_DIRECTORY)}"
            return runRoot(ProcessBuilder("su", "-c", command), timeoutSeconds)
        }

        private fun runWirelessAdb(context: Context, command: Command): NativeResult {
            val helper = context.applicationInfo.nativeLibraryDir + "/libtailadb_exec.so"
            val operation = requireNotNull(command.wirelessOperation)
            val query = "exec ${quote(helper)} --wireless-adb $operation"
            return runRoot(ProcessBuilder("su", "-c", query), 8)
        }

        internal fun poll(context: Context, checkWirelessAdb: Boolean = false): StatusPoll? {
            val expected = commands.revision
            if (!State.rootAvailable || !commands.acceptsPoll(expected)) return null
            val request = work.submit<StatusPoll?> {
                if (!commands.acceptsPoll(expected)) return@submit null
                val status = fetchStatus(context)
                if (!checkWirelessAdb || status.backend?.code in setOf("ERROR_ROOT", "ERROR_PROCESS") ||
                    !commands.acceptsPoll(expected)) return@submit StatusPoll(expected, status)
                val wireless = runWirelessAdb(context, Command.CHECK_WIRELESS_ADB)
                StatusPoll(expected, status.copy(wirelessAdb = wireless.wirelessAdb ?: WirelessAdbState.UNKNOWN))
            }
            return try {
                request.get()
            } catch (error: ExecutionException) {
                StatusPoll(expected, NativeResult.error("ERROR_PROCESS", error.cause?.javaClass?.simpleName.orEmpty()))
            } catch (_: InterruptedException) {
                request.cancel(true)
                Thread.currentThread().interrupt()
                null
            }
        }

        internal fun commitPoll(context: Context, poll: StatusPoll): Boolean {
            if (!commands.acceptsPoll(poll.revision)) return false
            applyResult(context, poll.result)
            return true
        }

        internal fun checkRoot(context: Context, completed: () -> Unit) {
            val expected = commands.revision
            work.execute {
                // --status は状態ファイルを読む前に UID が 0 であることを確認する。
                val result = fetchStatus(context, 30)
                main.post {
                    commitPoll(context, StatusPoll(expected, result))
                    completed()
                }
            }
        }

        private fun runRoot(builder: ProcessBuilder, timeoutSeconds: Long): NativeResult {
            val process = try {
                builder.redirectErrorStream(true).start()
            } catch (error: IOException) {
                return NativeResult.error("ERROR_ROOT", error.javaClass.simpleName)
            } catch (error: SecurityException) {
                return NativeResult.error("ERROR_ROOT", error.javaClass.simpleName)
            }
            val parsed = output.submit<NativeResult> {
                process.inputStream.bufferedReader().useLines { NativeResult.parse(it) }
            }
            try {
                if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS))
                    return NativeResult.error("ERROR_ROOT", "timeout")
                return parsed.get(2, TimeUnit.SECONDS).completed(process.exitValue())
            } catch (error: Exception) {
                if (error is InterruptedException) Thread.currentThread().interrupt()
                return NativeResult.error("ERROR_PROCESS", error.javaClass.simpleName)
            } finally {
                process.destroyForcibly()
                parsed.cancel(true)
            }
        }
    }
}
