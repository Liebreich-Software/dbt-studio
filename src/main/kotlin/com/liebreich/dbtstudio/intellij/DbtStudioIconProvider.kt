// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.intellij

import com.intellij.ide.IconProvider
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiElement
import com.liebreich.dbtstudio.core.DbtProjectScanner
import javax.swing.Icon

class DbtStudioIconProvider : IconProvider() {
    override fun getIcon(element: PsiElement, flags: Int): Icon? {
        if (element is PsiDirectory) {
            val dir = element.virtualFile
            if (dir.isDirectory && dir.findChild(DbtProjectScanner.DBT_PROJECT_FILE) != null) {
                return DbtStudioIcons.Plugin
            }
        }
        return null
    }
}
