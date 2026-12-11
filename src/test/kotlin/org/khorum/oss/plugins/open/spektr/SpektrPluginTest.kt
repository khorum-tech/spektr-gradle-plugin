package org.khorum.oss.plugins.open.spektr

import org.gradle.api.internal.project.ProjectInternal
import org.gradle.kotlin.dsl.configure
import org.gradle.testfixtures.ProjectBuilder
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpektrPluginTest {
    private val root: File = createTempDirectory("spektr-plugin").toFile()

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `registers cacheAndVersionJar wired to the shadow jar and the shared directory`() {
        val rootProject = ProjectBuilder.builder().withProjectDir(root).build()
        val claimsDir = File(root, "claims").apply { mkdirs() }
        File(claimsDir, "version.txt").writeText("1.4.0\n")
        val project = ProjectBuilder.builder().withName("claims").withProjectDir(claimsDir).withParent(rootProject).build()

        project.pluginManager.apply("java")
        project.pluginManager.apply(SpektrPlugin::class.java)
        project.extensions.configure<SpektrJarLoadPreProcessingExtension> {
            apiProvider { jarBaseName = "claims" }
        }
        (project as ProjectInternal).evaluate()

        val task = project.tasks.getByName("cacheAndVersionJar") as SpektrCacheAndVersionJarTask
        assertEquals("claims", task.jarBaseName.get())
        assertEquals("1.4.0", task.currentVersion.get())
        assertEquals(":claims", task.ownerPath.get())
        assertEquals(File(root, "docker/jars"), task.dockerJarsDir.get().asFile)
        assertEquals("claims-1.4.0.jar", task.jarFile.get().asFile.name)
        assertTrue(task.taskDependencies.getDependencies(task).any { it.name == "shadowJar" })
    }

    @Test
    fun `the task action copies the jar into the directory`() {
        val project = ProjectBuilder.builder().withProjectDir(root).build()
        val jar = File(root, "built.jar").apply { writeText("bytes") }
        val version = File(root, "version.txt").apply { writeText("2.0.0") }

        val task = project.tasks.register("cache", SpektrCacheAndVersionJarTask::class.java).get()
        task.jarFile.set(jar)
        task.jarBaseName.set("orders")
        task.currentVersion.set("2.0.0")
        task.versionFile.set(version)
        task.dockerJarsDir.set(File(root, "out"))
        task.execute()

        assertEquals("bytes", File(root, "out/orders-2.0.0.jar").readText())
        assertEquals(":", task.ownerPath.get())
    }
}
