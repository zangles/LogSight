package io.github.zangles.logsight.json

/** A JSON value as written in a log line. Objects keep the order of their keys. */
sealed interface JsonValue

data class JsonObject(val members: List<Pair<String, JsonValue>>) : JsonValue {
    operator fun get(key: String): JsonValue? = members.lastOrNull { it.first == key }?.second
}

data class JsonArray(val items: List<JsonValue>) : JsonValue

data class JsonString(val value: String) : JsonValue

/** A number keeps its exact digits: ids longer than a Long and decimals must not change. */
data class JsonNumber(val raw: String) : JsonValue

data class JsonBool(val value: Boolean) : JsonValue

data object JsonNull : JsonValue

/**
 * Parses the JSON that Monolog writes. It is lenient in one way only: strings may hold raw line
 * breaks, because Laravel's LineFormatter turns the escaped `\n` back into real ones.
 */
object Json {

    private const val MAX_DEPTH = 512

    /** The value that starts at [start] and the index just after it, or null if there is none. */
    fun parseAt(text: CharSequence, start: Int): Pair<JsonValue, Int>? =
        try {
            val parser = Parser(text, start)
            parser.value(0) to parser.pos
        } catch (_: ParseException) {
            null
        }

    /** The value that fills all of [text] (whitespace around it is allowed), or null. */
    fun parse(text: CharSequence): JsonValue? {
        var start = 0
        while (start < text.length && text[start].isWhitespace()) start++
        val (value, end) = parseAt(text, start) ?: return null
        for (i in end until text.length) if (!text[i].isWhitespace()) return null
        return value
    }

    /** Indented JSON text, valid even when the strings hold line breaks. */
    fun pretty(value: JsonValue, indent: String = "  "): String = StringBuilder().also { write(value, it, indent, 0) }.toString()

    private fun write(value: JsonValue, out: StringBuilder, indent: String, level: Int) {
        fun newLine(level: Int) {
            out.append('\n')
            repeat(level) { out.append(indent) }
        }
        when (value) {
            is JsonObject -> {
                if (value.members.isEmpty()) {
                    out.append("{}")
                    return
                }
                out.append('{')
                value.members.forEachIndexed { i, (key, member) ->
                    if (i > 0) out.append(',')
                    newLine(level + 1)
                    quote(key, out)
                    out.append(": ")
                    write(member, out, indent, level + 1)
                }
                newLine(level)
                out.append('}')
            }
            is JsonArray -> {
                if (value.items.isEmpty()) {
                    out.append("[]")
                    return
                }
                out.append('[')
                value.items.forEachIndexed { i, item ->
                    if (i > 0) out.append(',')
                    newLine(level + 1)
                    write(item, out, indent, level + 1)
                }
                newLine(level)
                out.append(']')
            }
            is JsonString -> quote(value.value, out)
            is JsonNumber -> out.append(value.raw)
            is JsonBool -> out.append(value.value)
            JsonNull -> out.append("null")
        }
    }

    /** Escapes only what JSON requires, so slashes and accents stay as Laravel wrote them. */
    fun quote(text: String, out: StringBuilder) {
        out.append('"')
        for (c in text) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
    }

    private class ParseException : RuntimeException(null, null, false, false)

    private class Parser(private val text: CharSequence, var pos: Int) {

        private fun fail(): Nothing = throw ParseException()

        private fun skipSpace() {
            while (pos < text.length && text[pos].let { it == ' ' || it == '\t' || it == '\n' || it == '\r' }) pos++
        }

        private fun expect(c: Char) {
            if (pos >= text.length || text[pos] != c) fail()
            pos++
        }

        fun value(depth: Int): JsonValue {
            if (depth > MAX_DEPTH || pos >= text.length) fail()
            return when (text[pos]) {
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> JsonString(string())
                't' -> literal("true", JsonBool(true))
                'f' -> literal("false", JsonBool(false))
                'n' -> literal("null", JsonNull)
                else -> number()
            }
        }

        private fun obj(depth: Int): JsonObject {
            expect('{')
            val members = ArrayList<Pair<String, JsonValue>>()
            skipSpace()
            if (pos < text.length && text[pos] == '}') {
                pos++
                return JsonObject(members)
            }
            while (true) {
                skipSpace()
                if (pos >= text.length || text[pos] != '"') fail()
                val key = string()
                skipSpace()
                expect(':')
                skipSpace()
                members += key to value(depth + 1)
                skipSpace()
                if (pos >= text.length) fail()
                when (text[pos++]) {
                    ',' -> continue
                    '}' -> return JsonObject(members)
                    else -> fail()
                }
            }
        }

        private fun array(depth: Int): JsonArray {
            expect('[')
            val items = ArrayList<JsonValue>()
            skipSpace()
            if (pos < text.length && text[pos] == ']') {
                pos++
                return JsonArray(items)
            }
            while (true) {
                skipSpace()
                items += value(depth + 1)
                skipSpace()
                if (pos >= text.length) fail()
                when (text[pos++]) {
                    ',' -> continue
                    ']' -> return JsonArray(items)
                    else -> fail()
                }
            }
        }

        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                if (pos >= text.length) fail()
                val c = text[pos++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (pos >= text.length) fail()
                        when (val e = text[pos++]) {
                            '"', '\\', '/' -> out.append(e)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) fail()
                                val code = text.subSequence(pos, pos + 4).toString().toIntOrNull(16) ?: fail()
                                out.append(code.toChar())
                                pos += 4
                            }
                            else -> fail()
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun literal(word: String, value: JsonValue): JsonValue {
            if (pos + word.length > text.length || text.subSequence(pos, pos + word.length).toString() != word) fail()
            pos += word.length
            return value
        }

        private fun number(): JsonNumber {
            val start = pos
            if (pos < text.length && text[pos] == '-') pos++
            val digitsStart = pos
            while (pos < text.length && text[pos].isAsciiDigit()) pos++
            if (pos == digitsStart) fail()
            if (pos < text.length && text[pos] == '.') {
                pos++
                val fraction = pos
                while (pos < text.length && text[pos].isAsciiDigit()) pos++
                if (pos == fraction) fail()
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                val exponent = pos
                while (pos < text.length && text[pos].isAsciiDigit()) pos++
                if (pos == exponent) fail()
            }
            return JsonNumber(text.subSequence(start, pos).toString())
        }

        private fun Char.isAsciiDigit() = this in '0'..'9'
    }
}
