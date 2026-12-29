// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.vfs.VirtualFile
import com.jetbrains.jsonSchema.impl.JsonSchemaVersion
import com.liebreich.dbtstudio.intellij.DiffProdVsLocalCompiledAction
import com.liebreich.dbtstudio.intellij.DiffSourceVsCompiledAction
import com.liebreich.dbtstudio.intellij.DbtStudioProjectService
import com.liebreich.dbtstudio.intellij.DbtStudioRunConfiguration
import com.liebreich.dbtstudio.intellij.DbtStudioRunConfigurationOptions
import com.liebreich.dbtstudio.optional.json.DbtProjectYmlSchemaProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path

class RegressionGuardTest {

    private class FakeVf(
        private val fileName: String,
        private val isDir: Boolean,
        private val parentVf: FakeVf?,
        private val nio: Path,
        private val childrenByName: Map<String, FakeVf> = emptyMap()
    ) : VirtualFile() {
        override fun getName(): String = fileName
        override fun getFileSystem() = throw UnsupportedOperationException()
        override fun getPath(): String = nio.toString()
        override fun isWritable(): Boolean = false
        override fun isDirectory(): Boolean = isDir
        override fun isValid(): Boolean = true
        override fun getParent(): VirtualFile? = parentVf
        override fun getChildren(): Array<VirtualFile> = childrenByName.values.toTypedArray()
        override fun findChild(name: String): VirtualFile? = childrenByName[name]
        override fun toNioPath(): Path = nio
        override fun getOutputStream(requestor: Any?, newModificationStamp: Long, newTimeStamp: Long): OutputStream =
            throw UnsupportedOperationException()
        override fun contentsToByteArray(): ByteArray = ByteArray(0)
        override fun getTimeStamp(): Long = 0L
        override fun getLength(): Long = 0L
        override fun refresh(asynchronous: Boolean, recursive: Boolean, postRunnable: Runnable?) {}
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    }

    @Test
    fun diffActionsExtendDumbAwareAction() {
        assertTrue(DumbAwareAction::class.java.isAssignableFrom(DiffSourceVsCompiledAction::class.java))
        assertTrue(DumbAwareAction::class.java.isAssignableFrom(DiffProdVsLocalCompiledAction::class.java))
    }

    @Test
    fun hasDbtProjectAncestorVfsRespectsProjectBoundaryAndDraft07() {
        val boundary = Path.of("/tmp/repo")
        val strayParent = FakeVf("tmp", true, null, Path.of("/tmp"),
            childrenByName = mapOf("dbt_project.yml" to FakeVf("dbt_project.yml", false, null, Path.of("/tmp/dbt_project.yml"))))
        val nonDbtRepo = FakeVf("repo", true, strayParent, boundary)
        val nonDbtSchema = FakeVf("schema.yml", false, nonDbtRepo, boundary.resolve("schema.yml"))
        assertFalse(
            DbtStudioProjectService.hasDbtProjectAncestorVfs(nonDbtSchema, boundary),
            "Stray dbt_project.yml outside project boundary must not match"
        )

        val dbtRoot = FakeVf("analytics", true, nonDbtRepo, boundary.resolve("analytics"),
            childrenByName = mapOf("dbt_project.yml" to FakeVf("dbt_project.yml", false, null, boundary.resolve("analytics/dbt_project.yml"))))
        val modelsDir = FakeVf("models", true, dbtRoot, boundary.resolve("analytics/models"))
        val dbtSchema = FakeVf("schema.yml", false, modelsDir, boundary.resolve("analytics/models/schema.yml"))
        assertTrue(DbtStudioProjectService.hasDbtProjectAncestorVfs(dbtSchema, boundary))

        assertEquals(JsonSchemaVersion.SCHEMA_7, DbtProjectYmlSchemaProvider.schemaVersion)
    }

    @Test
    fun runConfigurationPersistsExecutableOverrideWithoutTransient() {
        val opts = DbtStudioRunConfigurationOptions()
        opts.executableOverride = "/opt/bin/dbtf"
        assertEquals("/opt/bin/dbtf", opts.executableOverride)

        val cfgSrc = Files.readString(
            Path.of("src/main/kotlin/com/liebreich/dbtstudio/intellij/DbtStudioRunConfiguration.kt"),
            Charsets.UTF_8
        )
        assertFalse(cfgSrc.contains("@Transient"), "explicitExecutable must be persisted in Options, not @Transient")
        assertTrue(cfgSrc.contains("""provideDelegate(this, "executableOverride")"""))
    }

    @Test
    fun staticGuardsForWriteActionEdtOffloadAndProGating() {
        val sqlActivity = Files.readString(
            Path.of("src/main/kotlin/com/liebreich/dbtstudio/optional/sql/DbtStudioSqlDialectActivity.kt"),
            Charsets.UTF_8
        )
        assertTrue(sqlActivity.contains("Files.isDirectory(modelsDir)"))
        assertTrue(sqlActivity.contains("WriteAction.run"))
        assertTrue(sqlActivity.indexOf("Files.isDirectory(modelsDir)") < sqlActivity.indexOf("invokeLater"))

        val twSrc = Files.readString(
            Path.of("src/main/kotlin/com/liebreich/dbtstudio/intellij/DbtStudioToolWindowFactory.kt"),
            Charsets.UTF_8
        )
        assertFalse(twSrc.contains(".parent?.parent"), "Must pass prodArtifactDir directly, not parent.parent")
        assertTrue(twSrc.contains("if (proUnlocked)"))
        assertTrue(twSrc.contains("ensureStateImpactAllowed()"))
        assertTrue(twSrc.contains("ensureSlimCiAllowed()"))
        assertTrue(twSrc.contains("lineageFilterTimer.restart()"))
        assertTrue(twSrc.contains("manifest.sortedNodes"))

        val actionsSrc = Files.readString(
            Path.of("src/main/kotlin/com/liebreich/dbtstudio/intellij/DbtStudioActions.kt"),
            Charsets.UTF_8
        )
        assertFalse(actionsSrc.contains(".parent?.parent"))
        assertTrue(actionsSrc.contains("stripSqlExtension"))
        assertTrue(actionsSrc.contains("isFileInDbtProjectFast"))
        assertFalse(actionsSrc.contains(": AnAction()"))

        val cfgSrc = Files.readString(
            Path.of("src/main/kotlin/com/liebreich/dbtstudio/intellij/DbtStudioConfigurable.kt"),
            Charsets.UTF_8
        )
        assertTrue(cfgSrc.contains("svc.getCachedProjectRoot()"))
        assertTrue(cfgSrc.contains("executeOnPooledThread"))
    }
}
