package net.ryuya_dev.tailadb

import org.junit.Assert.*
import org.junit.Test

class AuthorizedHostsTest {
    private fun hosts(count: Int) = (1..count).joinToString(",") { "100.64.0.$it" }

    @Test
    fun lastSlotCanBeUsedByRootAndNextGrantDoesNotChangeEitherSet() {
        assertEquals(32, MAX_ALLOWED_HOSTS)
        val original = AuthorizedHosts.parse(hosts(31), "")
        val full = requireNotNull(original.change("100.64.0.32", rootAccess = true, grant = true))
        assertEquals(32, full.shell.size)
        assertEquals(setOf("100.64.0.32"), full.root)
        for (root in listOf(true, false)) assertNull(full.change("100.64.0.33", root, true))
        assertEquals(AuthorizedHosts.parse(hosts(32), "100.64.0.32"), full)
        assertEquals(31, original.shell.size)
        assertTrue(original.root.isEmpty())
    }

    @Test
    fun existingGrantsAtCapacityAndRemovalKeepRootWithinShell() {
        val full = AuthorizedHosts.parse(hosts(32) + ",100.64.0.1,", "")
        val elevated = requireNotNull(full.change("100.64.0.1", true, true))
        assertEquals(32, elevated.addresses.size)
        assertEquals(elevated, elevated.change("100.64.0.1", true, true))
        val reduced = requireNotNull(elevated.change("100.64.0.1", false, false))
        assertFalse("100.64.0.1" in reduced.shell)
        assertTrue(reduced.root.isEmpty())
        assertNotNull(reduced.change("100.64.0.33", false, true))
    }

    @Test
    fun legacyOverflowCanBeReducedWithoutGrantingAnotherHost() {
        val old = AuthorizedHosts.parse(hosts(34), hosts(34))
        assertNull(old.change("100.64.0.35", false, true))
        val reduced = requireNotNull(old.change("100.64.0.34", false, false))
        assertEquals(33, reduced.addresses.size)
        assertEquals(32, reduced.change("100.64.0.33", false, false)?.addresses?.size)
    }
}
