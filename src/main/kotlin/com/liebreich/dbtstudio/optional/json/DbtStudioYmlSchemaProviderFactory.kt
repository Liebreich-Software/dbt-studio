// Copyright 2000-2026 JetBrains s.r.o. and contributors.
// Modifications Copyright 2026 Liebreich Software.
// Licensed under the Apache License, Version 2.0 (adapted from JetBrains/intellij-obsolete-plugins/dbt).
package com.liebreich.dbtstudio.optional.json

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.jetbrains.jsonSchema.extension.JsonSchemaFileProvider
import com.jetbrains.jsonSchema.extension.JsonSchemaProviderFactory
import com.jetbrains.jsonSchema.extension.SchemaType
import com.jetbrains.jsonSchema.impl.JsonSchemaVersion
import com.liebreich.dbtstudio.core.DbtProjectScanner
import com.liebreich.dbtstudio.intellij.DbtStudioBundle
import com.liebreich.dbtstudio.intellij.DbtStudioProjectService

class DbtStudioYmlSchemaProviderFactory : JsonSchemaProviderFactory, DumbAware {
    override fun getProviders(project: Project): MutableList<JsonSchemaFileProvider> =
        mutableListOf(DbtProjectYmlSchemaProvider, DbtModelYmlSchemaProvider(project))
}

object DbtProjectYmlSchemaProvider : JsonSchemaFileProvider {
    override fun isAvailable(file: VirtualFile): Boolean = file.name == DbtProjectScanner.DBT_PROJECT_FILE
    override fun getName(): String = DbtStudioBundle.message("dbt.studio.schema.project")
    override fun getSchemaFile(): VirtualFile? =
        JsonSchemaProviderFactory.getResourceFile(javaClass, "/schemas/dbt_project_yml_schema.json")
    override fun getSchemaType(): SchemaType = SchemaType.schema
    override fun getSchemaVersion(): JsonSchemaVersion = JsonSchemaVersion.SCHEMA_7
}

class DbtModelYmlSchemaProvider(private val project: Project) : JsonSchemaFileProvider {
    override fun isAvailable(file: VirtualFile): Boolean {
        val name = file.name
        if (name != "schema.yml" && name != "properties.yml" && !name.endsWith("_schema.yml")) {
            return false
        }
        val boundary = DbtProjectScanner.pathOfOrNull(project.basePath)?.toAbsolutePath()?.normalize()
        return DbtStudioProjectService.hasDbtProjectAncestorVfs(file, boundary)
    }

    override fun getName(): String = DbtStudioBundle.message("dbt.studio.schema.model")
    override fun getSchemaFile(): VirtualFile? =
        JsonSchemaProviderFactory.getResourceFile(javaClass, "/schemas/dbt_model_yml_schema.json")
    override fun getSchemaType(): SchemaType = SchemaType.schema
    override fun getSchemaVersion(): JsonSchemaVersion = JsonSchemaVersion.SCHEMA_7
}
