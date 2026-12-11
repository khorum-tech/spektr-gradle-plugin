package org.khorum.oss.plugins.open.spektr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SemVerTest {
    @Test
    fun `bumps the patch of a plain version`() {
        assertEquals("1.2.4", SemVer.parse(" 1.2.3\n").nextPatch().toString())
    }

    @Test
    fun `keeps pre-release and build suffixes`() {
        assertEquals("1.2.4-SNAPSHOT", SemVer.parse("1.2.3-SNAPSHOT").nextPatch().toString())
        assertEquals("0.0.10-rc.1+build.7", SemVer.parse("0.0.9-rc.1+build.7").nextPatch().toString())
    }

    @Test
    fun `handles patch numbers beyond Int`() {
        assertEquals("1.0.9999999999", SemVer.parse("1.0.9999999998").nextPatch().toString())
    }

    @Test
    fun `rejects anything that is not MAJOR_MINOR_PATCH`() {
        listOf("1.2", "1.2.x", "v1.2.3", "1.2.3-", "1.2.3+", "", "1.2.3 4").forEach { text ->
            assertFailsWith<IllegalArgumentException>(text) { SemVer.parse(text) }
        }
    }
}
