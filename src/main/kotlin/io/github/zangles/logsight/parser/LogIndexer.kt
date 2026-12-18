package io.github.zangles.logsight.parser

import io.github.zangles.logsight.model.LogEntryRef
import io.github.zangles.logsight.model.LogHeader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Where each entry of a file starts, and how many bytes were read to find out. */
data class LogIndex(val entries: List<LogEntryRef>, val indexedBytes: Long)

/**
 * Finds the entries of a log file without keeping their text: an entry starts at a line with a
 * `[datetime] channel.LEVEL:` header, or at a line of JSON with a level (Monolog's JsonFormatter),
 * and runs up to the next one. Lines before the first header become an entry without a header,
 * so nothing in the file is hidden.
 */
object LogIndexer {

    /** Enough of a line to read a `[datetime] channel.LEVEL:` header; the rest of a long line is skipped. */
    private const val HEAD_BYTES = 512

    /** A JSON line has its level after the context, so it is read whole, up to this size. */
    private const val MAX_JSON_LINE = 16 * 1024 * 1024
    private const val BUFFER_BYTES = 64 * 1024

    fun index(file: Path): LogIndex = index(file, 0, 1)

    /**
     * The entries from [startOffset] on, which must be where a line starts (an entry's offset), with
     * [startLine] its line number. Used to read only what was added to a growing file.
     */
    fun index(file: Path, startOffset: Long, startLine: Int): LogIndex =
        FileChannel.open(file, StandardOpenOption.READ).use { channel ->
            channel.position(startOffset)
            index(Channels.newInputStream(channel), startOffset, startLine)
        }

    fun index(input: InputStream, startOffset: Long = 0, startLine: Int = 1): LogIndex {
        val entries = ArrayList<LogEntryRef>()
        val buffer = ByteArray(BUFFER_BYTES)
        val head = ByteArray(HEAD_BYTES)
        var headLength = 0

        // The whole current line, while it may be a JSON entry (it starts with '{').
        var jsonLine: ByteArrayOutputStream? = null
        var jsonFrom = 0       // where the line's bytes start in the buffer

        var position = startOffset // bytes read so far, counted from the start of the file
        var lineStart = startOffset // byte where the current line starts
        var lineNumber = startLine
        var entryStart = -1L   // -1: no entry open yet
        var entryLine = 0
        var entryHeader: LogHeader? = null

        fun closeEntry(end: Long) {
            if (entryStart >= 0 && end > entryStart) {
                entries += LogEntryRef(entryStart, (end - entryStart).toInt(), entryLine, entryHeader)
            }
        }

        fun endOfLine() {
            val json = jsonLine
            val header = when {
                headLength > 2 && head[0] == '['.code.toByte() && head[1] in DIGITS ->
                    HeaderParser.parse(String(head, 0, headLength, Charsets.UTF_8))
                json != null -> JsonLineParser.header(json.toString(Charsets.UTF_8))
                else -> null
            }
            if (header != null || entryStart < 0) {
                closeEntry(lineStart)
                entryStart = lineStart
                entryLine = lineNumber
                entryHeader = header
            }
            headLength = 0
            jsonLine = null
        }

        fun keepJson(until: Int) {
            val json = jsonLine ?: return
            if (json.size() + (until - jsonFrom) > MAX_JSON_LINE) {
                jsonLine = null // too long to be read as one entry; it stays part of the one before
            } else {
                json.write(buffer, jsonFrom, until - jsonFrom)
            }
        }

        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            jsonFrom = 0
            for (i in 0 until read) {
                val b = buffer[i]
                if (b == NEWLINE) {
                    keepJson(i)
                    endOfLine()
                    lineStart = position + i + 1
                    lineNumber++
                } else if (headLength < HEAD_BYTES) {
                    if (headLength == 0 && b == OPEN_BRACE) {
                        jsonLine = ByteArrayOutputStream()
                        jsonFrom = i
                    }
                    head[headLength++] = b
                }
            }
            keepJson(read)
            position += read
        }
        if (position > lineStart) endOfLine() // a last line without a line break
        closeEntry(position)
        return LogIndex(entries, position)
    }

    private const val NEWLINE = '\n'.code.toByte()
    private const val OPEN_BRACE = '{'.code.toByte()
    private val DIGITS = '0'.code.toByte()..'9'.code.toByte()
}

/**
 * Reads the text of indexed entries back from the file. Keep one open while reading many entries:
 * opening the file for each one costs more than reading it.
 */
class LogReader(file: Path) : AutoCloseable {

    private val channel = FileChannel.open(file, StandardOpenOption.READ)

    fun read(entry: LogEntryRef): String {
        val bytes = ByteBuffer.allocate(entry.length)
        var at = entry.offset
        while (bytes.hasRemaining()) {
            val n = channel.read(bytes, at)
            if (n < 0) break
            at += n
        }
        return String(bytes.array(), 0, bytes.position(), Charsets.UTF_8)
    }

    override fun close() = channel.close()

    companion object {
        /** One entry, opening and closing the file. */
        fun read(file: Path, entry: LogEntryRef): String = LogReader(file).use { it.read(entry) }
    }
}
