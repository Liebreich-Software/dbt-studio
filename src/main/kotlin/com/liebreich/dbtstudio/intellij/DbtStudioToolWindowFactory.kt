// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.intellij

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.liebreich.dbtstudio.core.CompiledSqlLocator
import com.liebreich.dbtstudio.core.DbtCliEngine
import com.liebreich.dbtstudio.core.DbtManifest
import com.liebreich.dbtstudio.core.DbtProjectScanner
import com.liebreich.dbtstudio.core.DbtResourceType
import com.liebreich.dbtstudio.core.ImpactItem
import com.liebreich.dbtstudio.core.ImpactKind
import com.liebreich.dbtstudio.core.ImpactReport
import com.liebreich.dbtstudio.core.IndirectSelection
import com.liebreich.dbtstudio.core.LicensePolicy
import com.liebreich.dbtstudio.core.ManifestImpactAnalyzer
import com.liebreich.dbtstudio.core.ShellFormat
import com.liebreich.dbtstudio.core.SlimCiBuilder
import com.liebreich.dbtstudio.core.SlimCiRequest
import com.liebreich.dbtstudio.core.SlimCiSubcommand
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.FlowLayout
import java.awt.Font
import java.awt.datatransfer.StringSelection
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.ListSelectionModel
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.table.AbstractTableModel

class DbtStudioToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val view = DbtStudioToolWindowPanel(project)
        val content = ContentFactory.getInstance().createContent(view.root, "", false)
        content.setDisposer(view)
        toolWindow.contentManager.addContent(content)
    }
}

private class DbtStudioToolWindowPanel(private val project: Project) : Disposable {

    val root: JComponent = JBPanel<JBPanel<*>>(BorderLayout())
    private val tabs = JBTabbedPane()
    private val svc = DbtStudioProjectService.getInstance(project)

    @Volatile
    private var disposed = false

    @Volatile
    private var currentLocalManifest: DbtManifest? = null

    @Volatile
    private var currentProdManifest: DbtManifest? = null

    @Volatile
    private var currentProjectRoot: Path? = null

    @Volatile
    private var currentActiveRelPath: String? = null

    @Volatile
    private var currentImpactReport: ImpactReport? = null

    private val initialScanStarted = AtomicBoolean(false)
    private val lineageGeneration = AtomicLong(0L)
    private val lineageFilterTimer = Timer(120) { rebuildLineageTableAsync() }.apply {
        isRepeats = false
    }

    // Tab 1: Lineage (FREE)
    private val lineageStatusLabel = JBLabel("Loading manifest...")
    private val lineageFilterField = JBTextField(20)
    private val lineageModel = LineageTableModel()
    private val lineageTable = JBTable(lineageModel)

    // Tab 2: State Impact View (PRO)
    private val impactCardLayout = CardLayout()
    private val impactCardPanel = JBPanel<JBPanel<*>>(impactCardLayout)
    private val impactSummaryLabel = JBLabel("Configure a production state/manifest.json path and click Analyze.")
    private val impactFilterCombo = ComboBox(arrayOf("All Impacted", "Direct Changes Only", "Exposures Only", "Models & Snapshots", "Tests Only"))
    private val impactModel = ImpactTableModel()
    private val impactTable = JBTable(impactModel)

    // Tab 3: Slim-CI Builder (PRO)
    private val slimCardLayout = CardLayout()
    private val slimCardPanel = JBPanel<JBPanel<*>>(slimCardLayout)
    private val engineCombo = ComboBox(DbtCliEngine.entries.toTypedArray())
    private val subcmdCombo = ComboBox(SlimCiSubcommand.entries.toTypedArray())
    private val selectorField = JBTextField("state:modified+", 24)
    private val excludeField = JBTextField("", 18)
    private val statePathField = JBTextField("state", 18)
    private val targetField = JBTextField("", 12)
    private val threadsField = JBTextField("", 4)
    private val indirectCombo = ComboBox(IndirectSelection.entries.toTypedArray())
    private val formatCombo = ComboBox(ShellFormat.entries.toTypedArray())
    private val deferCheck = JBCheckBox("--defer", true)
    private val favorStateCheck = JBCheckBox("--favor-state", true)
    private val fullRefreshCheck = JBCheckBox("--full-refresh", false)
    private val failFastCheck = JBCheckBox("--fail-fast", false)
    private val warnErrorCheck = JBCheckBox("--warn-error", false)
    private val slimPreviewArea = JBTextArea(5, 60)
    private val slimStatusLabel = JBLabel(" ")

    // Tab 4: Compiled-SQL Diff (PRO)
    private val diffCardLayout = CardLayout()
    private val diffCardPanel = JBPanel<JBPanel<*>>(diffCardLayout)
    private val diffStatusLabel = JBLabel("Select an active .sql model or click Refresh.")
    private val diffPreviewArea = JBTextArea(12, 80)

    init {
        tabs.addTab("Lineage (Free)", buildLineageTab())
        tabs.addTab("State Impact (Pro)", buildImpactTab())
        tabs.addTab("Slim-CI Builder (Pro)", buildSlimCiTab())
        tabs.addTab("Compiled Diff (Pro)", buildDiffTab())
        root.add(tabs, BorderLayout.CENTER)

        val connection = project.messageBus.connect(this)
        connection.subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
            override fun selectionChanged(event: FileEditorManagerEvent) {
                if (disposed || project.isDisposed) return
                onActiveFileChanged(event.newFile)
            }
        })

        tabs.addChangeListener { refreshLicenseGates() }
        refreshLicenseGates()
        updateSlimPreview()
        reloadAllAsync(forceRefresh = false)
        onActiveFileChanged(FileEditorManager.getInstance(project).selectedFiles.firstOrNull())
    }

    override fun dispose() {
        disposed = true
        lineageFilterTimer.stop()
    }

    private fun isAlive(): Boolean = !disposed && !project.isDisposed

    private fun refreshLicenseGates() {
        val unlocked = DbtStudioLicenseGuard.isProUnlocked()
        impactCardLayout.show(impactCardPanel, if (unlocked) "CONTENT" else "GATE")
        slimCardLayout.show(slimCardPanel, if (unlocked) "CONTENT" else "GATE")
        diffCardLayout.show(diffCardPanel, if (unlocked) "CONTENT" else "GATE")
    }

    private fun buildProGateCard(feature: LicensePolicy.Feature): JComponent {
        val panel = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(10)))
        panel.border = JBUI.Borders.empty(20)
        val title = JBLabel("<html><b>${feature.displayName} — dbt Studio Pro (${LicensePolicy.PRODUCT_CODE})</b></html>")
        val area = JBTextArea(LicensePolicy.proGateSummaryText()).apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = true
            background = panel.background
        }
        val btnRow = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0))
        val activateBtn = JButton(DbtStudioLicenseGuard.ACTIVATION_CTA_TEXT).apply {
            addActionListener { DbtStudioLicenseGuard.openLicenseDialog(project) }
        }
        val learnMoreBtn = JButton("Learn More / Pricing").apply {
            addActionListener { BrowserUtil.browse(LicensePolicy.PRODUCT_URL) }
        }
        val recheckBtn = JButton("Re-check License").apply {
            addActionListener {
                refreshLicenseGates()
                if (DbtStudioLicenseGuard.isProUnlocked()) {
                    reloadAllAsync(forceRefresh = false)
                }
            }
        }
        btnRow.add(activateBtn)
        btnRow.add(learnMoreBtn)
        btnRow.add(recheckBtn)
        panel.add(title, BorderLayout.NORTH)
        panel.add(JBScrollPane(area), BorderLayout.CENTER)
        panel.add(btnRow, BorderLayout.SOUTH)
        return panel
    }

    // -------------------------------------------------------------------------
    // Tab 1: Lineage Browser (FREE forever)
    // -------------------------------------------------------------------------
    private fun buildLineageTab(): JComponent {
        val panel = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(6)))
        panel.border = JBUI.Borders.empty(6)

        val topBar = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(8), 0))
        val left = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0))
        left.add(JBLabel("Filter:"))
        left.add(lineageFilterField)
        val refreshBtn = JButton("Refresh Manifest").apply {
            addActionListener { reloadAllAsync(forceRefresh = true) }
        }
        left.add(refreshBtn)
        topBar.add(left, BorderLayout.WEST)
        topBar.add(lineageStatusLabel, BorderLayout.CENTER)

        lineageTable.selectionModel.selectionMode = ListSelectionModel.SINGLE_SELECTION
        lineageTable.autoCreateRowSorter = true
        lineageTable.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) {
                    val viewRow = lineageTable.selectedRow
                    if (viewRow >= 0) {
                        val row = lineageModel.rowAt(lineageTable.convertRowIndexToModel(viewRow))
                        openRelativePath(row.originalFilePath)
                    }
                }
            }
        })
        lineageFilterField.document.addDocumentListener(simpleDocListener {
            lineageFilterTimer.restart()
        })

        panel.add(topBar, BorderLayout.NORTH)
        panel.add(JBScrollPane(lineageTable), BorderLayout.CENTER)
        return panel
    }

    // -------------------------------------------------------------------------
    // Tab 2: State Impact View (PRO)
    // -------------------------------------------------------------------------
    private fun buildImpactTab(): JComponent {
        val content = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(6)))
        content.border = JBUI.Borders.empty(6)

        val top = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(8), JBUI.scale(4)))
        val controls = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0))
        val selectProdBtn = JButton("Choose prod manifest...").apply {
            addActionListener {
                if (!ensureStateImpactAllowed()) return@addActionListener
                val desc = FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor()
                    .withTitle("Select Production state/manifest.json")
                val picked = FileChooser.chooseFile(desc, project, null) ?: return@addActionListener
                svc.state.prodStatePath = picked.path
                svc.clearCache()
                reloadAllAsync(forceRefresh = true)
            }
        }
        val analyzeBtn = JButton("Analyze Impact").apply {
            addActionListener {
                if (!ensureStateImpactAllowed()) return@addActionListener
                reloadAllAsync(forceRefresh = true)
            }
        }
        val copyMdBtn = JButton("Copy Markdown Report").apply {
            addActionListener {
                if (!ensureStateImpactAllowed()) return@addActionListener
                val report = currentImpactReport ?: return@addActionListener
                CopyPasteManager.getInstance().setContents(StringSelection(report.toMarkdownReport()))
                impactSummaryLabel.text = "Copied Markdown impact report to clipboard."
            }
        }
        val sendToSlimBtn = JButton("Send to Slim-CI").apply {
            addActionListener {
                if (!ensureStateImpactAllowed()) return@addActionListener
                val report = currentImpactReport ?: return@addActionListener
                val modified = report.rootChangedModelNames
                selectorField.text = if (modified.isNotEmpty()) {
                    modified.joinToString(" ") { "$it+" }
                } else {
                    "state:modified+"
                }
                tabs.selectedIndex = 2
            }
        }
        controls.add(selectProdBtn)
        controls.add(analyzeBtn)
        controls.add(impactFilterCombo)
        controls.add(copyMdBtn)
        controls.add(sendToSlimBtn)
        top.add(controls, BorderLayout.NORTH)
        top.add(impactSummaryLabel, BorderLayout.SOUTH)

        impactFilterCombo.addActionListener { rebuildImpactTable() }
        impactTable.selectionModel.selectionMode = ListSelectionModel.SINGLE_SELECTION
        impactTable.autoCreateRowSorter = true
        impactTable.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) {
                    val viewRow = impactTable.selectedRow
                    if (viewRow >= 0) {
                        val item = impactModel.itemAt(impactTable.convertRowIndexToModel(viewRow))
                        openRelativePath(item.originalFilePath)
                    }
                }
            }
        })

        content.add(top, BorderLayout.NORTH)
        content.add(JBScrollPane(impactTable), BorderLayout.CENTER)

        impactCardPanel.add(content, "CONTENT")
        impactCardPanel.add(buildProGateCard(LicensePolicy.Feature.STATE_IMPACT_VIEW), "GATE")
        return impactCardPanel
    }

    // -------------------------------------------------------------------------
    // Tab 3: Slim-CI Command Builder (PRO)
    // -------------------------------------------------------------------------
    private fun buildSlimCiTab(): JComponent {
        val content = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(8)))
        content.border = JBUI.Borders.empty(8)

        val presetBar = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0))
        presetBar.add(JBLabel("Presets:"))
        for (preset in SlimCiBuilder.PRESET_SELECTORS) {
            presetBar.add(JButton(preset).apply {
                addActionListener {
                    selectorField.text = preset
                    updateSlimPreview()
                }
            })
        }
        presetBar.add(JButton("Active Model+").apply {
            addActionListener {
                val rel = currentActiveRelPath ?: return@addActionListener
                val fileName = DbtProjectScanner.pathOfOrNull(rel)?.fileName?.toString() ?: rel.substringAfterLast('/')
                val name = DbtProjectScanner.stripSqlExtension(fileName)
                selectorField.text = "$name+"
                updateSlimPreview()
            }
        })

        val flagsPanel = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0))
        flagsPanel.add(deferCheck)
        flagsPanel.add(favorStateCheck)
        flagsPanel.add(fullRefreshCheck)
        flagsPanel.add(failFastCheck)
        flagsPanel.add(warnErrorCheck)

        val row1 = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0))
        row1.add(JBLabel("Engine:"))
        row1.add(engineCombo)
        row1.add(JBLabel("Command:"))
        row1.add(subcmdCombo)
        row1.add(JBLabel("Format:"))
        row1.add(formatCombo)
        row1.add(JBLabel("Threads:"))
        row1.add(threadsField)

        val form = FormBuilder.createFormBuilder()
            .addComponent(presetBar)
            .addComponent(row1)
            .addLabeledComponent("--select:", selectorField)
            .addLabeledComponent("--exclude:", excludeField)
            .addLabeledComponent("--state path:", statePathField)
            .addLabeledComponent("--target:", targetField)
            .addLabeledComponent("--indirect-selection:", indirectCombo)
            .addComponent(flagsPanel)
            .panel

        slimPreviewArea.font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scale(12))
        slimPreviewArea.isEditable = false
        slimPreviewArea.lineWrap = true
        slimPreviewArea.wrapStyleWord = false

        val actions = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0))
        actions.add(JButton("Copy Command").apply {
            addActionListener {
                if (!ensureSlimCiAllowed()) return@addActionListener
                CopyPasteManager.getInstance().setContents(StringSelection(slimPreviewArea.text))
                slimStatusLabel.text = "Copied command to clipboard."
            }
        })
        actions.add(JButton("Run in IDE").apply {
            addActionListener { runSlimCiCommand() }
        })
        actions.add(slimStatusLabel)

        val listener = simpleDocListener { updateSlimPreview() }
        listOf(selectorField, excludeField, statePathField, targetField, threadsField).forEach {
            it.document.addDocumentListener(listener)
        }
        listOf(engineCombo, subcmdCombo, indirectCombo, formatCombo).forEach {
            it.addActionListener { updateSlimPreview() }
        }
        listOf(deferCheck, favorStateCheck, fullRefreshCheck, failFastCheck, warnErrorCheck).forEach {
            it.addActionListener { updateSlimPreview() }
        }

        content.add(form, BorderLayout.NORTH)
        content.add(JBScrollPane(slimPreviewArea), BorderLayout.CENTER)
        content.add(actions, BorderLayout.SOUTH)

        slimCardPanel.add(content, "CONTENT")
        slimCardPanel.add(buildProGateCard(LicensePolicy.Feature.SLIM_CI_BUILDER), "GATE")
        return slimCardPanel
    }

    // -------------------------------------------------------------------------
    // Tab 4: Compiled-SQL Side-by-Side Diff (PRO)
    // -------------------------------------------------------------------------
    private fun buildDiffTab(): JComponent {
        val content = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(6)))
        content.border = JBUI.Borders.empty(6)

        val buttons = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0))
        buttons.add(JButton("Open Side-by-Side: Source vs Compiled").apply {
            addActionListener { openDiffFromTab(prodVsLocal = false) }
        })
        buttons.add(JButton("Open Side-by-Side: Prod vs Local Compiled").apply {
            addActionListener { openDiffFromTab(prodVsLocal = true) }
        })
        buttons.add(JButton("Refresh Preview").apply {
            addActionListener { refreshDiffPreview() }
        })

        diffPreviewArea.font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scale(12))
        diffPreviewArea.isEditable = false

        val top = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(4)))
        top.add(buttons, BorderLayout.NORTH)
        top.add(diffStatusLabel, BorderLayout.SOUTH)

        content.add(top, BorderLayout.NORTH)
        content.add(JBScrollPane(diffPreviewArea), BorderLayout.CENTER)

        diffCardPanel.add(content, "CONTENT")
        diffCardPanel.add(buildProGateCard(LicensePolicy.Feature.COMPILED_SQL_DIFF), "GATE")
        return diffCardPanel
    }

    private fun ensureStateImpactAllowed(): Boolean {
        if (DbtStudioLicenseGuard.isAllowed(LicensePolicy.Feature.STATE_IMPACT_VIEW)) return true
        refreshLicenseGates()
        DbtStudioLicenseGuard.showProGateDialog(project, LicensePolicy.Feature.STATE_IMPACT_VIEW)
        return false
    }

    private fun ensureSlimCiAllowed(): Boolean {
        if (DbtStudioLicenseGuard.isAllowed(LicensePolicy.Feature.SLIM_CI_BUILDER)) return true
        refreshLicenseGates()
        DbtStudioLicenseGuard.showProGateDialog(project, LicensePolicy.Feature.SLIM_CI_BUILDER)
        return false
    }

    // -------------------------------------------------------------------------
    // Data Loading & Actions
    // -------------------------------------------------------------------------
    private fun onActiveFileChanged(vf: VirtualFile?) {
        val root = currentProjectRoot ?: svc.getCachedProjectRoot()
        if (root != null && vf != null && !vf.isDirectory && vf.name.endsWith(".sql", ignoreCase = true)) {
            val nio = try { vf.toNioPath() } catch (_: Exception) { null }
            currentActiveRelPath = nio?.let { svc.relativePathInsideProject(root, it) }
        } else if (root == null && !svc.hasCachedRootScan() && initialScanStarted.compareAndSet(false, true)) {
            reloadAllAsync(forceRefresh = false)
            return
        }
        rebuildLineageTableAsync()
        refreshDiffPreview()
    }

    private fun reloadAllAsync(forceRefresh: Boolean) {
        initialScanStarted.set(true)
        ApplicationManager.getApplication().executeOnPooledThread {
            if (!isAlive()) return@executeOnPooledThread
            val proUnlocked = DbtStudioLicenseGuard.isProUnlocked()
            val root = svc.resolveProjectRoot(forceRefresh = forceRefresh)
            val localPair = try { svc.loadLocalManifest(forceRefresh) } catch (e: Exception) {
                invokeIfAlive { lineageStatusLabel.text = "Manifest parse error: ${e.message}" }
                null
            }
            val prodPair = if (proUnlocked) {
                try { svc.loadProdManifest(forceRefresh) } catch (e: Exception) {
                    invokeIfAlive { impactSummaryLabel.text = "Prod manifest parse error: ${e.message}" }
                    null
                }
            } else {
                null
            }
            val report = if (proUnlocked && prodPair != null && localPair != null) {
                ManifestImpactAnalyzer.analyze(prodPair.second, localPair.second)
            } else {
                null
            }

            invokeIfAlive {
                currentProjectRoot = root
                currentLocalManifest = localPair?.second
                currentProdManifest = prodPair?.second
                currentImpactReport = report

                val localMsg = when {
                    root == null -> "No dbt_project.yml found. Open a dbt project or configure Settings > Tools > dbt Studio."
                    localPair == null -> "Project: ${root.fileName} — no target/manifest.json yet (run 'dbt parse' or 'dbt compile')."
                    else -> {
                        val m = localPair.second
                        "Project: ${m.metadata.projectName.ifEmpty { root.fileName.toString() }} · ${m.nodes.size} resources (${localPair.first.fileName})"
                    }
                }
                lineageStatusLabel.text = localMsg

                if (report != null) {
                    impactSummaryLabel.text =
                        "Modified: ${report.modifiedCount} · Added: ${report.addedCount} · Removed: ${report.removedCount} · " +
                            "Downstream models: ${report.downstreamModelsCount} · Tests: ${report.downstreamTestsCount} · " +
                            "Exposures at risk: ${report.exposuresAtRiskCount}"
                    impactSummaryLabel.foreground = if (report.exposuresAtRiskCount > 0 || report.removedCount > 0) {
                        JBColor.RED
                    } else {
                        JBColor.foreground()
                    }
                } else if (!proUnlocked) {
                    impactSummaryLabel.text = "dbt Studio Pro required for State Impact View."
                    impactSummaryLabel.foreground = JBColor.foreground()
                } else if (prodPair == null) {
                    impactSummaryLabel.text = "No prod state/manifest.json found. Click 'Choose prod manifest...' to enable impact diff."
                    impactSummaryLabel.foreground = JBColor.foreground()
                }
                rebuildLineageTableAsync()
                rebuildImpactTable()
                refreshDiffPreview()
            }
        }
    }

    private fun rebuildLineageTableAsync() {
        val gen = lineageGeneration.incrementAndGet()
        val manifest = currentLocalManifest ?: run {
            lineageModel.setRows(emptyList())
            return
        }
        val filter = lineageFilterField.text.trim().lowercase()
        val activeRel = currentActiveRelPath
        ApplicationManager.getApplication().executeOnPooledThread {
            if (!isAlive() || lineageGeneration.get() != gen) return@executeOnPooledThread
            val activeNode = activeRel?.let { manifest.findByOriginalPath(it) }
            val rows = ArrayList<LineageRow>()

            if (activeNode != null && filter.isEmpty()) {
                val view = manifest.lineageFor(activeNode.uniqueId, maxDepth = 6)
                for (h in view.upstream.sortedWith(compareBy({ it.depth }, { it.uniqueId }))) {
                    rows.add(
                        LineageRow(
                            relation = "UP (+${h.depth})",
                            type = h.node?.resourceType?.wireName ?: "ref",
                            name = h.node?.displayName ?: h.uniqueId.substringAfterLast('.'),
                            uniqueId = h.uniqueId,
                            materialized = h.node?.materialized.orEmpty(),
                            originalFilePath = h.node?.originalFilePath.orEmpty()
                        )
                    )
                }
                rows.add(
                    LineageRow(
                        relation = "ACTIVE",
                        type = activeNode.resourceType.wireName,
                        name = activeNode.displayName,
                        uniqueId = activeNode.uniqueId,
                        materialized = activeNode.materialized,
                        originalFilePath = activeNode.originalFilePath
                    )
                )
                for (h in view.downstream.sortedWith(compareBy({ it.depth }, { it.uniqueId }))) {
                    rows.add(
                        LineageRow(
                            relation = "DOWN (+${h.depth})",
                            type = h.node?.resourceType?.wireName ?: "ref",
                            name = h.node?.displayName ?: h.uniqueId.substringAfterLast('.'),
                            uniqueId = h.uniqueId,
                            materialized = h.node?.materialized.orEmpty(),
                            originalFilePath = h.node?.originalFilePath.orEmpty()
                        )
                    )
                }
            } else {
                for (n in manifest.sortedNodes) {
                    if (lineageGeneration.get() != gen) return@executeOnPooledThread
                    if (filter.isNotEmpty() &&
                        !n.uniqueId.lowercase().contains(filter) &&
                        !n.displayName.lowercase().contains(filter) &&
                        !n.resourceType.wireName.contains(filter)
                    ) {
                        continue
                    }
                    val upCount = manifest.parentMap[n.uniqueId]?.size ?: 0
                    val downCount = manifest.childMap[n.uniqueId]?.size ?: 0
                    rows.add(
                        LineageRow(
                            relation = "↑$upCount ↓$downCount",
                            type = n.resourceType.wireName,
                            name = n.displayName,
                            uniqueId = n.uniqueId,
                            materialized = n.materialized,
                            originalFilePath = n.originalFilePath
                        )
                    )
                    if (rows.size >= 1500) break
                }
            }
            invokeIfAlive {
                if (lineageGeneration.get() == gen) {
                    lineageModel.setRows(rows)
                }
            }
        }
    }

    private fun rebuildImpactTable() {
        val report = currentImpactReport ?: run {
            impactModel.setItems(emptyList())
            return
        }
        val mode = impactFilterCombo.selectedIndex
        val filtered = report.items.filter { item ->
            when (mode) {
                1 -> item.hopDistance == 0 && item.kind != ImpactKind.DOWNSTREAM_IMPACTED
                2 -> item.resourceType == DbtResourceType.EXPOSURE
                3 -> item.resourceType == DbtResourceType.MODEL || item.resourceType == DbtResourceType.SNAPSHOT
                4 -> item.resourceType == DbtResourceType.TEST || item.resourceType == DbtResourceType.UNIT_TEST
                else -> true
            }
        }
        impactModel.setItems(filtered)
    }

    private fun currentSlimRequest(): SlimCiRequest {
        val threadsText = threadsField.text.trim()
        val threads = if (threadsText.isEmpty()) null else threadsText.toIntOrNull()
        return SlimCiRequest(
            engine = engineCombo.selectedItem as DbtCliEngine,
            subcommand = subcmdCombo.selectedItem as SlimCiSubcommand,
            selector = selectorField.text,
            exclude = excludeField.text,
            statePath = statePathField.text,
            target = targetField.text.ifBlank { svc.state.defaultTarget },
            defer = deferCheck.isSelected,
            favorState = favorStateCheck.isSelected,
            fullRefresh = fullRefreshCheck.isSelected,
            failFast = failFastCheck.isSelected,
            warnError = warnErrorCheck.isSelected,
            indirectSelection = indirectCombo.selectedItem as IndirectSelection,
            threads = threads
        )
    }

    private fun updateSlimPreview() {
        try {
            val req = currentSlimRequest()
            val fmt = formatCombo.selectedItem as ShellFormat
            slimPreviewArea.text = SlimCiBuilder.format(req, fmt)
            slimStatusLabel.text = " "
        } catch (e: IllegalArgumentException) {
            slimPreviewArea.text = ""
            slimStatusLabel.text = "Invalid input: ${e.message}"
        }
    }

    private fun runSlimCiCommand() {
        if (!ensureSlimCiAllowed()) return
        val req = try {
            currentSlimRequest()
        } catch (e: IllegalArgumentException) {
            Messages.showErrorDialog(project, e.message ?: "Invalid Slim-CI arguments", "dbt Studio")
            return
        }
        val configuredOverride = svc.state.dbtExecutableOverride.trim()
        val overrideMatchesEngine = if (configuredOverride.isNotEmpty()) {
            val base = (DbtProjectScanner.pathOfOrNull(configuredOverride)?.fileName?.toString()
                ?: configuredOverride.substringAfterLast('/').substringAfterLast('\\')).lowercase()
            when (req.engine) {
                DbtCliEngine.DBT_CORE -> !base.startsWith("dbtf")
                DbtCliEngine.DBT_FUSION -> !base.matches(Regex("^dbt(\\.exe|\\.cmd|\\.bat)?$"))
            }
        } else {
            false
        }
        ApplicationManager.getApplication().executeOnPooledThread {
            if (!isAlive()) return@executeOnPooledThread
            val root = currentProjectRoot ?: svc.resolveProjectRoot()
            val exeOverride = if (overrideMatchesEngine) {
                configuredOverride
            } else {
                svc.resolveDbtExecutable(
                    root = root,
                    preferredEngine = req.engine,
                    strictEngine = true,
                    ignoreSettingsOverride = true
                )
            }
            val argv = try {
                SlimCiBuilder.buildArgv(req, executableOverride = exeOverride)
            } catch (e: IllegalArgumentException) {
                invokeIfAlive {
                    Messages.showErrorDialog(project, e.message ?: "Invalid Slim-CI arguments", "dbt Studio")
                }
                return@executeOnPooledThread
            }
            invokeIfAlive {
                DbtStudioRunConfigurationFactory.executeArgv(project, "dbt Slim-CI ${req.subcommand.wire}", argv, root)
                slimStatusLabel.text = "Launched ${req.engine.binary} ${req.subcommand.wire} run configuration."
            }
        }
    }

    private fun refreshDiffPreview() {
        if (!DbtStudioLicenseGuard.isProUnlocked()) return
        val root = currentProjectRoot ?: return
        val rel = currentActiveRelPath ?: run {
            diffStatusLabel.text = "Open a dbt .sql model file to preview compiled SQL diff."
            diffPreviewArea.text = ""
            return
        }
        ApplicationManager.getApplication().executeOnPooledThread {
            if (!isAlive()) return@executeOnPooledThread
            val local = currentLocalManifest
            val prod = currentProdManifest
            val prodArtifactDir = svc.resolveProdStateManifestPath(root)?.parent
            val pair = CompiledSqlLocator.resolveProdVsLocalCompiled(root, prodArtifactDir, prod, local, rel)
                ?: CompiledSqlLocator.resolveSourceVsLocalCompiled(root, local, rel)
            val summary = pair?.let { CompiledSqlLocator.summarizeDiff(it.leftSql, it.rightSql) }
            invokeIfAlive {
                if (pair == null || summary == null) {
                    diffStatusLabel.text = "No compiled SQL found for '$rel'. Run 'dbt compile' first."
                    diffPreviewArea.text = ""
                } else {
                    val status = if (summary.identical) "IDENTICAL" else "+${summary.addedLines} / -${summary.removedLines} lines"
                    diffStatusLabel.text = "${pair.leftTitle}  ↔  ${pair.rightTitle}  [$status]"
                    diffPreviewArea.text = if (summary.identical) "-- SQL is identical --" else summary.unifiedDiff
                }
            }
        }
    }

    private fun openDiffFromTab(prodVsLocal: Boolean) {
        if (!DbtStudioLicenseGuard.isAllowed(LicensePolicy.Feature.COMPILED_SQL_DIFF)) {
            refreshLicenseGates()
            DbtStudioLicenseGuard.showProGateDialog(project, LicensePolicy.Feature.COMPILED_SQL_DIFF)
            return
        }
        val rel = currentActiveRelPath ?: run {
            Messages.showInfoMessage(project, "Open a dbt .sql model file first.", "dbt Studio")
            return
        }
        ApplicationManager.getApplication().executeOnPooledThread {
            if (!isAlive()) return@executeOnPooledThread
            val root = currentProjectRoot ?: svc.resolveProjectRoot()
            if (root == null) {
                invokeIfAlive {
                    Messages.showInfoMessage(
                        project,
                        "No dbt_project.yml root detected. Configure it under Settings > Tools > dbt Studio.",
                        "dbt Studio"
                    )
                }
                return@executeOnPooledThread
            }
            val local = currentLocalManifest ?: try { svc.loadLocalManifest()?.second } catch (_: Exception) { null }
            val pair = if (prodVsLocal) {
                val prodPair = try { svc.loadProdManifest() } catch (_: Exception) { null }
                val prodArtifactDir = prodPair?.first?.parent
                CompiledSqlLocator.resolveProdVsLocalCompiled(root, prodArtifactDir, prodPair?.second, local, rel)
            } else {
                CompiledSqlLocator.resolveSourceVsLocalCompiled(root, local, rel)
            }
            invokeIfAlive {
                if (pair == null) {
                    val hint = if (prodVsLocal) "Set prod state/ path and run 'dbt compile'." else "Run 'dbt compile' first."
                    Messages.showInfoMessage(project, "Could not resolve diff for '$rel'. $hint", "dbt Studio")
                } else {
                    DbtStudioDiffLauncher.showDiff(project, pair)
                }
            }
        }
    }

    private fun openRelativePath(relPath: String) {
        if (relPath.isBlank()) return
        ApplicationManager.getApplication().executeOnPooledThread {
            if (!isAlive()) return@executeOnPooledThread
            val root = currentProjectRoot ?: svc.resolveProjectRoot() ?: run {
                invokeIfAlive {
                    Messages.showInfoMessage(
                        project,
                        "No dbt_project.yml root detected. Configure it under Settings > Tools > dbt Studio.",
                        "dbt Studio"
                    )
                }
                return@executeOnPooledThread
            }
            val target = CompiledSqlLocator.resolveSafely(root, relPath)
            val vf = target?.takeIf { Files.isRegularFile(it) }
                ?.let { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(it) }
            invokeIfAlive {
                if (vf != null && vf.isValid) {
                    OpenFileDescriptor(project, vf).navigate(true)
                } else {
                    Messages.showInfoMessage(project, "File not found inside dbt project: '$relPath'.", "dbt Studio")
                }
            }
        }
    }

    private fun invokeIfAlive(block: () -> Unit) {
        ApplicationManager.getApplication().invokeLater {
            if (isAlive()) block()
        }
    }

    private fun simpleDocListener(action: () -> Unit) = object : DocumentListener {
        override fun insertUpdate(e: DocumentEvent?) = action()
        override fun removeUpdate(e: DocumentEvent?) = action()
        override fun changedUpdate(e: DocumentEvent?) = action()
    }
}

private data class LineageRow(
    val relation: String,
    val type: String,
    val name: String,
    val uniqueId: String,
    val materialized: String,
    val originalFilePath: String
)

private class LineageTableModel : AbstractTableModel() {
    private val cols = arrayOf("Relation", "Type", "Name", "Materialized", "Unique ID")
    private var rows: List<LineageRow> = emptyList()

    fun setRows(newRows: List<LineageRow>) {
        rows = newRows
        fireTableDataChanged()
    }

    fun rowAt(index: Int): LineageRow = rows[index]
    override fun getRowCount(): Int = rows.size
    override fun getColumnCount(): Int = cols.size
    override fun getColumnName(column: Int): String = cols[column]
    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val r = rows[rowIndex]
        return when (columnIndex) {
            0 -> r.relation
            1 -> r.type
            2 -> r.name
            3 -> r.materialized
            else -> r.uniqueId
        }
    }
}

private class ImpactTableModel : AbstractTableModel() {
    private val cols = arrayOf("Risk", "Change", "Hop", "Type", "Resource", "Detail")
    private var items: List<ImpactItem> = emptyList()

    fun setItems(newItems: List<ImpactItem>) {
        items = newItems
        fireTableDataChanged()
    }

    fun itemAt(index: Int): ImpactItem = items[index]
    override fun getRowCount(): Int = items.size
    override fun getColumnCount(): Int = cols.size
    override fun getColumnName(column: Int): String = cols[column]
    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val it = items[rowIndex]
        return when (columnIndex) {
            0 -> it.risk.label
            1 -> it.kind.label
            2 -> it.hopDistance
            3 -> it.resourceType.wireName
            4 -> it.name
            else -> it.detail
        }
    }
}
