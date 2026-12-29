// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MiniJsonTest {

    @Test
    fun parsesNestedObjectsArraysEscapesAndUnicode() {
        val raw = """
            {
              "name": "stg_orders \"v1\"\nline2",
              "uni": "\u00e4\u00f6\u00fc",
              "count": 42,
              "ratio": 3.5e1,
              "ok": true,
              "empty": null,
              "arr": [1, -2, {"k": "v"}]
            }
        """.trimIndent()
        val obj = MiniJson.parseObject(raw)
        assertEquals("stg_orders \"v1\"\nline2", obj["name"])
        assertEquals("äöü", obj["uni"])
        assertEquals(42L, obj["count"])
        assertEquals(35.0, obj["ratio"])
        assertEquals(true, obj["ok"])
        assertEquals(null, obj["empty"])
        assertEquals(3, (obj["arr"] as List<*>).size)
    }

    @Test
    fun canonicalStringifyIgnoresKeyOrder() {
        val a = MiniJson.parseObject("""{"b": 1, "a": {"y": 2, "x": 3}}""")
        val b = MiniJson.parseObject("""{"a": {"x": 3, "y": 2}, "b": 1}""")
        assertEquals(MiniJson.canonicalStringify(a), MiniJson.canonicalStringify(b))
    }

    @Test
    fun rejectsMalformedJsonAndDeepNestingBomb() {
        assertThrows(MiniJson.JsonException::class.java) { MiniJson.parse("""{"a": }""") }
        assertThrows(MiniJson.JsonException::class.java) { MiniJson.parse("""{"a": 1} trailing""") }
        val deep = "[".repeat(140) + "0" + "]".repeat(140)
        assertThrows(MiniJson.JsonException::class.java) { MiniJson.parse(deep) }
        assertTrue(MiniJson.parse("""{"x":1}""") is Map<*, *>)
    }

    @Test
    fun stripsLeadingUtf8Bom() {
        val obj = MiniJson.parseObject("\uFEFF{\"ok\": true, \"n\": 7}")
        assertEquals(true, obj["ok"])
        assertEquals(7L, obj["n"])
    }
}
