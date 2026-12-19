package org.khorum.oss.plugins.open.spektr

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.HexFormat

/**
 * Keeps one module's versioned JAR in a directory that several modules may share (e.g. `docker/jars`).
 *
 * The module records the exact JAR it owns, with that JAR's SHA-256, in `<baseName>.spektr-state`.
 * Only that file is ever replaced or removed, so `claims` never touches `claims-life-1.0.0.jar`.
 *
 * An update is all or nothing: the version is checked before anything changes, the new JAR is staged
 * and verified next to the old one, and the old JAR is removed only after the new JAR, the state
 * file and the version file are all in place. If any step fails, what was already changed is undone
 * and the previous JAR stays where it was.
 */
internal class JarCache(
    private val outputDir: File,
    private val baseName: String,
    private val owner: String,
    private val log: (String) -> Unit = {},
    private val writeVersion: (File, String) -> Unit = { file, text -> writeText(file, text) },
) {
    enum class Outcome { ADDED, UPDATED, REPAIRED, UNCHANGED }

    private val stateFile = File(outputDir, "$baseName$STATE_SUFFIX")
    private val legacyHashFile = File(outputDir, "$baseName.sha256")

    init {
        require(BASE_NAME.matches(baseName)) {
            "jarBaseName '$baseName' may only use letters, digits, '.', '_' and '-', and may not start with '.'"
        }
    }

    fun update(builtJar: File, versionFile: File): Outcome {
        require(builtJar.isFile) { "Built JAR ${builtJar.path} does not exist" }
        require(versionFile.isFile) { "Version file ${versionFile.path} does not exist" }
        val versionText = versionFile.readText()
        val current = SemVer.parse(versionText)

        Files.createDirectories(outputDir.toPath())
        val builtHash = sha256(builtJar)
        val state = readState(current)
        val ownedJar = state?.let { File(outputDir, it.jar) }?.takeIf { it.isFile }
        if (state == null || ownedJar == null) {
            log("No existing JAR found for $baseName — adding $current")
            install(builtJar, builtHash, "$baseName-$current.jar")
            return Outcome.ADDED
        }

        return when (builtHash) {
            sha256(ownedJar) -> {
                if (state.sha256 != builtHash || state.owner != owner || legacyHashFile.exists()) {
                    writeState(State(owner, ownedJar.name, builtHash))
                    discard(legacyHashFile)
                }
                log("No changes detected for $baseName — skipping")
                Outcome.UNCHANGED
            }
            state.sha256 -> {
                log("${ownedJar.name} no longer matches the build output — restoring it")
                install(builtJar, builtHash, ownedJar.name)
                Outcome.REPAIRED
            }
            else -> {
                val next = current.nextPatch()
                log("Changes detected for $baseName — bumping version")
                val change = VersionChange(versionFile, versionText, next)
                install(builtJar, builtHash, "$baseName-$next.jar", change, ownedJar)
                log("Version incremented: $current -> $next")
                Outcome.UPDATED
            }
        }
    }

    private class VersionChange(val file: File, val previousText: String, val next: SemVer)

    private fun install(
        builtJar: File,
        builtHash: String,
        targetName: String,
        versionChange: VersionChange? = null,
        previousJar: File? = null,
    ) {
        val target = File(outputDir, targetName)
        val staged = File.createTempFile(".$baseName-", ".jar.tmp", outputDir)
        val backup = File(outputDir, ".$targetName.previous")
        val previousState = stateFile.takeIf { it.isFile }?.readText()
        var placed = false
        var stateWritten = false
        var committed = false
        try {
            Files.copy(builtJar.toPath(), staged.toPath(), REPLACE_EXISTING)
            check(sha256(staged) == builtHash) { "The copy of ${builtJar.name} does not match the build output" }

            if (target.exists()) moveIntoPlace(target, backup)
            moveIntoPlace(staged, target)
            placed = true
            writeState(State(owner, targetName, builtHash))
            stateWritten = true
            versionChange?.let { writeVersion(it.file, it.next.toString() + trailingNewline(it.previousText)) }
            committed = true
        } finally {
            discard(staged)
            if (!committed) {
                if (stateWritten) restoreState(previousState)
                if (placed) discard(target)
                if (backup.exists()) moveIntoPlace(backup, target)
            }
            discard(backup)
        }

        log("Copied $targetName to ${outputDir.path}")
        discard(legacyHashFile)
        if (previousJar != null && previousJar != target) discard(previousJar)
    }

    /** Deletes a file this task owns, and says so when it can't, so a leftover never goes unnoticed. */
    private fun discard(file: File) {
        if (!removeIfPresent(file)) log("Could not remove ${file.name} from ${outputDir.path}; remove it by hand")
    }

    private data class State(val owner: String?, val jar: String, val sha256: String)

    private fun readState(current: SemVer): State? =
        if (stateFile.isFile) readStateFile() else readLegacyState(current)

    /** Written by plugin 1.1.x and earlier: only a hash, and the JAR named after the version file. */
    private fun readLegacyState(current: SemVer): State? =
        legacyHashFile.takeIf { it.isFile }
            ?.let { State(null, "$baseName-$current.jar", it.readText().trim()) }

    private fun readStateFile(): State? {
        val entries = stateFile.readLines()
            .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 } }
            .associate { (key, value) -> key.trim() to value.trim() }
        val recordedOwner = entries["owner"]
        check(recordedOwner == null || recordedOwner == owner) {
            "jarBaseName '$baseName' in ${outputDir.path} already belongs to project $recordedOwner. " +
                "Give each module its own jarBaseName, or delete ${stateFile.name} if $owner should own it now."
        }
        val jar = entries["jar"]?.takeIf { it.isNotEmpty() && File(it).name == it }
        return jar?.let { State(recordedOwner, it, entries["sha256"].orEmpty()) }
    }

    private fun writeState(state: State) {
        val lines = listOf("owner=${state.owner}", "jar=${state.jar}", "sha256=${state.sha256}")
        writeText(stateFile, lines.joinToString(separator = "\n", postfix = "\n"))
    }

    private fun restoreState(previous: String?) {
        if (previous == null) discard(stateFile) else writeText(stateFile, previous)
    }

    companion object {
        const val STATE_SUFFIX = ".spektr-state"
        private val BASE_NAME = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*")
        private const val BUFFER_SIZE = 64 * 1024

        /** SHA-256 of a file, read in chunks so a large fat JAR never has to fit in memory. */
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                var read = input.read(buffer)
                while (read >= 0) {
                    digest.update(buffer, 0, read)
                    read = input.read(buffer)
                }
            }
            return HexFormat.of().formatHex(digest.digest())
        }

        private fun trailingNewline(text: String): String = if (text.endsWith("\n")) "\n" else ""

        /** Writes through a temp file in the same directory, so readers see the old or the new text, never half. */
        fun writeText(file: File, text: String) {
            val temp = File.createTempFile(".${file.name}-", ".tmp", file.absoluteFile.parentFile)
            try {
                temp.writeText(text)
                moveIntoPlace(temp, file)
            } finally {
                if (!removeIfPresent(temp)) temp.deleteOnExit()
            }
        }

        /** True once the file is gone, whether it was deleted now or never existed. */
        private fun removeIfPresent(file: File): Boolean = !file.exists() || file.delete()

        private fun moveIntoPlace(source: File, target: File) {
            try {
                Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (ignored: AtomicMoveNotSupportedException) {
                Files.move(source.toPath(), target.toPath(), REPLACE_EXISTING)
            }
        }
    }
}
