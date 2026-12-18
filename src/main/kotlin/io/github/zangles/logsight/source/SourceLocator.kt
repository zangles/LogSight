package io.github.zangles.logsight.source

import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/** A file of a stack trace, as found in the project. */
data class SourceLocation(
    /** The path as the trace shows it: relative to the project when it is inside. */
    val display: String,
    /** The file on this computer; null when it cannot be found. */
    val path: Path?,
    val line: Int?,
    /** Code of a dependency rather than of the project. */
    val vendor: Boolean,
)

/**
 * Finds the files of a stack trace in the project. A log written on a server or in a container
 * has its paths (`/var/www/html/app/Foo.php`), so when a path does not exist here, the longest
 * end of it that exists under the project is used, and the part dropped is remembered for the
 * next paths. Touches the disk: call it off the EDT.
 */
class SourceLocator(private val projectDir: Path?) {

    /** Beginnings of paths that stand for [projectDir] (`/var/www/html/`), learned on the way. */
    private val knownPrefixes = LinkedHashSet<String>()

    /** Files already looked for, found or not: a trace repeats them. */
    private val found = HashMap<String, Path?>()

    @Synchronized
    fun locate(file: String, line: Int?): SourceLocation {
        val normalized = file.replace('\\', '/')
        // Not getOrPut: it would look again for the files that were not found.
        val path = if (normalized in found) found[normalized] else findFile(normalized).also { found[normalized] = it }
        val relative = path?.let(::relativeToProject)
        val display = relative ?: normalized
        val vendor = (relative ?: normalized).let { it.startsWith("vendor/") || "/vendor/" in it }
        return SourceLocation(display, path, line, vendor)
    }

    private fun findFile(normalized: String): Path? {
        toPath(normalized)?.takeIf(Files::isRegularFile)?.let { return it }
        val base = projectDir ?: return null

        for (prefix in knownPrefixes) {
            if (normalized.startsWith(prefix)) {
                base.resolveSafe(normalized.substring(prefix.length))?.takeIf(Files::isRegularFile)?.let { return it }
            }
        }
        // Drop leading folders one at a time: /var/www/html/app/Foo.php, var/www/html/app/Foo.php, … app/Foo.php.
        var slash = normalized.indexOf('/')
        while (slash >= 0 && slash < normalized.length - 1) {
            val rest = normalized.substring(slash + 1)
            val candidate = base.resolveSafe(rest)
            if (candidate != null && Files.isRegularFile(candidate)) {
                knownPrefixes += normalized.substring(0, slash + 1)
                return candidate
            }
            slash = normalized.indexOf('/', slash + 1)
        }
        return null
    }

    private fun relativeToProject(path: Path): String? {
        val base = projectDir ?: return null
        return try {
            val absolute = path.toAbsolutePath().normalize()
            val root = base.toAbsolutePath().normalize()
            if (absolute.startsWith(root)) root.relativize(absolute).toString().replace('\\', '/') else null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun Path.resolveSafe(other: String): Path? = try {
        resolve(other)
    } catch (_: InvalidPathException) {
        null
    }

    private fun toPath(text: String): Path? = try {
        Path.of(text)
    } catch (_: InvalidPathException) {
        null
    }
}
