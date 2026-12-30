// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.intellij

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

class DbtStudioProjectActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (project.isDisposed) return
        val svc = DbtStudioProjectService.getInstance(project)
        svc.resolveProjectRoot() ?: return

        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater
            DbtStudioRunConfigurationFactory.ensureStarterConfigurations(project)
        }
    }
}
