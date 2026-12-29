// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

/**
 * Strict, zero-dependency RFC-8259 JSON parser built for large dbt manifest.json files.
 * Immune to Jackson 2 vs Jackson 3 classpath conflicts across IntelliJ Platform 2026.1-2026.3+.
 */
object MiniJson {

    private const val MAX_DEPTH = 128
    private const val MAX_INPUT_CHARS = 128 * 1024 * 1024

    class JsonException(message: String) : IllegalArgumentException(message)

    fun parse(input: String): Any? {
        val cleaned = if (input.isNotEmpty() && input[0] == '\uFEFF') input.substring(1) else input
        if (cleaned.length > MAX_INPUT_CHARS) {
            throw JsonException("JSON input exceeds ${MAX_INPUT_CHARS / (1024 * 1024)} MiB safety limit")
        }
        val parser = Parser(cleaned)
        parser.skipWs()
        val value = parser.readValue(0)
        parser.skipWs()
        if (!parser.eof()) {
            throw JsonException("Unexpected trailing character at index ${parser.pos}")
        }
        return value
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(input: String): Map<String, Any?> {
        return parse(input) as? Map<String, Any?>
            ?: throw JsonException("Expected top-level JSON object")
    }

    /**
     * Canonical deterministic JSON serialization for config/schema diffing.
     * Object keys are sorted lexicographically so key-order noise never triggers false diffs.
     */
    fun canonicalStringify(value: Any?): String {
        val sb = StringBuilder()
        writeCanonical(value, sb)
        return sb.toString()
    }

    private fun writeCanonical(value: Any?, sb: StringBuilder) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Number -> {
                val d = value.toDouble()
                if (value is Long || value is Int) {
                    sb.append(value.toString())
                } else if (d.isFinite() && d == kotlin.math.floor(d) && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) {
                    sb.append(d.toLong().toString())
                } else {
                    sb.append(value.toString())
                }
            }
            is String -> writeString(value, sb)
            is List<*> -> {
                sb.append('[')
                for (i in value.indices) {
                    if (i > 0) sb.append(',')
                    writeCanonical(value[i], sb)
                }
                sb.append(']')
            }
            is Map<*, *> -> {
                sb.append('{')
                val sortedKeys = value.keys.map { it.toString() }.sorted()
                var first = true
                for (k in sortedKeys) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(k, sb)
                    sb.append(':')
                    writeCanonical(value[k], sb)
                }
                sb.append('}')
            }
            else -> writeString(value.toString(), sb)
        }
    }

    private fun writeString(s: String, sb: StringBuilder) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) {
                    sb.append("\\u")
                    sb.append(c.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
    }

    private class Parser(private val s: String) {
        var pos: Int = 0
        private val len: Int = s.length

        fun eof(): Boolean = pos >= len

        fun skipWs() {
            while (pos < len) {
                when (s[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun readValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) {
                throw JsonException("JSON nesting exceeds max depth $MAX_DEPTH")
            }
            if (pos >= len) throw JsonException("Unexpected end of JSON input")
            return when (val c = s[pos]) {
                '{' -> readObject(depth + 1)
                '[' -> readArray(depth + 1)
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> throw JsonException("Unexpected character '$c' at index $pos")
            }
        }

        private fun readObject(depth: Int): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < len && s[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (pos >= len || s[pos] != '"') {
                    throw JsonException("Expected object key string at index $pos")
                }
                val key = readString()
                skipWs()
                if (pos >= len || s[pos] != ':') {
                    throw JsonException("Expected ':' after object key at index $pos")
                }
                pos++
                skipWs()
                map[key] = readValue(depth)
                skipWs()
                if (pos >= len) throw JsonException("Unterminated JSON object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw JsonException("Expected ',' or '}' in object at index $pos")
                }
            }
        }

        private fun readArray(depth: Int): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < len && s[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                skipWs()
                list.add(readValue(depth))
                skipWs()
                if (pos >= len) throw JsonException("Unterminated JSON array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw JsonException("Expected ',' or ']' in array at index $pos")
                }
            }
        }

        private fun readString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            var start = pos
            while (pos < len) {
                val c = s[pos]
                if (c == '"') {
                    if (pos > start) sb.append(s, start, pos)
                    pos++
                    return sb.toString()
                }
                if (c.code < 0x20) {
                    throw JsonException("Unescaped control character in string at index $pos")
                }
                if (c == '\\') {
                    if (pos > start) sb.append(s, start, pos)
                    pos++
                    if (pos >= len) throw JsonException("Unterminated escape sequence")
                    when (val esc = s[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> sb.append(readHexUnit())
                        else -> throw JsonException("Invalid escape '\\$esc' at index ${pos - 1}")
                    }
                    start = pos
                } else {
                    pos++
                }
            }
            throw JsonException("Unterminated JSON string")
        }

        private fun readHexUnit(): Char {
            if (pos + 4 > len) throw JsonException("Truncated unicode escape at index $pos")
            var code = 0
            for (i in 0 until 4) {
                val ch = s[pos + i]
                val digit = when (ch) {
                    in '0'..'9' -> ch - '0'
                    in 'a'..'f' -> ch - 'a' + 10
                    in 'A'..'F' -> ch - 'A' + 10
                    else -> throw JsonException("Invalid hex digit '$ch' in unicode escape at index ${pos + i}")
                }
                code = (code shl 4) or digit
            }
            pos += 4
            return code.toChar()
        }

        private fun readLiteral(literal: String, value: Any?): Any? {
            if (!s.startsWith(literal, pos)) {
                throw JsonException("Invalid literal at index $pos")
            }
            pos += literal.length
            return value
        }

        private fun readNumber(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            if (pos >= len) throw JsonException("Invalid number at index $start")
            if (s[pos] == '0') {
                pos++
            } else if (s[pos] in '1'..'9') {
                while (pos < len && s[pos] in '0'..'9') pos++
            } else {
                throw JsonException("Invalid number digit at index $pos")
            }
            var isFloat = false
            if (pos < len && s[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= len || s[pos] !in '0'..'9') {
                    throw JsonException("Invalid fractional number at index $pos")
                }
                while (pos < len && s[pos] in '0'..'9') pos++
            }
            if (pos < len && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < len && (s[pos] == '+' || s[pos] == '-')) pos++
                if (pos >= len || s[pos] !in '0'..'9') {
                    throw JsonException("Invalid exponent in number at index $pos")
                }
                while (pos < len && s[pos] in '0'..'9') pos++
            }
            val token = s.substring(start, pos)
            return if (!isFloat) {
                token.toLongOrNull() ?: token.toDouble()
            } else {
                token.toDouble()
            }
        }
    }
}
