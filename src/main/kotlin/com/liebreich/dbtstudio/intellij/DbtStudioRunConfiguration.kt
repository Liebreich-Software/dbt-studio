// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.intellij

import com.intellij.execution.Executor
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.RunManager
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessHandlerFactory
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBTextField
import com.intellij.util.execution.ParametersListUtil
import com.intellij.util.ui.FormBuilder
import com.liebreich.dbtstudio.core.DbtProjectScanner
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.Icon
import javax.swing.JComponent

class DbtStudioRunConfigurationOptions : RunConfigurationOptions() {
    private val subcommandProp = string("run").provideDelegate(this, "subcommand")
    private val argsProp = string("").provideDelegate(this, "arguments")
    private val workDirProp = string("").provideDelegate(this, "workingDirectory")
    private val exeOverrideProp = string("").provideDelegate(this, "executableOverride")

    var subcommand: String
        get() = subcommandProp.getValue(this) ?: "run"
        set(value) = subcommandProp.setValue(this, value)

    var arguments: String
        get() = argsProp.getValue(this) ?: ""
        set(value) = argsProp.setValue(this, value)

    var workingDirectory: String
        get() = workDirProp.getValue(this) ?: ""
        set(value) = workDirProp.setValue(this, value)

    var executableOverride: String
        get() = exeOverrideProp.getValue(this) ?: ""
        set(value) = exeOverrideProp.setValue(this, value)
}

class DbtStudioRunConfigurationType : ConfigurationType {
    override fun getDisplayName(): String = "dbt Studio"
    override fun getConfigurationTypeDescription(): String =
        DbtStudioBundle.message("dbt.studio.run.configuration.description")
    override fun getIcon(): Icon = DbtStudioIcons.Plugin
    override fun getId(): String = "com.liebreich.dbtstudio.runConfig"
    override fun getConfigurationFactories(): Array<ConfigurationFactory> =
        arrayOf(DbtStudioRunConfigurationFactory(this))
}

class DbtStudioRunConfigurationFactory(type: ConfigurationType) : ConfigurationFactory(type) {
    override fun getId(): String = "com.liebreich.dbtstudio.runConfigFactory"
    override fun createTemplateConfiguration(project: Project): RunConfiguration =
        DbtStudioRunConfiguration(project, this, "dbt run")
    override fun getOptionsClass(): Class<DbtStudioRunConfigurationOptions> =
        DbtStudioRunConfigurationOptions::class.java

    companion object {
        val COMMANDS = arrayOf("build", "run", "test", "compile", "parse", "show", "deps", "seed", "snapshot", "debug", "ls")

        fun ensureStarterConfigurations(project: Project) {
            if (project.isDisposed) return
            val runManager = RunManager.getInstance(project)
            val type = ConfigurationTypeUtil.findConfigurationType(DbtStudioRunConfigurationType::class.java)
            if (runManager.getConfigurationsList(type).isNotEmpty()) return
            val factory = type.configurationFactories.firstOrNull() ?: return
            for (cmd in listOf("build", "run", "test", "compile")) {
                val settings = runManager.createConfiguration("dbt $cmd", factory)
                val cfg = settings.configuration as DbtStudioRunConfiguration
                cfg.subcommand = cmd
                runManager.addConfiguration(settings)
                if (cmd == "build") runManager.selectedConfiguration = settings
            }
        }

        fun executeArgv(project: Project, name: String, argv: List<String>, workDir: Path?) {
            if (project.isDisposed || argv.size < 2) return
            val runManager = RunManager.getInstance(project)
            val type = ConfigurationTypeUtil.findConfigurationType(DbtStudioRunConfigurationType::class.java)
            val factory = type.configurationFactories.firstOrNull() ?: return
            val settings = runManager.createConfiguration(name, factory)
            val cfg = settings.configuration as DbtStudioRunConfiguration
            cfg.subcommand = argv[1]
            cfg.arguments = ParametersListUtil.join(argv.drop(2))
            if (workDir != null) cfg.workingDirectory = workDir.toString()
            cfg.explicitExecutable = argv[0]
            settings.isTemporary = true
            runManager.addConfiguration(settings)
            runManager.selectedConfiguration = settings
            ProgramRunnerUtil.executeConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance())
        }
    }
}

class DbtStudioRunConfiguration(
    project: Project,
    factory: ConfigurationFactory,
    name: String
) : RunConfigurationBase<DbtStudioRunConfigurationOptions>(project, factory, name) {

    var explicitExecutable: String?
        get() = options.executableOverride.takeIf { it.isNotBlank() }
        set(value) { options.executableOverride = value?.trim().orEmpty() }

    var subcommand: String
        get() = options.subcommand
        set(value) { options.subcommand = value }

    var arguments: String
        get() = options.arguments
        set(value) { options.arguments = value }

    var workingDirectory: String
        get() = options.workingDirectory
        set(value) { options.workingDirectory = value }

    override fun getOptions(): DbtStudioRunConfigurationOptions =
        super.getOptions() as DbtStudioRunConfigurationOptions

    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> =
        DbtStudioRunConfigurationEditor()

    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState {
        return object : CommandLineState(environment) {
            override fun startProcess(): ProcessHandler {
                val svc = DbtStudioProjectService.getInstance(project)
                val root = svc.resolveProjectRoot()
                val workDir = workingDirectory.takeIf { it.isNotBlank() }
                    ?.let { DbtProjectScanner.pathOfOrNull(it) }
                    ?: root
                val executable = explicitExecutable ?: svc.resolveDbtExecutable(root)
                val cmdArgs = ArrayList<String>()
                cmdArgs.add(subcommand.ifBlank { "run" })
                if (arguments.isNotBlank()) {
                    cmdArgs.addAll(ParametersListUtil.parse(arguments))
                }
                val cmd = GeneralCommandLine(executable)
                    .withParameters(cmdArgs)
                    .withCharset(Charsets.UTF_8)
                if (workDir != null && Files.isDirectory(workDir)) {
                    cmd.withWorkDirectory(workDir.toFile())
                }
                val handler = ProcessHandlerFactory.getInstance().createColoredProcessHandler(cmd)
                ProcessTerminatedListener.attach(handler)
                return handler
            }
        }
    }
}

class DbtStudioRunConfigurationEditor : SettingsEditor<DbtStudioRunConfiguration>() {
    private val commandCombo = ComboBox(DbtStudioRunConfigurationFactory.COMMANDS)
    private val argsField = JBTextField()
    private val workDirField = JBTextField()
    private val exeOverrideField = JBTextField()

    override fun resetEditorFrom(s: DbtStudioRunConfiguration) {
        commandCombo.selectedItem = s.subcommand
        argsField.text = s.arguments
        workDirField.text = s.workingDirectory
        exeOverrideField.text = s.explicitExecutable.orEmpty()
    }

    override fun applyEditorTo(s: DbtStudioRunConfiguration) {
        s.subcommand = commandCombo.selectedItem?.toString() ?: "run"
        s.arguments = argsField.text.trim()
        s.workingDirectory = workDirField.text.trim()
        s.explicitExecutable = exeOverrideField.text.trim().takeIf { it.isNotEmpty() }
    }

    override fun createEditor(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent("dbt subcommand:", commandCombo)
        .addLabeledComponent("Arguments (e.g. --select model+):", argsField)
        .addLabeledComponent("Working directory (optional):", workDirField)
        .addLabeledComponent("Executable override (e.g. dbtf, optional):", exeOverrideField)
        .panel
}
