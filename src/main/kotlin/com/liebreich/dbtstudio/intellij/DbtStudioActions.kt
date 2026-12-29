// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.intellij

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import com.liebreich.dbtstudio.core.CompiledSqlLocator
import com.liebreich.dbtstudio.core.DbtProjectScanner
import com.liebreich.dbtstudio.core.DbtRefExtractor
import com.liebreich.dbtstudio.core.DbtReference
import com.liebreich.dbtstudio.core.LicensePolicy
import com.liebreich.dbtstudio.core.ResolvedSqlPair
import java.nio.file.Files
import java.nio.file.Path

private fun currentDbtSqlVirtualFile(e: AnActionEvent): VirtualFile? {
    val project = e.project ?: return null
    val vf = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return null
    if (vf.isDirectory || !vf.name.endsWith(".sql", ignoreCase = true)) return null
    if (!DbtStudioProjectService.getInstance(project).isFileInDbtProjectFast(vf)) return null
    return vf
}

private fun currentSqlFile(e: AnActionEvent): Path? =
    currentDbtSqlVirtualFile(e)?.toNioPathOrNullSafe()

private fun VirtualFile.toNioPathOrNullSafe(): Path? =
    try { this.toNioPath() } catch (_: Exception) { null }

abstract class BaseModelCliAction(private val subcommand: String) : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = currentDbtSqlVirtualFile(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = currentSqlFile(e) ?: return
        val modelName = DbtProjectScanner.stripSqlExtension(file.fileName.toString())
        val svc = DbtStudioProjectService.getInstance(project)
        ApplicationManager.getApplication().executeOnPooledThread {
            if (project.isDisposed) return@executeOnPooledThread
            val root = svc.resolveProjectRoot()
            if (root == null) {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        Messages.showInfoMessage(
                            project,
                            "No dbt_project.yml root detected. Configure it under Settings > Tools > dbt Studio.",
                            "dbt Studio"
                        )
                    }
                }
                return@executeOnPooledThread
            }
            val exe = svc.resolveDbtExecutable(root)
            val argv = buildList {
                add(exe)
                add(subcommand)
                add("--select")
                add(modelName)
                val target = svc.state.defaultTarget.trim()
                if (target.isNotEmpty()) {
                    add("--target")
                    add(target)
                }
            }
            ApplicationManager.getApplication().invokeLater {
                if (!project.isDisposed) {
                    DbtStudioRunConfigurationFactory.executeArgv(project, "dbt $subcommand $modelName", argv, root)
                }
            }
        }
    }
}

class RunCurrentModelAction : BaseModelCliAction("run")
class TestCurrentModelAction : BaseModelCliAction("test")
class BuildCurrentModelAction : BaseModelCliAction("build")
class CompileCurrentModelAction : BaseModelCliAction("compile")

class OpenCompiledSqlAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = currentDbtSqlVirtualFile(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = currentSqlFile(e) ?: return
        val svc = DbtStudioProjectService.getInstance(project)
        ApplicationManager.getApplication().executeOnPooledThread {
            if (project.isDisposed) return@executeOnPooledThread
            val root = svc.resolveProjectRoot()
            if (root == null) {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        Messages.showInfoMessage(
                            project,
                            "No dbt_project.yml root detected. Configure it under Settings > Tools > dbt Studio.",
                            "dbt Studio"
                        )
                    }
                }
                return@executeOnPooledThread
            }
            val rel = svc.relativePathInsideProject(root, file) ?: file.fileName.toString()
            val manifest = try { svc.loadLocalManifest()?.second } catch (_: Exception) { null }
            val node = manifest?.findByOriginalPath(rel)
            val resolved = CompiledSqlLocator.findCompiledSql(root, manifest, node, rel, "target")
            val diskVf = resolved?.second?.let { src ->
                DbtProjectScanner.pathOfOrNull(src)
                    ?.takeIf { Files.isRegularFile(it) }
                    ?.let { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(it) }
            }
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                if (resolved == null) {
                    Messages.showInfoMessage(project, "No compiled SQL found for '$rel'. Run 'dbt compile' first.", "dbt Studio")
                    return@invokeLater
                }
                if (diskVf != null && diskVf.isValid) {
                    OpenFileDescriptor(project, diskVf).navigate(true)
                    return@invokeLater
                }
                val fileType = FileTypeManager.getInstance().getFileTypeByExtension("sql")
                val vFile = LightVirtualFile("compiled_${file.fileName}", fileType, resolved.first)
                vFile.isWritable = false
                OpenFileDescriptor(project, vFile).navigate(true)
            }
        }
    }
}

class GoToDbtRefAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null && currentDbtSqlVirtualFile(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val docText = editor.document.text
        val offset = editor.caretModel.offset
        val ref = DbtRefExtractor.extractAtOffset(docText, offset) ?: run {
            Messages.showInfoMessage(project, "Place the caret inside a ref('...') or source('...', '...') call.", "dbt Studio")
            return
        }
        val svc = DbtStudioProjectService.getInstance(project)
        ApplicationManager.getApplication().executeOnPooledThread {
            if (project.isDisposed) return@executeOnPooledThread
            val root = svc.resolveProjectRoot()
            if (root == null) {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        Messages.showInfoMessage(
                            project,
                            "No dbt_project.yml root detected. Configure it under Settings > Tools > dbt Studio.",
                            "dbt Studio"
                        )
                    }
                }
                return@executeOnPooledThread
            }
            val manifest = try { svc.loadLocalManifest()?.second } catch (_: Exception) { null }
            val targetPath: Path? = when (ref) {
                is DbtReference.ModelRef -> {
                    val node = manifest?.findModel(ref.modelName, ref.packageName)
                    val fromManifest = node?.originalFilePath?.takeIf { it.isNotBlank() }?.let {
                        CompiledSqlLocator.resolveSafely(root, it)?.takeIf { p -> Files.isRegularFile(p) }
                    }
                    fromManifest
                        ?: DbtProjectScanner.findModelFileByName(root, ref.modelName)
                        ?: DbtProjectScanner.findSeedFileByName(root, ref.modelName)
                }
                is DbtReference.SourceRef -> {
                    val node = manifest?.findSource(ref.sourceName, ref.tableName)
                    node?.originalFilePath?.takeIf { it.isNotBlank() }?.let {
                        CompiledSqlLocator.resolveSafely(root, it)?.takeIf { p -> Files.isRegularFile(p) }
                    }
                }
            }
            val vf = targetPath?.let { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(it) }
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                if (vf == null || !vf.isValid) {
                    Messages.showInfoMessage(project, "Could not resolve $ref in manifest or models/ directory.", "dbt Studio")
                    return@invokeLater
                }
                OpenFileDescriptor(project, vf).navigate(true)
            }
        }
    }
}

object DbtStudioDiffLauncher {
    fun showDiff(project: Project, pair: ResolvedSqlPair) {
        if (project.isDisposed) return
        val factory = DiffContentFactory.getInstance()
        val sqlType = FileTypeManager.getInstance().getFileTypeByExtension("sql")
        val left = factory.create(project, pair.leftSql, sqlType)
        val right = factory.create(project, pair.rightSql, sqlType)
        val request = SimpleDiffRequest(
            "dbt Studio Diff — ${pair.rightTitle}",
            left,
            right,
            pair.leftTitle,
            pair.rightTitle
        )
        DiffManager.getInstance().showDiff(project, request)
    }
}

class DiffSourceVsCompiledAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = currentDbtSqlVirtualFile(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!DbtStudioLicenseGuard.isAllowed(LicensePolicy.Feature.COMPILED_SQL_DIFF)) {
            DbtStudioLicenseGuard.showProGateDialog(project, LicensePolicy.Feature.COMPILED_SQL_DIFF)
            return
        }
        val file = currentSqlFile(e) ?: return
        val svc = DbtStudioProjectService.getInstance(project)
        ApplicationManager.getApplication().executeOnPooledThread {
            if (project.isDisposed) return@executeOnPooledThread
            val root = svc.resolveProjectRoot()
            if (root == null) {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        Messages.showInfoMessage(
                            project,
                            "No dbt_project.yml root detected. Configure it under Settings > Tools > dbt Studio.",
                            "dbt Studio"
                        )
                    }
                }
                return@executeOnPooledThread
            }
            val rel = svc.relativePathInsideProject(root, file)
            if (rel == null) {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        Messages.showInfoMessage(project, "File is outside the configured dbt project root ($root).", "dbt Studio")
                    }
                }
                return@executeOnPooledThread
            }
            val manifest = try { svc.loadLocalManifest()?.second } catch (_: Exception) { null }
            val pair = CompiledSqlLocator.resolveSourceVsLocalCompiled(root, manifest, rel)
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                if (pair == null) {
                    Messages.showInfoMessage(project, "No compiled SQL found for '$rel'. Run 'dbt compile' first.", "dbt Studio")
                } else {
                    DbtStudioDiffLauncher.showDiff(project, pair)
                }
            }
        }
    }
}

class DiffProdVsLocalCompiledAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = currentDbtSqlVirtualFile(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!DbtStudioLicenseGuard.isAllowed(LicensePolicy.Feature.COMPILED_SQL_DIFF)) {
            DbtStudioLicenseGuard.showProGateDialog(project, LicensePolicy.Feature.COMPILED_SQL_DIFF)
            return
        }
        val file = currentSqlFile(e) ?: return
        val svc = DbtStudioProjectService.getInstance(project)
        ApplicationManager.getApplication().executeOnPooledThread {
            if (project.isDisposed) return@executeOnPooledThread
            val root = svc.resolveProjectRoot()
            if (root == null) {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        Messages.showInfoMessage(
                            project,
                            "No dbt_project.yml root detected. Configure it under Settings > Tools > dbt Studio.",
                            "dbt Studio"
                        )
                    }
                }
                return@executeOnPooledThread
            }
            val rel = svc.relativePathInsideProject(root, file)
            if (rel == null) {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        Messages.showInfoMessage(project, "File is outside the configured dbt project root ($root).", "dbt Studio")
                    }
                }
                return@executeOnPooledThread
            }
            val localManifest = try { svc.loadLocalManifest()?.second } catch (_: Exception) { null }
            val prodPair = try { svc.loadProdManifest() } catch (_: Exception) { null }
            val prodArtifactDir = prodPair?.first?.parent
            val pair = CompiledSqlLocator.resolveProdVsLocalCompiled(
                projectRoot = root,
                prodStateRoot = prodArtifactDir,
                prodManifest = prodPair?.second,
                localManifest = localManifest,
                originalRelPath = rel
            )
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                if (pair == null) {
                    Messages.showInfoMessage(
                        project,
                        "Could not resolve both prod and local SQL for '$rel'. Set prod state/ path in Settings > Tools > dbt Studio and run 'dbt compile'.",
                        "dbt Studio"
                    )
                } else {
                    DbtStudioDiffLauncher.showDiff(project, pair)
                }
            }
        }
    }
}
