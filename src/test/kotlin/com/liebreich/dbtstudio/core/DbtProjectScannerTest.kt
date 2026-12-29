// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class DbtProjectScannerTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun discoversMonorepoRootsAndIgnoresVendorDirs() {
        val svcA = tempDir.resolve("analytics/warehouse")
        val pkgIgnored = tempDir.resolve("dbt_packages/fake_pkg")
        val venvIgnored = tempDir.resolve(".venv/lib/fake")
        Files.createDirectories(svcA.resolve("target"))
        Files.createDirectories(pkgIgnored)
        Files.createDirectories(venvIgnored)
        Files.writeString(svcA.resolve("dbt_project.yml"), "name: warehouse\n")
        Files.writeString(svcA.resolve("target/manifest.json"), "{}")
        Files.writeString(pkgIgnored.resolve("dbt_project.yml"), "name: ignored\n")
        Files.writeString(venvIgnored.resolve("dbt_project.yml"), "name: ignored\n")

        val roots = DbtProjectScanner.discoverProjectRoots(tempDir)
        assertEquals(listOf(svcA.toAbsolutePath().normalize()), roots)
        assertNotNull(DbtProjectScanner.findLocalManifest(svcA))
    }

    @Test
    fun locatesDbtExecutableInLocalVenv() {
        val binDir = tempDir.resolve(".venv/bin")
        Files.createDirectories(binDir)
        val fakeDbt = binDir.resolve("dbt")
        Files.writeString(fakeDbt, "#!/bin/sh\necho ok\n")
        fakeDbt.toFile().setExecutable(true)

        val found = DbtProjectScanner.guessDbtExecutable(tempDir, isWindows = false, pathEnv = "", userHome = "")
        assertEquals(fakeDbt.toAbsolutePath().normalize().toString(), found)
    }

    @Test
    fun discoversDbtfInLocalBinAndRespectsStrictEngine() {
        val fakeHome = tempDir.resolve("home")
        val localBin = fakeHome.resolve(".local/bin")
        val venvBin = tempDir.resolve(".venv/bin")
        Files.createDirectories(localBin)
        Files.createDirectories(venvBin)
        val fakeDbt = venvBin.resolve("dbt")
        val fakeDbtf = localBin.resolve("dbtf")
        Files.writeString(fakeDbt, "#!/bin/sh\n")
        Files.writeString(fakeDbtf, "#!/bin/sh\n")
        fakeDbt.toFile().setExecutable(true)
        fakeDbtf.toFile().setExecutable(true)

        val foundFusion = DbtProjectScanner.guessDbtExecutable(
            tempDir,
            preferredEngine = DbtCliEngine.DBT_FUSION,
            strictEngine = true,
            isWindows = false,
            pathEnv = "",
            userHome = fakeHome.toString()
        )
        assertEquals(fakeDbtf.toAbsolutePath().normalize().toString(), foundFusion)

        val emptyHome = tempDir.resolve("empty_home")
        Files.createDirectories(emptyHome)
        assertNull(
            DbtProjectScanner.guessDbtExecutable(
                tempDir,
                preferredEngine = DbtCliEngine.DBT_FUSION,
                strictEngine = true,
                isWindows = false,
                pathEnv = "",
                userHome = emptyHome.toString()
            ),
            "Strict dbt-fusion lookup must not silently fall back to dbt"
        )
    }

    @Test
    fun discoversWindowsCmdAndBatShims() {
        val scriptsDir = tempDir.resolve(".venv/Scripts")
        Files.createDirectories(scriptsDir)
        val dbtCmd = scriptsDir.resolve("dbt.cmd")
        val dbtfBat = scriptsDir.resolve("dbtf.bat")
        Files.writeString(dbtCmd, "@echo off\n")
        Files.writeString(dbtfBat, "@echo off\n")

        assertEquals(
            dbtCmd.toAbsolutePath().normalize().toString(),
            DbtProjectScanner.guessDbtExecutable(
                tempDir, preferredEngine = DbtCliEngine.DBT_CORE, strictEngine = true,
                isWindows = true, pathEnv = "", userHome = ""
            )
        )
        assertEquals(
            dbtfBat.toAbsolutePath().normalize().toString(),
            DbtProjectScanner.guessDbtExecutable(
                tempDir, preferredEngine = DbtCliEngine.DBT_FUSION, strictEngine = true,
                isWindows = true, pathEnv = "", userHome = ""
            )
        )
    }

    @Test
    fun pathOfOrNullHandlesMalformedAndNulPathsSafely() {
        assertNull(DbtProjectScanner.pathOfOrNull(null))
        assertNull(DbtProjectScanner.pathOfOrNull("   "))
        assertNull(DbtProjectScanner.pathOfOrNull("models/bad\u0000.sql"))
        assertNotNull(DbtProjectScanner.pathOfOrNull("models/orders.sql"))
    }

    @Test
    fun stripSqlExtensionIsCaseInsensitive() {
        assertEquals("ORDERS", DbtProjectScanner.stripSqlExtension("ORDERS.SQL"))
        assertEquals("orders", DbtProjectScanner.stripSqlExtension("orders.sql"))
        assertEquals("notes.txt", DbtProjectScanner.stripSqlExtension("notes.txt"))
    }
}
