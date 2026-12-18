package io.github.zangles.logsight.parser

import java.nio.file.Files
import java.nio.file.Path

/** A file's index brought up to date, and the first entry that is new or changed. */
data class TailUpdate(val index: LogIndex, val firstChanged: Int) {
    val changed: Boolean get() = firstChanged < index.entries.size
}

/** Keeps the index of a growing log file up to date without reading it all again. */
object LogTail {

    /**
     * [previous] brought up to date with what was added to [file]. Its last entry is read again,
     * since it may still be growing (a stack trace written line by line). Null when the file is
     * not the one indexed any more (truncated, rotated or rewritten): it must be read whole.
     */
    fun update(file: Path, previous: LogIndex): TailUpdate? {
        val size = Files.size(file)
        if (size < previous.indexedBytes) return null
        if (size == previous.indexedBytes) return TailUpdate(previous, previous.entries.size)

        val last = previous.entries.lastOrNull()
        val tail = LogIndexer.index(file, last?.offset ?: 0, last?.lineNumber ?: 1)
        if (last != null) {
            // The last entry must still start where it did, with the same header.
            val first = tail.entries.firstOrNull()
            if (first == null || first.offset != last.offset || first.header != last.header) return null
        }
        val kept = if (last == null) emptyList() else previous.entries.subList(0, previous.entries.size - 1)
        return TailUpdate(LogIndex(kept + tail.entries, tail.indexedBytes), kept.size)
    }
}
