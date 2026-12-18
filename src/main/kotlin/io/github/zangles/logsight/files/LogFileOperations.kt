package io.github.zangles.logsight.files

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** A file an operation could not change, and why. */
data class FileFailure(val path: Path, val reason: String)

/** Empties and deletes log files. Each file is tried even when one before it fails. */
object LogFileOperations {

    /**
     * Leaves each file empty, in place: a process that has it open (a queue worker, a long request)
     * keeps writing to it, which it could not do to a deleted file.
     */
    fun clear(paths: List<Path>): List<FileFailure> = each(paths) { path ->
        FileChannel.open(path, StandardOpenOption.WRITE).use { it.truncate(0) }
    }

    fun delete(paths: List<Path>): List<FileFailure> = each(paths) { path -> Files.deleteIfExists(path) }

    private fun each(paths: List<Path>, operation: (Path) -> Unit): List<FileFailure> =
        paths.mapNotNull { path ->
            try {
                operation(path)
                null
            } catch (e: IOException) {
                FileFailure(path, e.message ?: e.javaClass.simpleName)
            } catch (e: SecurityException) {
                FileFailure(path, e.message ?: e.javaClass.simpleName)
            }
        }
}
