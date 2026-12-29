// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.intellij

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

class DbtStudioProjectActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (project.isDisposed) return
        val svc = DbtStudioProjectService.getInstance(project)
        val root = svc.resolveProjectRoot() ?: return

        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater
            DbtStudioRunConfigurationFactory.ensureStarterConfigurations(project)
            if (!svc.state.welcomeShown) {
                svc.state.welcomeShown = true
                NotificationGroupManager.getInstance()
                    .getNotificationGroup("dbt Studio")
                    .createNotification(
                        "dbt Studio detected ${root.fileName ?: "dbt project"}",
                        "Open the dbt Studio tool window to browse manifest lineage, run dbt/dbtf commands, analyze state impact, and diff compiled SQL — 100% locally.",
                        NotificationType.INFORMATION
                    )
                    .notify(project)
            }
        }
    }
}
