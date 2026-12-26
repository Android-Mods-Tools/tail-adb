package net.ryuya_dev.tailadb

import org.junit.Assert.*
import org.junit.Test

class BackendStateTest {
    private val address = "100.64.0.10:5555"
    private val listening = "$address\ttun0\t10\t42\t5556"

    @Test
    fun onlyListeningCanExposeAnEndpointOrPeer() {
        for (code in listOf("WAITING_TAILSCALE", "WAITING_SELECTED_USER", "WAITING_NETWORK_INSPECTION",
            "WAITING_NETWORK_RECOVERY", "WAITING_MULTIPLE_TAILSCALE", "RETRYING", "STOPPING", "STOPPED")) {
            for (detail in listOf("0\t10,100.64.0.10,tun0", listening)) {
                val result = NativeResult.parse(sequenceOf("TAILADB\t$code\t$detail", "TAILADB\tPEER\t100.64.0.2\tSHELL"))
                assertNull(code, result.backend?.endpoint)
                assertNull(code, result.backend?.copyableEndpoint(10, false))
                assertNull(code, result.backend?.copyableEndpoint(10, true))
                assertEquals(code, "", result.backend?.peer)
            }
        }
        val active = NativeResult.parse(sequenceOf("TAILADB\tLISTENING\t$listening", "TAILADB\tPEER\t100.64.0.2\tSHELL"))
        assertEquals(address, active.backend?.endpoint)
        assertEquals("100.64.0.2", active.backend?.peer)
        assertEquals(address, active.backend?.copyableEndpoint(10, true))
        assertNull(active.backend?.copyableEndpoint(0, false))
        val noHealth = BackendStatus("LISTENING", "$address\ttun0\t10\t42\t0")
        assertEquals(address, noHealth.copyableEndpoint(10, false))
        assertNull(noHealth.copyableEndpoint(10, true))
        assertEquals("READY", active.backend?.networkResult(10, null))
        assertEquals("MISMATCH", active.backend?.networkResult(0, "READY"))
        for (invalid in listOf("0", "100.64.0.10:99999", "100.64.999.1:5555", "192.168.1.1:5555"))
            assertNull(BackendStatus("LISTENING", invalid).endpoint)
    }

    @Test
    fun peerRecordsReplaceTheWholeListAndItsEffectivePermission() {
        fun status(vararg records: String) = requireNotNull(NativeResult.parse(
            sequenceOf("TAILADB\tLISTENING\t$listening") + records.asSequence().map { "TAILADB\t$it" },
        ).backend)
        val pending = "PEER\t100.64.0.3\tPENDING"
        val mixed = "PEER\t100.64.0.2,100.64.0.3\tSHELL"
        val remaining = "PEER\t100.64.0.2\tROOT"
        assertEquals("100.64.0.3", status(pending).singlePeer)
        assertEquals("PENDING", status(pending).peerAccess)
        val active = status(pending, mixed)
        assertEquals(listOf("100.64.0.2", "100.64.0.3"), active.peers)
        assertNull(active.singlePeer)
        assertEquals("SHELL", active.peerAccess)
        assertEquals(address, active.copyableEndpoint(10, true))
        assertEquals("100.64.0.2", status(mixed, remaining).singlePeer)
        assertEquals("ROOT", status(mixed, remaining).peerAccess)
        val closed = status(mixed, remaining, "PEER_CLOSED\t")
        assertTrue(closed.peers.isEmpty())
        assertNull(closed.singlePeer)
        assertEquals("", closed.peerAccess)
    }

    @Test
    fun peerListsNeverBecomeIndividualGrants() {
        val all = (1..8).joinToString(",") { "100.127.255.$it" }
        val active = BackendStatus("LISTENING", listening, all, "ROOT")
        assertEquals(8, active.peers.size)
        assertNull(active.singlePeer)
        assertNull(AuthorizedHosts.parse("", "").change(all, rootAccess = true, grant = true))
        for (invalid in listOf("$all,100.64.0.9", "100.64.0.2,", "100.64.0.2,192.168.0.1", "100.64.256.1")) {
            assertTrue(active.copy(peer = invalid).peers.isEmpty())
        }
        assertTrue(active.copy(code = "STOPPED").peers.isEmpty())
    }

    @Test
    fun waitingOverridesEarlierSuccessfulCheck() {
        for ((code, result) in mapOf(
            "WAITING_MULTIPLE_TAILSCALE" to "MULTIPLE",
            "WAITING_SELECTED_USER" to "OTHER_USER",
            "WAITING_NETWORK_INSPECTION" to "INSPECTION_ERROR",
            "WAITING_TAILSCALE" to "UNAVAILABLE",
            "WAITING_NETWORK_RECOVERY" to "RECOVERY",
        )) assertEquals(result, BackendStatus(code, "0").networkResult(0, "READY"))
    }

    @Test
    fun bootCountAndTimeProtectNetworkCache() {
        val saved = NetworkCheck("READY", 10, 42, 3000)
        assertEquals("READY", saved.validResult(10, 42, 3000))
        assertEquals("READY", saved.validResult(10, 42, 47999))
        assertNull(saved.validResult(10, 42, 48000))
        assertNull(saved.validResult(10, 42, 2999))
        assertNull(saved.validResult(10, 43, 3001))
        assertNull(saved.validResult(0, 42, 3010))
        assertNull(saved.copy(boot = -1).validResult(10, -1, 3010))
    }

    @Test
    fun onlyANewKnownBootCanStartAutomatically() {
        assertFalse(shouldAutoStart(8, 8, -1))
        assertFalse(shouldAutoStart(8, 7, 8))
        assertFalse(shouldAutoStart(-1, 8, 8))
        assertTrue(shouldAutoStart(9, 8, 8))
        assertTrue(shouldAutoStart(1, -1, -1))
    }

    @Test
    fun checkingExistsOnlyWhileRunningAndLegacyValuesAreIgnored() {
        for (code in listOf("STARTING", "STOPPING", "AUTO_STARTING", "CHECKING")) {
            assertTrue(State.isTransient(code))
            assertTrue(State.isBusy(code))
            assertEquals("", State.diagnosticState(code, checking = false))
        }
        assertEquals("CHECKING", State.diagnosticState("VERIFIED", checking = true))
        assertEquals("VERIFIED", State.diagnosticState("VERIFIED", checking = false))
        assertFalse(State.isTransient("LISTENING"))
        assertFalse(State.isTransient("ERROR_ROOT"))
    }

    @Test
    fun startupAndRootErrorsSurviveLaterRecords() {
        for (code in listOf("ERROR_STORAGE", "ERROR_PIPE", "ERROR_ALREADY_RUNNING", "ERROR_ROOT")) {
            val result = NativeResult.parse(sequenceOf("warning", "TAILADB\t$code\t", "TAILADB\tSTOPPED\t"))
            assertTrue(result.failed)
            assertEquals(code, result.backend?.code)
        }
    }

    @Test
    fun rejectedRootCommandsCannotRetainAPreviousSuccess() {
        val denied = NativeResult.parse(sequenceOf("su: permission denied"))
        assertEquals("ERROR_ROOT", denied.completed(1).backend?.code)
        assertEquals("ERROR_ROOT", denied.completed(0).backend?.code)
        val failed = NativeResult.parse(sequenceOf("TAILADB\tERROR_STORAGE\t"))
        assertEquals("ERROR_STORAGE", failed.completed(3).backend?.code)
        val stale = NativeResult.parse(sequenceOf("TAILADB\tLISTENING\t$listening", "TAILADB\tERROR_ROOT\t"))
        assertEquals("ERROR_ROOT", stale.completed(1).backend?.code)
        assertNull(stale.backend?.endpoint)
    }

    @Test
    fun diagnosticResultIsParsedTogetherWithTheNetworkCheck() {
        val result = NativeResult.parse(sequenceOf("TAILADB\tDAEMON_CHECK\tVERIFIED\t\t\t\t",
            "TAILADB\tNETWORK_CHECK\tREADY\t10\t1\ttun0\t100.64.0.10"))
        assertNull(result.backend)
        assertEquals("VERIFIED", result.diagnostic?.result)
        assertEquals("READY\t10\t1\ttun0\t100.64.0.10", result.network)
    }
}
