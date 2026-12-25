package net.ryuya_dev.tailadb

import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class StatusRefreshLoopTest {
    @Test
    fun stableStatesBackOffAndChangesResetTheCadence() {
        val cadence = StatusRefreshCadence(3000, 15000)
        assertEquals(3000L, cadence.completed(false))
        assertEquals(
            listOf(6000L, 12000L, 15000L, 15000L),
            List(4) { cadence.completed(true) },
        )
        assertEquals(3000L, cadence.completed(false))
        cadence.completed(true)
        cadence.reset()
        assertEquals(6000L, cadence.completed(true))
    }

    @Test
    fun changesDuringRefreshDoNotCreateParallelOrDuplicateLoops() {
        val calls = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val second = CountDownLatch(1)
        val loop =
            StatusRefreshLoop(
                snapshot = { "unchanged" },
                refresh = {
                    when (calls.incrementAndGet()) {
                        1 -> {
                            entered.countDown()
                            assertTrue(release.await(3, TimeUnit.SECONDS))
                        }
                        2 -> second.countDown()
                        else -> fail("Duplicate polling loop")
                    }
                },
                quickDelayMs = 1,
                baseDelayMs = 60000,
                maxDelayMs = 60000,
            )
        try {
            loop.changed()
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            repeat(100) { loop.changed() }
            assertEquals(1, calls.get())
            release.countDown()
            assertTrue(second.await(3, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            loop.close()
        }
        loop.changed() // 画面を離れた後は処理の追加も拒否例外も発生しない。
        assertEquals(2, calls.get())
    }

    @Test
    fun onlyTheCurrentRevisionMaySaveOrRenderEvenAfterDispatch() {
        val deliveries = LinkedBlockingQueue<() -> Unit>()
        val reads = AtomicInteger()
        val saved = mutableListOf<Int>()
        val rendered = mutableListOf<Int>()
        val loop = StatusRefreshLoop(
            snapshot = { saved.lastOrNull() },
            refresh = { reads.incrementAndGet() },
            dispatch = { deliveries.add(it) },
            commit = {
                saved.add(it)
                rendered.add(it)
            },
            quickDelayMs = 1,
            baseDelayMs = 60000,
        )
        try {
            loop.changed()
            val stale = requireNotNull(deliveries.poll(3, TimeUnit.SECONDS))
            loop.changed()
            val current = requireNotNull(deliveries.poll(3, TimeUnit.SECONDS))
            current()
            stale()
            assertEquals(listOf(2), saved)
            assertEquals(listOf(2), rendered)
            loop.changed()
            val stopped = requireNotNull(deliveries.poll(3, TimeUnit.SECONDS))
            loop.close()
            stopped()
            assertEquals(listOf(2), saved)
            assertEquals(listOf(2), rendered)
        } finally {
            loop.close()
        }
    }
}
