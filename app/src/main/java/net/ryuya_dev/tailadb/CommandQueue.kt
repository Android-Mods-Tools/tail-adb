package net.ryuya_dev.tailadb

internal enum class Command(val wirelessOperation: String? = null) {
    START, AUTO_START, FORCE_START, STOP, RESTART, APPLY_ACCESS, VERIFY_NETWORK, DIAGNOSE,
    ENABLE_WIRELESS_ADB("on"), DISABLE_WIRELESS_ADB("off"), CHECK_WIRELESS_ADB("status");

    companion object {
        fun fromAction(action: String?): Command = when (action) {
            "STOP" -> STOP
            TailService.ACTION_RESTART -> RESTART
            TailService.ACTION_FORCE_START -> FORCE_START
            TailService.ACTION_APPLY_ACCESS -> APPLY_ACCESS
            "VERIFY_NETWORK" -> VERIFY_NETWORK
            "DIAGNOSE" -> DIAGNOSE
            TailService.ACTION_ENABLE_WIRELESS_ADB -> ENABLE_WIRELESS_ADB
            TailService.ACTION_DISABLE_WIRELESS_ADB -> DISABLE_WIRELESS_ADB
            TailService.ACTION_CHECK_WIRELESS_ADB -> CHECK_WIRELESS_ADB
            else -> START
        }
    }
}

// 受付と完了はメインスレッドに限定し、照会中は世代番号で割り込みを検出する。
internal class CommandQueue {
    @Volatile var current: Command? = null
        private set
    @Volatile var revision = 0L
        private set
    private var pending: Command? = null
    private var pendingWireless: Command? = null

    fun begin(command: Command): Boolean {
        if (current != null) {
            // 設定変更後にも現在値を取得するので、後続の照会で変更要求を消さない。
            if (command.wirelessOperation != null) {
                if (command != Command.CHECK_WIRELESS_ADB || pendingWireless == null)
                    pendingWireless = command
                return false
            }
            // 手動停止を最優先し、再起動時には最新のアクセス設定も読み込む。
            if (current != Command.STOP && pending != Command.STOP) {
                when (command) {
                    Command.STOP, Command.RESTART -> pending = command
                    Command.APPLY_ACCESS -> if (pending == null) pending = command
                    else -> Unit
                }
            }
            return false
        }
        current = command
        revision++
        return true
    }

    fun finish(canApplyAccess: Boolean): Command? {
        val backend = pending?.takeUnless { it == Command.APPLY_ACCESS && !canApplyAccess }
        pending = null
        val next = backend ?: pendingWireless.also { pendingWireless = null }
        current = next
        revision++
        return next
    }

    fun acceptsPoll(expected: Long) = current == null && revision == expected
}
