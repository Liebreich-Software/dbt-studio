// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.intellij

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.liebreich.dbtstudio.core.LicensePolicy
import javax.swing.JButton
import javax.swing.JComponent

class DbtStudioConfigurable(private val project: Project) : SearchableConfigurable {

    private var projectRootField: TextFieldWithBrowseButton? = null
    private var executableField: TextFieldWithBrowseButton? = null
    private var localManifestField: TextFieldWithBrowseButton? = null
    private var prodStateField: TextFieldWithBrowseButton? = null
    private var defaultTargetField: JBTextField? = null
    private var preferFusionCheck: JBCheckBox? = null
    private var detectedLabel: JBLabel? = null

    override fun getId(): String = "com.liebreich.dbtstudio.settings"
    override fun getDisplayName(): String = DbtStudioBundle.message("dbt.studio.display.name")

    override fun createComponent(): JComponent {
        val svc = DbtStudioProjectService.getInstance(project)
        val rootField = TextFieldWithBrowseButton().also {
            it.attachChooser(this@DbtStudioConfigurable.project, "Select dbt Project Root", FileChooserDescriptorFactory.createSingleFolderDescriptor())
        }
        val execField = TextFieldWithBrowseButton().also {
            it.attachChooser(this@DbtStudioConfigurable.project, "Select dbt or dbtf Executable", FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor())
        }
        val localManifest = TextFieldWithBrowseButton().also {
            it.attachChooser(this@DbtStudioConfigurable.project, "Select Local target/manifest.json", FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor())
        }
        val prodState = TextFieldWithBrowseButton().also {
            it.attachChooser(this@DbtStudioConfigurable.project, "Select Production state/ Directory or manifest.json", FileChooserDescriptorFactory.createSingleFileOrFolderDescriptor())
        }
        val target = JBTextField()
        val fusion = JBCheckBox("Prefer dbt-fusion (dbtf) when executable override is blank")
        val detectedLbl = JBLabel(
            svc.getCachedProjectRoot()?.toString()
                ?: if (svc.hasCachedRootScan()) "(none detected automatically)" else "Detecting..."
        )

        projectRootField = rootField
        executableField = execField
        localManifestField = localManifest
        prodStateField = prodState
        defaultTargetField = target
        preferFusionCheck = fusion
        detectedLabel = detectedLbl

        reset()

        if (!svc.hasCachedRootScan() || svc.getCachedProjectRoot() == null) {
            ApplicationManager.getApplication().executeOnPooledThread {
                if (project.isDisposed) return@executeOnPooledThread
                val resolved = svc.resolveProjectRoot()?.toString() ?: "(none detected automatically)"
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed && detectedLabel === detectedLbl) {
                        detectedLbl.text = resolved
                    }
                }
            }
        }

        val licState = DbtStudioLicenseGuard.inspectState()
        val licLabel = JBLabel("License (${LicensePolicy.PRODUCT_CODE}): $licState — Free features always unlocked.")
        val licenseBtn = JButton(DbtStudioLicenseGuard.ACTIVATION_CTA_TEXT).apply {
            addActionListener { DbtStudioLicenseGuard.openLicenseDialog(project) }
        }

        return FormBuilder.createFormBuilder()
            .addLabeledComponent("Detected project root:", detectedLbl)
            .addLabeledComponent("Project root override:", rootField)
            .addLabeledComponent("dbt / dbtf executable:", execField)
            .addComponent(fusion)
            .addLabeledComponent("Local manifest.json override:", localManifest)
            .addLabeledComponent("Prod state/ path or manifest.json:", prodState)
            .addLabeledComponent("Default --target:", target)
            .addSeparator()
            .addComponent(licLabel)
            .addComponent(licenseBtn)
            .addComponentFillVertically(JBLabel(""), 0)
            .panel
    }

    override fun isModified(): Boolean {
        val s = DbtStudioProjectService.getInstance(project).state
        return (projectRootField?.text ?: "") != s.projectRootOverride ||
            (executableField?.text ?: "") != s.dbtExecutableOverride ||
            (localManifestField?.text ?: "") != s.localManifestOverride ||
            (prodStateField?.text ?: "") != s.prodStatePath ||
            (defaultTargetField?.text ?: "") != s.defaultTarget ||
            (preferFusionCheck?.isSelected ?: false) != s.preferDbtFusion
    }

    override fun apply() {
        val svc = DbtStudioProjectService.getInstance(project)
        val s = svc.state
        s.projectRootOverride = projectRootField?.text?.trim().orEmpty()
        s.dbtExecutableOverride = executableField?.text?.trim().orEmpty()
        s.localManifestOverride = localManifestField?.text?.trim().orEmpty()
        s.prodStatePath = prodStateField?.text?.trim().orEmpty()
        s.defaultTarget = defaultTargetField?.text?.trim().orEmpty()
        s.preferDbtFusion = preferFusionCheck?.isSelected ?: false
        svc.clearCache()
        val lbl = detectedLabel
        if (lbl != null) {
            ApplicationManager.getApplication().executeOnPooledThread {
                if (project.isDisposed) return@executeOnPooledThread
                val resolved = svc.resolveProjectRoot(forceRefresh = true)?.toString() ?: "(none detected automatically)"
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed && detectedLabel === lbl) {
                        lbl.text = resolved
                    }
                }
            }
        }
    }

    override fun reset() {
        val s = DbtStudioProjectService.getInstance(project).state
        projectRootField?.text = s.projectRootOverride
        executableField?.text = s.dbtExecutableOverride
        localManifestField?.text = s.localManifestOverride
        prodStateField?.text = s.prodStatePath
        defaultTargetField?.text = s.defaultTarget
        preferFusionCheck?.isSelected = s.preferDbtFusion
    }

    override fun disposeUIResources() {
        projectRootField = null
        executableField = null
        localManifestField = null
        prodStateField = null
        defaultTargetField = null
        preferFusionCheck = null
        detectedLabel = null
    }

    private fun TextFieldWithBrowseButton.attachChooser(
        project: Project,
        title: String,
        descriptor: FileChooserDescriptor
    ) {
        val configured = descriptor.withTitle(title)
        addActionListener {
            val picked = FileChooser.chooseFile(configured, project, null) ?: return@addActionListener
            text = picked.path
        }
    }
}
