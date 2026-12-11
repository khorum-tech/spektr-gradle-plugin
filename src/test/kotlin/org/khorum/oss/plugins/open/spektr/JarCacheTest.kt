package org.khorum.oss.plugins.open.spektr

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JarCacheTest {
    private lateinit var root: File
    private lateinit var jars: File

    @BeforeTest
    fun setUp() {
        root = createTempDirectory("jar-cache").toFile()
        jars = File(root, "docker/jars")
    }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun module(name: String, version: String = "1.0.0"): Pair<File, File> {
        val dir = File(root, name).apply { mkdirs() }
        val jar = File(dir, "build/$name.jar").apply { parentFile.mkdirs(); writeText("$name v1") }
        val versionFile = File(dir, "version.txt").apply { writeText(version) }
        return jar to versionFile
    }

    private fun cache(name: String, owner: String = ":$name", writeVersion: ((File, String) -> Unit)? = null) =
        if (writeVersion == null) JarCache(jars, name, owner) else JarCache(jars, name, owner, {}, writeVersion)

    private fun jarNames() = jars.listFiles { f -> f.name.endsWith(".jar") }.orEmpty().map { it.name }.toSet()

    @Test
    fun `first run adds the jar at the current version without bumping`() {
        val (jar, version) = module("claims")

        assertEquals(JarCache.Outcome.ADDED, cache("claims").update(jar, version))

        assertEquals(setOf("claims-1.0.0.jar"), jarNames())
        assertEquals("1.0.0", version.readText())
        assertTrue(File(jars, "claims.spektr-state").readText().contains("jar=claims-1.0.0.jar"))
    }

    @Test
    fun `a sibling whose name starts with this module's name is never touched`() {
        val (lifeJar, lifeVersion) = module("claims-life")
        val (jar, version) = module("claims")

        cache("claims-life").update(lifeJar, lifeVersion)
        // claims-life-1.0.0.jar starts with "claims-": claims must still see itself as new.
        assertEquals(JarCache.Outcome.ADDED, cache("claims").update(jar, version))

        jar.writeText("claims v2")
        assertEquals(JarCache.Outcome.UPDATED, cache("claims").update(jar, version))

        assertEquals(setOf("claims-1.0.1.jar", "claims-life-1.0.0.jar"), jarNames())
        assertEquals("1.0.0", lifeVersion.readText())
        assertEquals("1.0.1", version.readText())
    }

    @Test
    fun `unchanged build with an intact jar is skipped`() {
        val (jar, version) = module("claims")
        cache("claims").update(jar, version)

        assertEquals(JarCache.Outcome.UNCHANGED, cache("claims").update(jar, version))
        assertEquals(setOf("claims-1.0.0.jar"), jarNames())
        assertEquals("1.0.0", version.readText())
    }

    @Test
    fun `a pre-release version bumps its patch and keeps the suffix`() {
        val (jar, version) = module("claims", "1.2.3-SNAPSHOT\n")
        cache("claims").update(jar, version)

        jar.writeText("claims v2")
        assertEquals(JarCache.Outcome.UPDATED, cache("claims").update(jar, version))

        assertEquals(setOf("claims-1.2.4-SNAPSHOT.jar"), jarNames())
        assertEquals("1.2.4-SNAPSHOT\n", version.readText())
    }

    @Test
    fun `an invalid version fails before anything changes`() {
        val (jar, version) = module("claims", "1.2.3")
        cache("claims").update(jar, version)
        val state = File(jars, "claims.spektr-state").readText()

        jar.writeText("claims v2")
        version.writeText("1.2")
        assertFailsWith<IllegalArgumentException> { cache("claims").update(jar, version) }

        assertEquals(setOf("claims-1.2.3.jar"), jarNames())
        assertEquals("claims v1", File(jars, "claims-1.2.3.jar").readText())
        assertEquals("1.2", version.readText())
        assertEquals(state, File(jars, "claims.spektr-state").readText())
    }

    @Test
    fun `a failed version write keeps the previous jar, state and version`() {
        val (jar, version) = module("claims")
        cache("claims").update(jar, version)
        val state = File(jars, "claims.spektr-state").readText()

        jar.writeText("claims v2")
        val failing = cache("claims") { _, _ -> throw IOException("disk full") }
        assertFailsWith<IOException> { failing.update(jar, version) }

        assertEquals(setOf("claims-1.0.0.jar"), jarNames())
        assertEquals("claims v1", File(jars, "claims-1.0.0.jar").readText())
        assertEquals("1.0.0", version.readText())
        assertEquals(state, File(jars, "claims.spektr-state").readText())
        assertTrue(jars.listFiles().orEmpty().none { it.name.startsWith(".") }, "no temp files left behind")

        // The next run still sees the change and bumps normally.
        assertEquals(JarCache.Outcome.UPDATED, cache("claims").update(jar, version))
        assertEquals(setOf("claims-1.0.1.jar"), jarNames())
    }

    @Test
    fun `a failed write when the target name already exists puts the old file back`() {
        val (jar, version) = module("claims")
        cache("claims").update(jar, version)
        // The version file says 1.0.0 but 1.0.1 is already sitting in the directory.
        File(jars, "claims-1.0.1.jar").writeText("someone else's bytes")

        jar.writeText("claims v2")
        assertFailsWith<IOException> {
            cache("claims") { _, _ -> throw IOException("disk full") }.update(jar, version)
        }

        assertEquals("someone else's bytes", File(jars, "claims-1.0.1.jar").readText())
        assertEquals("claims v1", File(jars, "claims-1.0.0.jar").readText())
    }

    @Test
    fun `a damaged deployed jar is restored from an unchanged build`() {
        val (jar, version) = module("claims")
        cache("claims").update(jar, version)
        File(jars, "claims-1.0.0.jar").writeText("corrupted")

        assertEquals(JarCache.Outcome.REPAIRED, cache("claims").update(jar, version))

        assertEquals("claims v1", File(jars, "claims-1.0.0.jar").readText())
        assertEquals("1.0.0", version.readText())
    }

    @Test
    fun `a deleted deployed jar is added again at the current version`() {
        val (jar, version) = module("claims")
        cache("claims").update(jar, version)
        File(jars, "claims-1.0.0.jar").delete()

        assertEquals(JarCache.Outcome.ADDED, cache("claims").update(jar, version))
        assertEquals(setOf("claims-1.0.0.jar"), jarNames())
    }

    @Test
    fun `a directory from plugin 1_1 is taken over without a bump`() {
        val (jar, version) = module("claims", "1.0.4")
        jars.mkdirs()
        jar.copyTo(File(jars, "claims-1.0.4.jar"))
        File(jars, "claims.sha256").writeText(JarCache.sha256(jar))

        assertEquals(JarCache.Outcome.UNCHANGED, cache("claims").update(jar, version))

        assertFalse(File(jars, "claims.sha256").exists())
        assertTrue(File(jars, "claims.spektr-state").readText().contains("owner=:claims"))
        assertEquals("1.0.4", version.readText())
    }

    @Test
    fun `a changed build in a directory from plugin 1_1 bumps and cleans up the hash file`() {
        val (jar, version) = module("claims", "1.0.4")
        jars.mkdirs()
        jar.copyTo(File(jars, "claims-1.0.4.jar"))
        File(jars, "claims.sha256").writeText(JarCache.sha256(jar))

        jar.writeText("claims v2")
        assertEquals(JarCache.Outcome.UPDATED, cache("claims").update(jar, version))

        assertEquals(setOf("claims-1.0.5.jar"), jarNames())
        assertFalse(File(jars, "claims.sha256").exists())
    }

    @Test
    fun `two projects may not share a jar base name`() {
        val (jar, version) = module("claims")
        cache("claims", owner = ":claims").update(jar, version)

        val error = assertFailsWith<IllegalStateException> { cache("claims", owner = ":other").update(jar, version) }
        assertTrue(error.message.orEmpty().contains("already belongs to project :claims"))
    }

    @Test
    fun `a state file naming a path outside the directory is ignored`() {
        val (jar, version) = module("claims")
        jars.mkdirs()
        File(jars, "claims.spektr-state").writeText("owner=:claims\njar=../escape.jar\nsha256=x\n")

        assertEquals(JarCache.Outcome.ADDED, cache("claims").update(jar, version))
        assertEquals(setOf("claims-1.0.0.jar"), jarNames())
    }

    @Test
    fun `base names that could leave the directory are rejected`() {
        listOf("../claims", "a/b", ".hidden", "").forEach { name ->
            assertFailsWith<IllegalArgumentException>(name) { JarCache(jars, name, ":claims") }
        }
    }

    @Test
    fun `missing inputs fail with a clear message`() {
        val (jar, version) = module("claims")
        assertFailsWith<IllegalArgumentException> { cache("claims").update(File(root, "nope.jar"), version) }
        assertFailsWith<IllegalArgumentException> { cache("claims").update(jar, File(root, "nope.txt")) }
    }

    @Test
    fun `sha256 streams files larger than its buffer`() {
        val big = File(root, "big.bin")
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        Files.write(big.toPath(), bytes)

        val expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        assertEquals(expected, JarCache.sha256(big))
    }
}
