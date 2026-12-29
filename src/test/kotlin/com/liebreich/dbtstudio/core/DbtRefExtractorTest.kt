// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DbtRefExtractorTest {

    @Test
    fun extractsOneArgTwoArgRefAndSource() {
        val sql = """
            select *
            from {{ ref('stg_orders') }}
            join {{ ref("core_pkg", "dim_users") }}
            join {{ source('raw', 'payments') }}
        """.trimIndent()

        val firstOffset = sql.indexOf("stg_orders")
        assertEquals(DbtReference.ModelRef(null, "stg_orders"), DbtRefExtractor.extractAtOffset(sql, firstOffset))

        val secondOffset = sql.indexOf("dim_users")
        assertEquals(DbtReference.ModelRef("core_pkg", "dim_users"), DbtRefExtractor.extractAtOffset(sql, secondOffset))

        val sourceOffset = sql.indexOf("payments")
        assertEquals(DbtReference.SourceRef("raw", "payments"), DbtRefExtractor.extractAtOffset(sql, sourceOffset))

        assertNull(DbtRefExtractor.extractAtOffset(sql, 0))
        assertEquals(3, DbtRefExtractor.extractAll(sql).size)
    }
}
