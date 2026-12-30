// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.intellij;

import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import org.jetbrains.annotations.NotNull;

/**
 * Pure Java ToolWindowFactory wrapper so Kotlin 2.2+ JvmDefaultMode.ENABLE does not emit
 * synthetic default-interface bridge overrides flagged by IntelliJ Plugin Verifier (MP-7604).
 */
public final class DbtStudioToolWindowFactory implements ToolWindowFactory, DumbAware {
    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        DbtStudioToolWindowSupport.attach(project, toolWindow);
    }
}
