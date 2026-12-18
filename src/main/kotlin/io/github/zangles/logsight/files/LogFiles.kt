package io.github.zangles.logsight.files

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/** A log file or a folder that holds some, as the tree shows them. */
sealed interface LogNode {
    val path: Path
    val name: String

    /** Last change, in epoch milliseconds; for a folder, that of its newest file. */
    val modified: Long
}

data class LogFile(
    override val path: Path,
    override val name: String,
    val size: Long,
    override val modified: Long,
) : LogNode

data class LogFolder(
    override val path: Path,
    override val name: String,
    /** The most recently changed first. */
    val children: List<LogNode>,
    override val modified: Long,
) : LogNode {
    /** The files at any depth. */
    fun files(): Sequence<LogFile> = children.asSequence().flatMap {
        when (it) {
            is LogFile -> sequenceOf(it)
            is LogFolder -> it.files()
        }
    }
}

/** Finds the log files under a folder. */
object LogFiles {

    private const val MAX_DEPTH = 16

    fun isLogFile(name: String): Boolean = name.endsWith(".log", ignoreCase = true)

    /** The folder with every log file under it, or null if it is not a folder. Folders without logs are left out. */
    fun scan(root: Path): LogFolder? {
        if (!Files.isDirectory(root)) return null
        return folder(root, root.fileName?.toString() ?: root.toString(), 0)
            ?: LogFolder(root, root.fileName?.toString() ?: root.toString(), emptyList(), 0)
    }

    private fun folder(dir: Path, name: String, depth: Int): LogFolder? {
        val children = ArrayList<LogNode>()
        try {
            Files.newDirectoryStream(dir).use { stream ->
                for (child in stream) {
                    val attributes = try {
                        Files.readAttributes(child, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                    } catch (_: IOException) {
                        continue
                    }
                    val childName = child.fileName.toString()
                    when {
                        attributes.isDirectory && depth < MAX_DEPTH -> folder(child, childName, depth + 1)?.let(children::add)
                        attributes.isRegularFile && isLogFile(childName) ->
                            children += LogFile(child, childName, attributes.size(), attributes.lastModifiedTime().toMillis())
                    }
                }
            }
        } catch (_: IOException) {
            return null
        }
        if (children.isEmpty()) return null
        children.sortWith(NEWEST_FIRST)
        return LogFolder(dir, name, children, children.first().modified)
    }

    private val NEWEST_FIRST = compareByDescending<LogNode> { it.modified }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
}
