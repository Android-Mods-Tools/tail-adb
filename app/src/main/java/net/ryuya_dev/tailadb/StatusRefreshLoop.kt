package net.ryuya_dev.tailadb

import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class StatusRefreshCadence(private val baseMs: Long, private val maxMs: Long) {
    private var delayMs = baseMs

    fun reset() {
        delayMs = baseMs
    }

    fun completed(unchanged: Boolean): Long {
        delayMs = if (unchanged) (delayMs * 2).coerceAtMost(maxMs) else baseMs
        return delayMs
    }
}

/** 画面を表示している間だけ照会し、状態変更時には次の照会を早める。 */
internal class StatusRefreshLoop<T>(
    private val snapshot: () -> Any?,
    private val refresh: () -> T,
    private val commit: (T) -> Unit = {},
    private val dispatch: (() -> Unit) -> Unit = { it() },
    private val executor: ScheduledExecutorService =
        ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true },
    private val quickDelayMs: Long = 1000,
    private val baseDelayMs: Long = 3000,
    private val maxDelayMs: Long = 15000,
) : AutoCloseable {
    private val lock = Any()
    private var revision = 0L
    private var closed = false
    private var future: ScheduledFuture<*>? = null
    private var last: Any? = null
    private var hasSnapshot = false
    private val cadence = StatusRefreshCadence(baseDelayMs, maxDelayMs)

    fun changed() =
        synchronized(lock) {
            if (closed) return@synchronized
            revision++
            cadence.reset()
            future?.cancel(false)
            schedule(quickDelayMs)
        }

    private fun schedule(delay: Long) {
        val expected = revision
        future = executor.schedule({ poll(expected) }, delay, TimeUnit.MILLISECONDS)
    }

    private fun poll(expected: Long) {
        synchronized(lock) {
            if (closed || expected != revision) return
        }
        val result = refresh()
        dispatch {
            synchronized(lock) {
                // 取得中または描画待ちに届いた変更を、古い結果で上書きしない。
                if (closed || expected != revision) return@synchronized
                commit(result)
                if (closed || expected != revision) return@synchronized
                val value = snapshot()
                val delayMs = cadence.completed(hasSnapshot && value == last)
                last = value
                hasSnapshot = true
                schedule(delayMs)
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            revision++
            future?.cancel(true)
        }
        executor.shutdownNow()
    }
}
