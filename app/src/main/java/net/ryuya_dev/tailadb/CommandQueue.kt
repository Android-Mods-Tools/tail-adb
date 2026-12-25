package net.ryuya_dev.tailadb

internal enum class Command {
    START, AUTO_START, FORCE_START, STOP, RESTART, APPLY_ACCESS, VERIFY_NETWORK, DIAGNOSE
}

// 受付と完了はメインスレッドに限定し、照会中は世代番号で割り込みを検出する。
internal class CommandQueue {
    @Volatile var current: Command? = null
        private set
    @Volatile var revision = 0L
        private set
    private var pending: Command? = null

    fun begin(command: Command): Boolean {
        if (current != null) {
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
        val next = pending?.takeUnless { it == Command.APPLY_ACCESS && !canApplyAccess }
        pending = null
        current = next
        revision++
        return next
    }

    fun acceptsPoll(expected: Long) = current == null && revision == expected
}
