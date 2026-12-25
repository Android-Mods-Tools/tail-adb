package net.ryuya_dev.tailadb

import org.junit.Assert.*
import org.junit.Test

class CommandQueueTest {
    @Test
    fun restartWinsInEitherOrderDuringDiagnosticsOrBoot() {
        for (initial in listOf(Command.DIAGNOSE, Command.VERIFY_NETWORK, Command.AUTO_START)) {
            for (first in listOf(Command.RESTART, Command.APPLY_ACCESS)) {
                val queue = CommandQueue()
                assertTrue(queue.begin(initial))
                assertFalse(queue.begin(first))
                assertFalse(queue.begin(Command.RESTART))
                assertFalse(queue.begin(Command.APPLY_ACCESS))
                assertEquals(initial, queue.current)
                assertEquals(Command.RESTART, queue.finish(canApplyAccess = true))
                assertNull(queue.finish(canApplyAccess = true))
            }
        }
    }

    @Test
    fun accessUpdatesAreCoalescedButDoNotUndoManualStop() {
        val queue = CommandQueue()
        assertTrue(queue.begin(Command.DIAGNOSE))
        repeat(5) { assertFalse(queue.begin(Command.APPLY_ACCESS)) }
        assertEquals(Command.APPLY_ACCESS, queue.finish(true))
        assertFalse(queue.begin(Command.RESTART))
        assertFalse(queue.begin(Command.STOP))
        assertFalse(queue.begin(Command.APPLY_ACCESS))
        assertEquals(Command.STOP, queue.finish(true))
        assertFalse(queue.begin(Command.RESTART))
        assertNull(queue.finish(false))
        assertTrue(queue.begin(Command.DIAGNOSE))
        assertFalse(queue.begin(Command.APPLY_ACCESS))
        assertNull(queue.finish(false))
    }

    @Test
    fun autoStartExcludesManualStartAndInvalidatesEvenAFinishedPoll() {
        val queue = CommandQueue()
        val before = queue.revision
        assertTrue(queue.acceptsPoll(before))
        assertTrue(queue.begin(Command.AUTO_START))
        assertFalse(queue.begin(Command.START))
        assertFalse(queue.acceptsPoll(queue.revision))
        assertNull(queue.finish(true))
        assertFalse(queue.acceptsPoll(before))
        assertTrue(queue.acceptsPoll(queue.revision))
        assertTrue(queue.begin(Command.START))
        assertFalse(queue.begin(Command.AUTO_START))
        assertNull(queue.finish(true))
    }
}
