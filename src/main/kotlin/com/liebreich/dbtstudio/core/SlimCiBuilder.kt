// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

enum class DbtCliEngine(val binary: String, val label: String) {
    DBT_CORE("dbt", "dbt-core (dbt)"),
    DBT_FUSION("dbtf", "dbt-fusion (dbtf)")
}

enum class SlimCiSubcommand(val wire: String) {
    BUILD("build"),
    RUN("run"),
    TEST("test"),
    COMPILE("compile"),
    LIST("ls")
}

enum class ShellFormat(val label: String) {
    POSIX("POSIX (bash / zsh)"),
    POWERSHELL("PowerShell"),
    GITHUB_ACTIONS_YAML("GitHub Actions YAML")
}

enum class IndirectSelection(val wire: String) {
    DEFAULT(""),
    EAGER("eager"),
    CAUTIOUS("cautious"),
    BUILDABLE("buildable"),
    EMPTY("empty")
}

data class SlimCiRequest(
    val engine: DbtCliEngine = DbtCliEngine.DBT_CORE,
    val subcommand: SlimCiSubcommand = SlimCiSubcommand.BUILD,
    val selector: String = "state:modified+",
    val exclude: String = "",
    val statePath: String = "state",
    val target: String = "",
    val defer: Boolean = true,
    val favorState: Boolean = true,
    val fullRefresh: Boolean = false,
    val failFast: Boolean = false,
    val warnError: Boolean = false,
    val indirectSelection: IndirectSelection = IndirectSelection.DEFAULT,
    val threads: Int? = null
) {
    val requiresState: Boolean
        get() = defer || favorState ||
            SlimCiBuilder.safeContainsStateToken(selector) ||
            SlimCiBuilder.safeContainsStateToken(exclude)
}

/**
 * Deterministic Slim-CI command builder producing both safe argv lists (zero shell injection)
 * and properly quoted POSIX / PowerShell / GitHub Actions YAML snippets.
 */
object SlimCiBuilder {

    val PRESET_SELECTORS: List<String> = listOf(
        "state:modified+",
        "state:modified",
        "state:modified+1",
        "state:new+",
        "state:modified.body+",
        "state:modified.configs+"
    )

    fun validateSingleLineArg(value: String, fieldName: String): String {
        if (value.indexOf('\u0000') >= 0 || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw IllegalArgumentException("$fieldName must not contain NUL or newline characters")
        }
        return value.trim()
    }

    fun tokenizeSelectors(value: String, fieldName: String): List<String> {
        val cleaned = validateSingleLineArg(value, fieldName)
        if (cleaned.isEmpty()) return emptyList()
        val tokens = ArrayList<String>()
        val cur = StringBuilder()
        var inQuote: Char? = null
        var hasContent = false
        var i = 0
        while (i < cleaned.length) {
            val c = cleaned[i]
            when {
                inQuote != null -> {
                    if (c == inQuote) {
                        inQuote = null
                    } else {
                        cur.append(c)
                        hasContent = true
                    }
                }
                c == '\'' || c == '"' -> {
                    inQuote = c
                    hasContent = true
                }
                c.isWhitespace() -> {
                    if (hasContent) {
                        tokens.add(cur.toString())
                        cur.setLength(0)
                        hasContent = false
                    }
                }
                else -> {
                    cur.append(c)
                    hasContent = true
                }
            }
            i++
        }
        if (inQuote != null) {
            throw IllegalArgumentException("$fieldName contains an unclosed quote")
        }
        if (hasContent) {
            tokens.add(cur.toString())
        }
        for (tok in tokens) {
            if (tok.isEmpty()) {
                throw IllegalArgumentException("$fieldName must not contain empty selector tokens")
            }
            if (tok.startsWith("-")) {
                throw IllegalArgumentException("$fieldName token '$tok' must not start with '-'")
            }
        }
        return tokens
    }

    fun buildArgv(request: SlimCiRequest, executableOverride: String? = null): List<String> {
        val bin = executableOverride?.takeIf { it.isNotBlank() }
            ?.let { validateSingleLineArg(it, "executable") }
            ?: request.engine.binary
        val selectorTokens = tokenizeSelectors(request.selector, "selector")
        val excludeTokens = tokenizeSelectors(request.exclude, "exclude")
        val statePath = validateSingleLineArg(request.statePath, "statePath")
        val target = validateSingleLineArg(request.target, "target")

        if (request.threads != null && request.threads !in 1..256) {
            throw IllegalArgumentException("threads must be between 1 and 256")
        }

        val args = ArrayList<String>()
        args.add(bin)
        args.add(request.subcommand.wire)

        if (selectorTokens.isNotEmpty()) {
            args.add("--select")
            args.addAll(selectorTokens)
        }
        if (excludeTokens.isNotEmpty()) {
            args.add("--exclude")
            args.addAll(excludeTokens)
        }
        if (request.requiresState && statePath.isNotEmpty()) {
            args.add("--state")
            args.add(statePath)
        }
        if (request.defer) {
            args.add("--defer")
        }
        if (request.favorState) {
            args.add("--favor-state")
        }
        if (target.isNotEmpty()) {
            args.add("--target")
            args.add(target)
        }
        if (request.indirectSelection != IndirectSelection.DEFAULT) {
            args.add("--indirect-selection")
            args.add(request.indirectSelection.wire)
        }
        if (request.threads != null) {
            args.add("--threads")
            args.add(request.threads.toString())
        }
        if (request.fullRefresh) {
            args.add("--full-refresh")
        }
        if (request.failFast) {
            args.add("--fail-fast")
        }
        if (request.warnError) {
            args.add("--warn-error")
        }
        return args
    }

    fun format(request: SlimCiRequest, format: ShellFormat, executableOverride: String? = null): String {
        val argv = buildArgv(request, executableOverride)
        return when (format) {
            ShellFormat.POSIX -> argv.joinToString(" ") { quotePosix(it) }
            ShellFormat.POWERSHELL -> {
                val rendered = argv.mapIndexed { idx, tok ->
                    if (idx == 0 && needsPowerShellCallOperator(tok)) "& ${quotePowerShell(tok)}"
                    else quotePowerShell(tok)
                }
                rendered.joinToString(" ")
            }
            ShellFormat.GITHUB_ACTIONS_YAML -> {
                val posixCmd = argv.joinToString(" ") { quotePosix(it) }
                buildString {
                    appendLine("- name: dbt Slim CI (${request.subcommand.wire})")
                    appendLine("  run: |")
                    appendLine("    $posixCmd")
                }.trimEnd()
            }
        }
    }

    fun quotePosix(token: String): String {
        if (token.isEmpty()) return "''"
        if (token.all { it.isLetterOrDigit() || it in "._-/:+,=" }) {
            return token
        }
        return "'" + token.replace("'", "'\"'\"'") + "'"
    }

    internal fun safeContainsStateToken(raw: String): Boolean =
        try {
            tokenizeSelectors(raw, "selector").any { it.contains("state:") }
        } catch (_: IllegalArgumentException) {
            raw.contains("state:")
        }

    fun quotePowerShell(token: String): String {
        if (token.isEmpty()) return "''"
        // Comma (,) is PowerShell's array operator and MUST be quoted so dbt intersection selectors stay intact.
        if (token.all { it.isLetterOrDigit() || it in "._-/:+=" }) {
            return token
        }
        return "'" + token.replace("'", "''") + "'"
    }

    private fun needsPowerShellCallOperator(token: String): Boolean =
        token.any { it.isWhitespace() || it in "()[]&|;,'`$" }
}
