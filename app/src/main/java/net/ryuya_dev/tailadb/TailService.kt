package net.ryuya_dev.tailadb

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField
import kotlin.jvm.JvmOverloads
import kotlin.jvm.JvmStatic

class TailService : Service() {
    private val work: ExecutorService? = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var latestStartId = 0
    private var pendingApplyAccess = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val action = intent?.action
        if (TailService.running) {
            if (action == ACTION_APPLY_ACCESS) pendingApplyAccess = true
            return Service.START_NOT_STICKY
        }
        if (action == ACTION_APPLY_ACCESS && !canApplyAccess()) {
            stopSelf(startId)
            return Service.START_NOT_STICKY
        }
        TailService.running = true
        startCommand(action)
        return Service.START_NOT_STICKY
    }

    private fun canApplyAccess(): Boolean {
        val state = State.prefs(this)!!.getString("state", null)
        return state == "STARTING" || state == "AUTO_STARTING" || State.isBackendActive(state)
    }

    private fun startCommand(action: String?) {
        val stop: Boolean = "STOP" == action
        val forceStart = ACTION_FORCE_START == action
        val applyAccess = ACTION_APPLY_ACCESS == action
        val restart: Boolean = "RESTART" == action || applyAccess
        val verify: Boolean = "VERIFY_NETWORK" == action
        val diagnose = "DIAGNOSE" == action
        when {
            stop -> compatOverrideActive = false
            forceStart -> compatOverrideActive = true
            !restart && !verify && !diagnose -> compatOverrideActive = false
            restart && compatOverrideActive -> {
                // 起動失敗や終了後の再起動要求に、以前の確認を引き継がない。
                val state = State.prefs(this)!!.getString("state", null)
                compatOverrideActive = state == "STARTING" || State.isBackendActive(state)
            }
        }
        if (applyAccess) {
            val state = State.prefs(this)!!
            accessUpdate = AccessUpdate(state.getString("detail", "").orEmpty(), state.getString("peer", "").orEmpty())
        }
        if (diagnose) State.setDiagnosticState(this, "CHECKING")
        if (verify) sendBroadcast(Intent(State.ACTION).setPackage(packageName))
        if (!verify && !diagnose) State.set(this, if (stop || restart) "STOPPING" else "STARTING", "")
        work!!.execute(
            Runnable {
                try {
                    if (verify || diagnose) {
                        val helper: String =
                            getApplicationInfo().nativeLibraryDir + "/libtailadb_exec.so"
                        val selectedUser =
                            getSharedPreferences("settings", Context.MODE_PRIVATE)
                                .getInt("tailscale_user", android.os.Process.myUid() / 100000)
                        val operation = if (diagnose) "--diagnose" else "--network-check"
                        val command = "exec ${TailService.quote(helper)} $operation $selectedUser"
                        val process =
                            ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
                        TailService.await(this, process, if (diagnose) 12 else 8, diagnose)
                    } else if (restart) {
                        if (runBackendCommand(this, true)) {
                            State.set(this, "STARTING", "")
                            val started = runBackendCommand(this, false, forceCompat = compatOverrideActive)
                            if (started && applyAccess) waitForAccessUpdate()
                        }
                    } else {
                        runBackendCommand(this, stop, forceCompat = forceStart)
                    }
                    if (!diagnose && !applyAccess) {
                        Thread.sleep(300)
                        TailService.refreshState(this)
                    }
                } catch (error: Throwable) {
                    if (diagnose) State.setDiagnosticState(this, "FAILED")
                    else State.set(this, "ERROR_PROCESS", error.javaClass.getSimpleName())
                } finally {
                    main.post { finishCommand(stop) }
                }
            },
        )
    }

    private fun finishCommand(stop: Boolean) {
        // 受付と完了をメインスレッドに揃え、保留中の変更は最新の設定でまとめて反映する。
        accessUpdate = null
        if (pendingApplyAccess) {
            pendingApplyAccess = false
            // 停止後は次回の起動時に設定を読み込む。
            if (!stop && canApplyAccess()) {
                startCommand(ACTION_APPLY_ACCESS)
                return
            }
        }
        TailService.running = false
        sendBroadcast(Intent(State.ACTION).setPackage(packageName))
        stopSelf(latestStartId)
    }

    private fun waitForAccessUpdate() {
        val deadline = SystemClock.elapsedRealtime() + 5_000
        do {
            refreshState(this, timeoutSeconds = 2)
            val state = State.prefs(this)!!.getString("state", "").orEmpty()
            if (state == "LISTENING" || state.startsWith("WAITING_") || state.startsWith("ERROR_")) return
            Thread.sleep(200)
        } while (SystemClock.elapsedRealtime() < deadline)
    }

    override fun onDestroy() {
        work!!.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    companion object {
        const val ACTION_APPLY_ACCESS = "APPLY_ACCESS"
        const val ACTION_FORCE_START = "FORCE_START"
        const val ROOT_DIRECTORY: String = "/data/local/tmp/net.ryuya_dev.tailadb"
        const val REQUIRE_PAIRED_KEY = "require_paired_key"
        @JvmField @Volatile var running: Boolean = false
        @Volatile private var compatOverrideActive: Boolean = false
        @Volatile var accessUpdate: AccessUpdate? = null
            private set

        @JvmStatic
        private fun quote(text: String): String {
            return "'" + text.replace("'", "'\\''") + "'"
        }

        @JvmStatic
        @JvmOverloads
        @Throws(Exception::class)
        fun runBackendCommand(
            context: Context,
            stop: Boolean,
            timeoutSeconds: Long = 30,
            forceCompat: Boolean = false,
        ): Boolean {
            val folder = context.getApplicationInfo().nativeLibraryDir
            val helper = File(folder, "libtailadb_exec.so")
            if (!helper.canExecute()) throw IOException("Missing native backend")
            val command: String?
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
                        " " + authMode)
            }
            val process =
                (if (stop) ProcessBuilder("su", "-c", command)
                    else ProcessBuilder("su", "--ksu-no-new-privs", "-c", command))
                    .redirectErrorStream(true)
                    .start()
            return TailService.await(context, process, timeoutSeconds)
        }

        @JvmStatic
        fun refreshState(context: Context, timeoutSeconds: Long = 10) {
            try {
                val helper: String =
                    context.getApplicationInfo().nativeLibraryDir + "/libtailadb_exec.so"
                val command: String =
                    "exec " +
                        TailService.quote(helper) +
                        " --status " +
                        TailService.quote(TailService.ROOT_DIRECTORY)
                val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
                TailService.await(context, process, timeoutSeconds)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (error: Throwable) {
                if (!TailService.running)
                    State.set(context, "ERROR_ROOT", error.javaClass.getSimpleName())
            }
        }

        @JvmStatic
        @Throws(Exception::class)
        private fun await(
            context: Context?,
            process: java.lang.Process,
            timeoutSeconds: Long,
            diagnose: Boolean = false,
        ): Boolean {
            val reader =
                Executors.newSingleThreadExecutor(
                    ThreadFactory { task: Runnable? ->
                        val thread = Thread(task, "TailAdbOutput")
                        thread.setDaemon(true)
                        thread
                    },
                )
            val parsed = reader.submit<Boolean?>(Callable { TailService.parse(context, process, diagnose) })
            try {
                // Reading stdout first used to bypass waitFor's timeout when a root/Binder command
                // hung.
                if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS))
                    throw IOException("Root command timeout")
                val nativeError = parsed.get(2, TimeUnit.SECONDS) == true
                val success = process.exitValue() == 0
                if (!success && !nativeError)
                    throw IOException("Root command failed")
                if (success && !nativeError) MainActivity.confirmRoot()
                return success && !nativeError
            } finally {
                process.destroyForcibly()
                parsed.cancel(true)
                reader.shutdownNow()
            }
        }

        @JvmStatic
        @Throws(IOException::class)
        private fun parse(context: Context?, process: java.lang.Process, diagnose: Boolean): Boolean {
            var nativeError: Boolean = false
            BufferedReader(InputStreamReader(process.getInputStream())).use { reader ->
                var line: String?
                while ((reader.readLine().also { line = it }) != null) {
                    if (!line!!.startsWith("TAILADB\t")) continue
                    val fields = line!!.split("\t".toRegex(), limit = 3).toTypedArray()
                    if (fields.size < 2 || !fields[1].matches("[A-Z_]{2,40}".toRegex())) continue
                    if (State.isBackendActive(fields[1])) MainActivity.confirmRoot()
                    nativeError = nativeError or fields[1].startsWith("ERROR_")
                    if (fields[1] == "NETWORK_CHECK") {
                        State.setNetworkCheck(context!!, if (fields.size > 2) fields[2] else "")
                    } else if (diagnose) {
                        if (fields[1] == "DAEMON_CHECK" && fields.size > 2)
                            State.setDaemonCheck(context!!, fields[2])
                        else if (fields[1].startsWith("ERROR_"))
                            State.setDiagnosticState(context!!, fields[1])
                    } else if (fields[1] == "PEER") {
                        val peer: Array<String?>? =
                            if (fields.size > 2)
                                fields[2].split("\t".toRegex(), limit = 2).toTypedArray()
                            else arrayOfNulls<String>(0)
                        State.setPeer(context!!, if (peer!!.size > 0) peer!![0] else "")
                    } else if (fields[1] == "PEER_CLOSED") {
                        State.setPeer(context!!, "")
                    } else {
                        if (
                            fields[1] == "STOPPED" ||
                                fields[1].startsWith("ERROR_") ||
                                fields[1].startsWith("WAITING_")
                        )
                            State.setPeer(context!!, "")
                        State.set(context!!, fields[1], if (fields.size > 2) fields[2] else "")
                    }
                }
            }
            return nativeError
        }
    }

    data class AccessUpdate(val detail: String, val peer: String)
}
