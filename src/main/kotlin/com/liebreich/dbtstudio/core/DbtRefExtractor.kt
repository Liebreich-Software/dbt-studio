// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

sealed interface DbtReference {
    data class ModelRef(val packageName: String?, val modelName: String) : DbtReference
    data class SourceRef(val sourceName: String, val tableName: String) : DbtReference
}

/**
 * Extracts dbt Jinja ref('model'), ref('pkg', 'model'), and source('src', 'table')
 * references at a given caret offset without requiring DataGrip or Jinja plugin dependencies.
 */
object DbtRefExtractor {

    private val REF_REGEX = Regex(
        """\bref\s*\(\s*(['"])([A-Za-z0-9_.\-]+)\1(?:\s*,\s*(['"])([A-Za-z0-9_.\-]+)\3)?\s*(?:,\s*v\s*=\s*\d+)?\s*\)"""
    )
    private val SOURCE_REGEX = Regex(
        """\bsource\s*\(\s*(['"])([A-Za-z0-9_.\-]+)\1\s*,\s*(['"])([A-Za-z0-9_.\-]+)\3\s*\)"""
    )

    fun extractAtOffset(text: String, offset: Int): DbtReference? {
        if (text.isEmpty() || offset < 0 || offset > text.length) return null

        for (m in REF_REGEX.findAll(text)) {
            if (offset in m.range.first..(m.range.last + 1)) {
                val first = m.groupValues[2]
                val second = m.groupValues[4]
                return if (second.isNotEmpty()) {
                    DbtReference.ModelRef(packageName = first, modelName = second)
                } else {
                    DbtReference.ModelRef(packageName = null, modelName = first)
                }
            }
        }
        for (m in SOURCE_REGEX.findAll(text)) {
            if (offset in m.range.first..(m.range.last + 1)) {
                return DbtReference.SourceRef(
                    sourceName = m.groupValues[2],
                    tableName = m.groupValues[4]
                )
            }
        }
        return null
    }

    fun extractAll(text: String): List<DbtReference> {
        val out = ArrayList<DbtReference>()
        for (m in REF_REGEX.findAll(text)) {
            val first = m.groupValues[2]
            val second = m.groupValues[4]
            out.add(
                if (second.isNotEmpty()) DbtReference.ModelRef(first, second)
                else DbtReference.ModelRef(null, first)
            )
        }
        for (m in SOURCE_REGEX.findAll(text)) {
            out.add(DbtReference.SourceRef(m.groupValues[2], m.groupValues[4]))
        }
        return out
    }
}
