// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SlimCiBuilderTest {

    @Test
    fun buildsStandardSlimCiCommandForPosixPowerShellAndYaml() {
        val req = SlimCiRequest(
            engine = DbtCliEngine.DBT_CORE,
            subcommand = SlimCiSubcommand.BUILD,
            selector = "state:modified+",
            statePath = "ci/prod state",
            target = "ci",
            defer = true,
            favorState = true,
            indirectSelection = IndirectSelection.CAUTIOUS,
            threads = 8
        )
        val argv = SlimCiBuilder.buildArgv(req)
        assertEquals(
            listOf(
                "dbt", "build", "--select", "state:modified+",
                "--state", "ci/prod state", "--defer", "--favor-state",
                "--target", "ci", "--indirect-selection", "cautious", "--threads", "8"
            ),
            argv
        )
        assertTrue(SlimCiBuilder.format(req, ShellFormat.POSIX).contains("'ci/prod state'"))
        assertTrue(SlimCiBuilder.format(req, ShellFormat.POWERSHELL).contains("'ci/prod state'"))
        assertTrue(SlimCiBuilder.format(req, ShellFormat.GITHUB_ACTIONS_YAML).contains("run: |"))
    }

    @Test
    fun splitsMultiModelSelectAndExcludeIntoSeparateArgvTokens() {
        val req = SlimCiRequest(
            engine = DbtCliEngine.DBT_CORE,
            subcommand = SlimCiSubcommand.BUILD,
            selector = "mart_revenue+   stg_orders+",
            exclude = "tag:deprecated staging_tmp",
            defer = true,
            favorState = true
        )
        val argv = SlimCiBuilder.buildArgv(req)
        assertEquals(
            listOf(
                "dbt", "build",
                "--select", "mart_revenue+", "stg_orders+",
                "--exclude", "tag:deprecated", "staging_tmp",
                "--state", "state",
                "--defer", "--favor-state"
            ),
            argv
        )
        val posix = SlimCiBuilder.format(req, ShellFormat.POSIX)
        assertTrue(posix.contains("--select mart_revenue+ stg_orders+"), "Multi-model selector must not be single-quoted together: $posix")
        assertFalse(posix.contains("'mart_revenue+ stg_orders+'"))
        assertTrue(posix.contains("--exclude tag:deprecated staging_tmp"))
    }

    @Test
    fun preservesQuotedSelectorTokensAndRejectsUnclosedQuotes() {
        val req = SlimCiRequest(
            selector = """"path:models/my marts" stg_orders+""",
            defer = false,
            favorState = false
        )
        val argv = SlimCiBuilder.buildArgv(req)
        assertEquals(listOf("dbt", "build", "--select", "path:models/my marts", "stg_orders+"), argv)
        assertTrue(SlimCiBuilder.format(req, ShellFormat.POSIX).contains("'path:models/my marts' stg_orders+"))

        assertThrows(IllegalArgumentException::class.java) {
            SlimCiBuilder.buildArgv(SlimCiRequest(selector = "'unclosed"))
        }
    }

    @Test
    fun rejectsFlagInjectionTokensStartingWithDash() {
        assertThrows(IllegalArgumentException::class.java) {
            SlimCiBuilder.buildArgv(SlimCiRequest(selector = "mart_revenue --target prod"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SlimCiBuilder.buildArgv(SlimCiRequest(selector = "-rf"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SlimCiBuilder.buildArgv(SlimCiRequest(exclude = "--state /tmp/evil"))
        }
    }

    @Test
    fun quotesPowerShellCommaIntersectionSelectors() {
        val req = SlimCiRequest(
            selector = "tag:nightly,state:modified+",
            defer = true,
            favorState = true
        )
        val ps = SlimCiBuilder.format(req, ShellFormat.POWERSHELL)
        assertTrue(ps.contains("'tag:nightly,state:modified+'"), "PowerShell must single-quote comma intersection selector, got: $ps")
    }

    @Test
    fun supportsDbtFusionBinaryAndEscapesShellInjectionPayloads() {
        val malicious = "state:modified+;\$(id);'pwned';`whoami`"
        val req = SlimCiRequest(
            engine = DbtCliEngine.DBT_FUSION,
            subcommand = SlimCiSubcommand.COMPILE,
            selector = "\"$malicious\"",
            defer = false,
            favorState = false
        )
        val posix = SlimCiBuilder.format(req, ShellFormat.POSIX)
        assertTrue(posix.startsWith("dbtf compile --select '"))
        assertTrue(posix.contains("'\"'\"'pwned'\"'\"'"))

        val ps = SlimCiBuilder.format(req, ShellFormat.POWERSHELL)
        assertTrue(ps.startsWith("dbtf compile --select '"))
        assertTrue(ps.contains("''pwned''"))
    }

    @Test
    fun rejectsNewlinesNulBytesAndInvalidThreads() {
        assertThrows(IllegalArgumentException::class.java) {
            SlimCiBuilder.buildArgv(SlimCiRequest(selector = "state:modified+\nwhoami"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SlimCiBuilder.buildArgv(SlimCiRequest(target = "ci\u0000prod"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SlimCiBuilder.buildArgv(SlimCiRequest(threads = 0))
        }
    }
}
