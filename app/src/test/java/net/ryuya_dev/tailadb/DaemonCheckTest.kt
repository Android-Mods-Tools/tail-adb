package net.ryuya_dev.tailadb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DaemonCheckTest {
    @Test
    fun auditedPairKeepsBothHashesProfileAndVersion() {
        val adbd = "ab".repeat(32)
        val auth = "cd".repeat(32)
        val label = "Android 37 / Mainline ABI audited"
        assertEquals(
            State.DaemonCheck("ABI_AUDITED", adbd, auth, label, "1.0.41"),
            State.parseDaemonCheck("ABI_AUDITED\t$adbd\t$auth\t$label\t1.0.41"),
        )
    }

    @Test
    fun knownPairsAndFailuresAllowEmptyVersion() {
        for (result in listOf("VERIFIED", "TRY_START", "READ_FAILED", "ABI_MISMATCH",
            "PROBE_OK", "PROBE_FAILED", "PROBE_TIMEOUT")) {
            assertEquals(
                State.DaemonCheck(result, null, null, "", null),
                State.parseDaemonCheck("$result\t\t\t\t"),
            )
        }
    }

    @Test
    fun malformedDiagnosticsCannotIntroduceResultsOrUnvalidatedFields() {
        assertNull(State.parseDaemonCheck("ABI_AUDITED\t\t\t"))
        assertNull(State.parseDaemonCheck("ABI_AUDITED_EXTRA\t\t\t\t"))
        val label = "x".repeat(121)
        assertEquals(
            State.DaemonCheck("ABI_AUDITED", null, null, label.take(120), null),
            State.parseDaemonCheck("ABI_AUDITED\tbad\tbad\t$label\t1.0.41x"),
        )
    }
}
