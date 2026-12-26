package net.ryuya_dev.tailadb

import org.junit.Assert.*
import org.junit.Test

class WirelessAdbTest {
    @Test
    fun explicitActionsOnlySelectTheThreeNativeOperations() {
        assertEquals("on", Command.fromAction("ENABLE_WIRELESS_ADB").wirelessOperation)
        assertEquals("off", Command.fromAction("DISABLE_WIRELESS_ADB").wirelessOperation)
        assertEquals("status", Command.fromAction("CHECK_WIRELESS_ADB").wirelessOperation)
        assertNull(Command.fromAction("ENABLE_WIRELESS_ADB extra").wirelessOperation)
        assertEquals(Command.START, Command.fromAction(null))
    }

    @Test
    fun wirelessResultsAreIndependentOfTheListenerAndPeer() {
        for (state in WirelessAdbState.entries) {
            val line = "TAILADB\tWIRELESS_ADB\t${state.name}"
            val failed = state == WirelessAdbState.ERROR
            val single = NativeResult.parse(sequenceOf(line)).completed(if (failed) 1 else 0)
            assertEquals(state, single.wirelessAdb)
            assertEquals(failed, single.failed)
            assertNull(single.backend)
            val mixed = NativeResult.parse(sequenceOf(
                "TAILADB\tLISTENING\t100.64.0.10:5555\ttun0\t0\t42\t5556",
                line, "TAILADB\tPEER\t100.64.0.12\tSHELL",
            ))
            assertEquals(state, mixed.wirelessAdb)
            assertEquals("100.64.0.10:5555", mixed.backend?.endpoint)
            assertEquals("100.64.0.12", mixed.backend?.peer)
        }
    }

    @Test
    fun invalidRecordsAndNonzeroExitsCannotIndicateSuccess() {
        for (value in listOf("", "enabled", "1", "ENABLED ", "DISABLED\textra")) {
            val result = NativeResult.parse(sequenceOf("TAILADB\tWIRELESS_ADB\t$value"))
            assertNull(result.wirelessAdb)
            assertNull(result.backend)
            assertTrue(result.completed(0).failed)
        }
        val failed = NativeResult.parse(sequenceOf("TAILADB\tWIRELESS_ADB\tENABLED")).completed(1)
        assertEquals(WirelessAdbState.ERROR, failed.wirelessAdb)
        assertNull(failed.backend)
        val denied = NativeResult.parse(sequenceOf(
            "TAILADB\tWIRELESS_ADB\tENABLED", "TAILADB\tERROR_ROOT\t",
        )).completed(1)
        assertTrue(denied.failed)
        assertNull(denied.wirelessAdb)
    }

    @Test
    fun restartAndLatestWirelessChangeSurviveConcurrentChecks() {
        val queue = CommandQueue()
        val before = queue.revision
        assertTrue(queue.begin(Command.DIAGNOSE))
        assertFalse(queue.begin(Command.ENABLE_WIRELESS_ADB))
        assertFalse(queue.begin(Command.RESTART))
        assertFalse(queue.begin(Command.DISABLE_WIRELESS_ADB))
        assertFalse(queue.begin(Command.CHECK_WIRELESS_ADB))
        assertEquals(Command.RESTART, queue.finish(true))
        assertEquals(Command.DISABLE_WIRELESS_ADB, queue.finish(true))
        assertNull(queue.finish(true))
        assertFalse(queue.acceptsPoll(before))
        assertTrue(queue.acceptsPoll(queue.revision))
    }

    @Test
    fun stopHasPriorityAndWirelessChecksDoNotStartTheBackend() {
        val queue = CommandQueue()
        assertTrue(queue.begin(Command.ENABLE_WIRELESS_ADB))
        assertFalse(queue.begin(Command.CHECK_WIRELESS_ADB))
        assertFalse(queue.begin(Command.STOP))
        assertEquals(Command.STOP, queue.finish(true))
        assertEquals(Command.CHECK_WIRELESS_ADB, queue.finish(false))
        assertNull(queue.finish(false))
    }
}
