// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class ZeroEgressSecurityTest {

    private val forbiddenPatterns = listOf(
        Regex("""java\.net\.(HttpURLConnection|URLConnection|Socket|URL\b)"""),
        Regex("""java\.net\.http\.HttpClient"""),
        Regex("""okhttp3|io\.ktor\.client|org\.apache\.http"""),
        Regex("""com\.intellij\.internal\.statistic"""),
        Regex("""Runtime\.getRuntime\(\)\.exec"""),
        Regex("""\bProcessBuilder\s*\(\s*["'](sh|bash|cmd|powershell)"""),
        Regex("""org\.jetbrains\.dbt""")
    )

    private fun findViolations(source: String): List<String> =
        forbiddenPatterns.filter { it.containsMatchIn(source) }.map { it.pattern }

    @Test
    fun redTestDetectsSyntheticForbiddenSnippet() {
        val bad = """val c = java.net.http.HttpClient.newHttpClient(); Runtime.getRuntime().exec("sh")"""
        val hits = findViolations(bad)
        assertTrue(hits.size >= 2, "Expected security guard to catch synthetic egress/exec!")
    }

    @Test
    fun productionSourcesHaveZeroEgressZeroTelemetryAndNoIdCollision() {
        val mainDir = Path.of("src/main")
        assertTrue(Files.isDirectory(mainDir), "Expected src/main directory")
        val files = Files.walk(mainDir).use { stream ->
            stream.filter { Files.isRegularFile(it) }
                .filter { p ->
                    val name = p.fileName.toString()
                    name.endsWith(".kt") || name.endsWith(".java") || name.endsWith(".xml")
                }
                .toList()
        }
        assertTrue(files.isNotEmpty())
        for (f in files) {
            val content = Files.readString(f, Charsets.UTF_8)
            val hits = findViolations(content)
            assertFalse(hits.isNotEmpty(), "Forbidden pattern(s) $hits found in $f")
        }
    }

    @Test
    fun noHardcodedUsdPricesOrObsoleteRegisterMenuInProductionSources() {
        val mainDir = Path.of("src/main")
        val forbiddenCopy = listOf(
            Regex("""\$\s*129"""),
            Regex("""\$\s*49\b"""),
            Regex("""Help\s*->\s*Register\.\.\.""")
        )
        val files = Files.walk(mainDir).use { stream ->
            stream.filter { Files.isRegularFile(it) }
                .filter { p ->
                    val name = p.fileName.toString()
                    name.endsWith(".kt") || name.endsWith(".properties") || name.endsWith(".xml")
                }
                .toList()
        }
        for (f in files) {
            val content = Files.readString(f, Charsets.UTF_8)
            for (pat in forbiddenCopy) {
                assertFalse(pat.containsMatchIn(content), "Forbidden copy '${pat.pattern}' found in $f")
            }
        }
    }

    @Test
    fun pluginXmlAndIconsMeetMarketplaceAndSizeSpecs() {
        val gradleProps = Files.readString(Path.of("gradle.properties"), Charsets.UTF_8)
        assertTrue(gradleProps.contains("pluginSinceBuild=242"), "Expected pluginSinceBuild=242")

        val pluginXml = Files.readString(Path.of("src/main/resources/META-INF/plugin.xml"), Charsets.UTF_8)
        assertTrue(pluginXml.contains("""<iconMapper mappingFile="DbtStudioIconMappings.json"/>"""))
        assertTrue(pluginXml.contains("""icon="/icons/dbtStudioToolWindow.svg""""))
        assertTrue(pluginXml.contains("2024.2"), "Expected 2024.2 compatibility declaration")
        assertTrue(pluginXml.contains("""since-build="242""""), "Expected since-build=\"242\" declaration")

        val startupKt = Files.readString(
            Path.of("src/main/kotlin/com/liebreich/dbtstudio/intellij/DbtStudioProjectActivity.kt"),
            Charsets.UTF_8
        )
        assertFalse(startupKt.contains("createNotification"), "Startup activity must not emit welcome balloon popup")

        val twIcon = Files.readString(Path.of("src/main/resources/icons/dbtStudioToolWindow.svg"), Charsets.UTF_8)
        val twIconDark = Files.readString(Path.of("src/main/resources/icons/dbtStudioToolWindow_dark.svg"), Charsets.UTF_8)
        val expuiIcon = Files.readString(Path.of("src/main/resources/icons/expui/dbtStudioToolWindow.svg"), Charsets.UTF_8)
        val expuiIconDark = Files.readString(Path.of("src/main/resources/icons/expui/dbtStudioToolWindow_dark.svg"), Charsets.UTF_8)
        assertTrue(twIcon.contains("""width="13" height="13"""") && twIcon.contains("""viewBox="0 0 13 13""""))
        assertTrue(twIconDark.contains("""width="13" height="13"""") && twIconDark.contains("""viewBox="0 0 13 13""""))
        assertTrue(expuiIcon.contains("""width="20" height="20"""") && expuiIcon.contains("""viewBox="0 0 20 20""""))
        assertTrue(expuiIconDark.contains("""width="20" height="20"""") && expuiIconDark.contains("""viewBox="0 0 20 20""""))

        val mappings = MiniJson.parseObject(
            Files.readString(Path.of("src/main/resources/DbtStudioIconMappings.json"), Charsets.UTF_8)
        )
        assertTrue(mappings.containsKey("icons"))
    }
}
