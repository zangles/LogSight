package io.github.zangles.logsight.json

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class JsonTest {

    @Test
    fun `keeps key order and exact numbers`() {
        val value = Json.parse("""{"z":1,"a":12345678901234567890,"f":1.50,"e":-2E+3}""") as JsonObject
        assertEquals(listOf("z", "a", "f", "e"), value.members.map { it.first })
        assertEquals(JsonNumber("12345678901234567890"), value["a"])
        assertEquals(JsonNumber("1.50"), value["f"])
        assertEquals(JsonNumber("-2E+3"), value["e"])
    }

    @Test
    fun `strings with escapes and with raw line breaks`() {
        val value = Json.parse("{\"a\":\"l1\nl2\",\"b\":\"\\u00f1 \\/ \\\" \\\\\"}") as JsonObject
        assertEquals(JsonString("l1\nl2"), value["a"])
        assertEquals(JsonString("ñ / \" \\"), value["b"])
    }

    @Test
    fun `rejects what is not JSON`() {
        assertNull(Json.parse("{main}"))
        assertNull(Json.parse("""{"a":1"""))
        assertNull(Json.parse("""{"a":1} x"""))
        assertNull(Json.parse("[1,]"))
        assertNull(Json.parse("[".repeat(1000) + "]".repeat(1000)))
    }

    @Test
    fun `pretty prints valid, indented JSON`() {
        val value = Json.parse("{\"a\":[1,{\"b\":null}],\"c\":{},\"d\":[],\"e\":\"x\ny/ñ\",\"t\":true}")!!
        val expected = """
            {
              "a": [
                1,
                {
                  "b": null
                }
              ],
              "c": {},
              "d": [],
              "e": "x\ny/ñ",
              "t": true
            }
        """.trimIndent()
        assertEquals(expected, Json.pretty(value))
        assertEquals(value, Json.parse(Json.pretty(value)))
    }
}
