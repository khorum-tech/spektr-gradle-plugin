package org.khorum.oss.plugins.open.spektr

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Builds a two-module consumer the way the README documents it: `claims` and `claims-life` both
 * deploy into the root project's `docker/jars`. Runs on the Gradle version of this build's wrapper,
 * which is the minimum the README advertises; keep the two in step.
 */
class ConsumerBuildTest {
    private lateinit var root: File
    private val jars get() = File(root, "docker/jars")

    @BeforeTest
    fun setUp() {
        root = createTempDirectory("spektr-consumer").toFile()
        File(root, "settings.gradle.kts").writeText(
            """
            rootProject.name = "consumer"
            include("claims", "claims-life")
            """.trimIndent()
        )
        module("claims")
        module("claims-life")
    }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun module(name: String, version: String = "1.0.0") {
        val dir = File(root, name)
        File(dir, "build.gradle.kts").apply { parentFile.mkdirs() }.writeText(
            """
            plugins {
                java
                id("org.khorum.oss.plugins.open.spektr")
            }

            spektr {
                apiProvider {
                    jarBaseName = "$name"
                }
            }
            """.trimIndent()
        )
        File(dir, "version.txt").writeText(version)
        resource(name, "v1")
    }

    private fun resource(module: String, content: String) {
        File(root, "$module/src/main/resources/endpoints.txt").apply { parentFile.mkdirs() }.writeText(content)
    }

    private fun runner(vararg tasks: String) = GradleRunner.create()
        .withProjectDir(root)
        .withPluginClasspath()
        .withArguments(*tasks, "--stacktrace")

    private fun build(vararg tasks: String): BuildResult = runner(*tasks).build()

    private fun jarNames() = jars.listFiles { f -> f.name.endsWith(".jar") }.orEmpty().map { it.name }.toSet()

    private fun version(module: String) = File(root, "$module/version.txt").readText().trim()

    @Test
    fun `modules sharing docker jars only replace their own jar`() {
        build(":claims-life:cacheAndVersionJar")
        val first = build(":claims:cacheAndVersionJar")
        assertTrue(first.output.contains("No existing JAR found for claims"), first.output)
        assertEquals(setOf("claims-1.0.0.jar", "claims-life-1.0.0.jar"), jarNames())

        resource("claims", "v2")
        build(":claims:cacheAndVersionJar")

        assertEquals(setOf("claims-1.0.1.jar", "claims-life-1.0.0.jar"), jarNames())
        assertEquals("1.0.1", version("claims"))
        assertEquals("1.0.0", version("claims-life"))
    }

    @Test
    fun `a failed bump keeps the last working jar`() {
        build(":claims:cacheAndVersionJar")
        val deployed = File(jars, "claims-1.0.0.jar").readBytes()

        resource("claims", "v2")
        File(root, "claims/version.txt").writeText("1.0.x")
        val failed = runner(":claims:cacheAndVersionJar").buildAndFail()

        assertTrue(failed.output.contains("is not a MAJOR.MINOR.PATCH version"), failed.output)
        assertEquals(setOf("claims-1.0.0.jar"), jarNames())
        assertTrue(deployed.contentEquals(File(jars, "claims-1.0.0.jar").readBytes()))
        assertEquals("1.0.x", version("claims"))
    }

    @Test
    fun `a pre-release version bumps instead of deleting the jar`() {
        File(root, "claims/version.txt").writeText("1.2.3-SNAPSHOT")
        build(":claims:cacheAndVersionJar")

        resource("claims", "v2")
        build(":claims:cacheAndVersionJar")

        assertEquals(setOf("claims-1.2.4-SNAPSHOT.jar"), jarNames())
        assertEquals("1.2.4-SNAPSHOT", version("claims"))
    }

    @Test
    fun `an unchanged rebuild repairs a damaged deployed jar`() {
        build(":claims:cacheAndVersionJar")
        val built = File(root, "claims/build/libs/claims-1.0.0.jar")
        File(jars, "claims-1.0.0.jar").writeText("damaged")

        val result = build(":claims:cacheAndVersionJar")

        assertTrue(result.output.contains("restoring it"), result.output)
        assertTrue(built.readBytes().contentEquals(File(jars, "claims-1.0.0.jar").readBytes()))
        assertEquals("1.0.0", version("claims"))
    }
}
