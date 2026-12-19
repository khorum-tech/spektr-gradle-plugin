package org.khorum.oss.plugins.open.spektr

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * Copies the module's shadow JAR into [dockerJarsDir], bumping the patch version in [versionFile]
 * when the JAR's contents changed. See [JarCache] for how a shared directory is kept safe.
 */
@DisableCachingByDefault(because = "Writes into a directory other modules share and updates the version file")
abstract class SpektrCacheAndVersionJarTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val jarFile: RegularFileProperty

    @get:Input
    abstract val jarBaseName: Property<String>

    /** The version in [versionFile] when the build started. The task reads the file itself when it runs. */
    @get:Input
    abstract val currentVersion: Property<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val versionFile: RegularFileProperty

    @get:OutputDirectory
    abstract val dockerJarsDir: DirectoryProperty

    /** The project that owns [jarBaseName] in [dockerJarsDir]; defaults to this task's project path. */
    @get:Internal
    abstract val ownerPath: Property<String>

    init {
        group = "spektr"
        description = "Copies the Spektr JAR to the Docker jars directory, bumping the patch version when it changed."
        ownerPath.convention(project.path)
        // The shared directory changes whenever another module deploys, so let the task decide each time.
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun execute() {
        JarCache(
            outputDir = dockerJarsDir.get().asFile,
            baseName = jarBaseName.get(),
            owner = ownerPath.get(),
            log = logger::lifecycle,
        ).update(jarFile.get().asFile, versionFile.get().asFile)
    }
}
