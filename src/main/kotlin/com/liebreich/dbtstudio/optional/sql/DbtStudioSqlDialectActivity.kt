// Copyright 2000-2026 JetBrains s.r.o. and contributors.
// Modifications Copyright 2026 Liebreich Software.
// Licensed under the Apache License, Version 2.0 (adapted from JetBrains/intellij-obsolete-plugins/dbt).
package com.liebreich.dbtstudio.optional.sql

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.sql.dialects.SqlDialectMappings
import com.intellij.sql.dialects.generic.GenericDialect
import com.liebreich.dbtstudio.intellij.DbtStudioProjectService
import java.nio.file.Files

/**
 * Optional DatabaseTools/DataGrip enhancement: maps dbt models/ directory to Generic SQL dialect
 * only if no user dialect mapping is configured yet.
 */
class DbtStudioSqlDialectActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (project.isDisposed) return
        val root = DbtStudioProjectService.getInstance(project).resolveProjectRoot() ?: return
        val modelsDir = root.resolve("models")
        if (!Files.isDirectory(modelsDir)) return
        val vf = LocalFileSystem.getInstance().findFileByNioFile(modelsDir) ?: return
        if (!vf.isValid) return

        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed || !vf.isValid) return@invokeLater
            val mappings = SqlDialectMappings.getInstance(project)
            if (mappings.mappings[vf] == null) {
                WriteAction.run<RuntimeException> {
                    mappings.setMapping(vf, GenericDialect.INSTANCE)
                }
            }
        }
    }
}
