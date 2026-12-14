package net.ryuya_dev.tailadb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DaemonCheckTest {
    @Test
    fun auditedPairKeepsBothHashesProfileAndVersion() {
        val adbd = "ab".repeat(32)
        val auth = "cd".repeat(32)
        for (sdk in 30..39) {
            val label = "API $sdk / Mainline ABI audited"
            assertEquals(
                label,
                State.DaemonCheck("ABI_AUDITED", adbd, auth, label, "1.0.41"),
                State.parseDaemonCheck("ABI_AUDITED\t$adbd\t$auth\t$label\t1.0.41"),
            )
        }
    }

    @Test
    fun compatibilityWarningsAllowConfirmationAfterStartOrDiagnosis() {
        for (warning in listOf("ABI_MISMATCH", "PROBE_OK", "PROBE_FAILED", "PROBE_TIMEOUT")) {
            assertTrue(warning, State.canForceCompatStart("ERROR_COMPAT", warning, ""))
            assertTrue(warning, State.canForceCompatStart("STOPPED", "", warning))
        }
    }

    @Test
    fun readFailuresTakePrecedenceOverWarnings() {
        assertFalse(State.canForceCompatStart("ERROR_COMPAT", "READ_FAILED", ""))
        assertFalse(State.canForceCompatStart("ERROR_COMPAT", "READ_FAILED", "ABI_MISMATCH"))
        assertFalse(State.canForceCompatStart("ERROR_COMPAT", "PROBE_TIMEOUT", "READ_FAILED"))
        assertFalse(State.canForceCompatStart("STOPPED", "", "READ_FAILED"))
    }

    @Test
    fun activeBackendOrBusyServiceHidesConfirmationEvenWithAnEarlierWarning() {
        for (state in listOf(
            "LISTENING", "STARTING", "AUTO_STARTING", "WAITING_TAILSCALE",
            "WAITING_NETWORK_RECOVERY", "RETRYING", "STOPPING",
        )) {
            assertFalse(state, State.canForceCompatStart(state, "", "ABI_MISMATCH"))
        }
        assertFalse(State.canForceCompatStart("STOPPED", "", "PROBE_OK", serviceRunning = true))
        assertFalse(State.canForceCompatStart("ERROR_COMPAT", "PROBE_FAILED", "", serviceRunning = true))
    }

    @Test
    fun stoppedBackendRequiresADiagnosticWarning() {
        for (result in listOf("VERIFIED", "ABI_AUDITED", "TRY_START", "FAILED", "CHECKING", "")) {
            assertFalse(result, State.canForceCompatStart("STOPPED", "", result))
        }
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
