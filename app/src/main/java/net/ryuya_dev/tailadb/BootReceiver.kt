package net.ryuya_dev.tailadb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

internal fun bootCount(context: Context): Int =
    try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: SecurityException) {
        -1
    }

internal fun shouldAutoStart(boot: Int, handled: Int, stopped: Int): Boolean =
    boot >= 0 && boot != handled && boot != stopped

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val boot = bootCount(context)
        val settings = preferences(context)
        if (!shouldAutoStart(boot, settings.getInt(HANDLED, -1), settings.getInt(STOPPED, -1))) return
        // 無効時や手動操作中の配信も消費し、強制停止解除時には再実行しない。
        settings.edit().putInt(HANDLED, boot).apply()
        if (!isEnabled(context) || TailService.running) return
        val pending = goAsync()
        TailService.autoStart(context.applicationContext) { pending.finish() }
    }

    companion object {
        private const val ENABLED = "auto_start"
        private const val HANDLED = "last_handled_boot"
        private const val STOPPED = "manual_stop_boot"

        private fun preferences(context: Context) = context.createDeviceProtectedStorageContext()
            .getSharedPreferences("boot_settings", Context.MODE_PRIVATE)

        fun isEnabled(context: Context) = preferences(context).getBoolean(ENABLED, true)

        fun setEnabled(context: Context, enabled: Boolean) {
            preferences(context).edit().putBoolean(ENABLED, enabled).apply()
        }

        fun recordManualStop(context: Context) {
            preferences(context).edit().putInt(STOPPED, bootCount(context)).apply()
        }

        fun rememberFirstLaunch(context: Context) {
            val settings = preferences(context)
            // インストール直後は起動完了の配信を受けていない。
            if (!settings.contains(HANDLED)) settings.edit().putInt(HANDLED, bootCount(context)).apply()
        }
    }
}
