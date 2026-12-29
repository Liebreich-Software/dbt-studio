// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.intellij

import com.intellij.ide.BrowserUtil
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.LicensingFacade
import com.liebreich.dbtstudio.core.LicensePolicy

/**
 * Zero-egress local JetBrains Marketplace Freemium license inspector for PLIEBREICHDBT.
 * Never performs network calls and never shows blocking dialogs during IDE startup.
 */
object DbtStudioLicenseGuard {

    const val ACTIVATION_CTA_TEXT = "Start 14-Day Pro Trial / Manage License…"

    fun inspectState(): LicensePolicy.LicenseState {
        val facade = LicensingFacade.getInstance()
            ?: return LicensePolicy.evaluateStamp(facadePresent = false, confirmationStamp = null)
        val stamp = facade.getConfirmationStamp(LicensePolicy.PRODUCT_CODE)
        val expirationMs = facade.getExpirationDate(LicensePolicy.PRODUCT_CODE)?.time
        val isIdeEval = try { facade.isEvaluationLicense } catch (_: Throwable) { false }
        return LicensePolicy.evaluateStamp(
            facadePresent = true,
            confirmationStamp = stamp,
            expirationDateMs = expirationMs,
            nowMs = System.currentTimeMillis(),
            expectedMachineId = null,
            isIdeEvaluation = isIdeEval
        )
    }

    fun isAllowed(feature: LicensePolicy.Feature): Boolean =
        LicensePolicy.isFeatureAllowed(feature, inspectState())

    fun isProUnlocked(): Boolean =
        isAllowed(LicensePolicy.Feature.STATE_IMPACT_VIEW)

    /**
     * Opens IntelliJ's native plugin license/trial dialog (`RegisterPlugins`, fallback `Register`)
     * with `dbt Studio` (`PLIEBREICHDBT`) pre-selected via official JetBrains `DataContext` keys
     * (`register.product-descriptor.code` and `register.message`).
     * Falls back gracefully to a clear notification directing to `Help -> Manage Subscriptions...`.
     */
    fun openLicenseDialog(project: Project, message: String? = null) {
        if (project.isDisposed) return
        val actionManager = ActionManager.getInstance()
        val registerAction = actionManager.getAction("RegisterPlugins")
            ?: actionManager.getAction("Register")
        val dialogMessage = message
            ?: "Start a 14-day trial or activate a license for dbt Studio (${LicensePolicy.PRODUCT_CODE}) to unlock State Impact View, Slim-CI Builder, and Compiled-SQL Diff."
        if (registerAction != null) {
            try {
                ActionUtil.performAction(
                    registerAction,
                    AnActionEvent.createEvent(
                        asRegisterDataContext(LicensePolicy.PRODUCT_CODE, dialogMessage),
                        Presentation(),
                        "",
                        ActionUiKind.NONE,
                        null
                    )
                )
                return
            } catch (_: Throwable) {
                // Fall through to notification
            }
        }
        NotificationGroupManager.getInstance()
            .getNotificationGroup("dbt Studio")
            .createNotification(
                "Manage dbt Studio License",
                "Open Help -> Manage Subscriptions... -> Plugins -> dbt Studio (${LicensePolicy.PRODUCT_CODE}) to start your trial or activate a license.",
                NotificationType.INFORMATION
            )
            .notify(project)
    }

    private fun asRegisterDataContext(productCode: String, message: String?): DataContext = DataContext { dataId ->
        when (dataId) {
            "register.product-descriptor.code" -> productCode
            "register.message" -> message
            else -> null
        }
    }

    fun showProGateDialog(project: Project, feature: LicensePolicy.Feature) {
        if (project.isDisposed) return
        val choice = Messages.showDialog(
            project,
            "${feature.displayName} is part of dbt Studio Pro.\n\n${LicensePolicy.proGateSummaryText()}",
            "dbt Studio Pro (${LicensePolicy.PRODUCT_CODE})",
            arrayOf(ACTIVATION_CTA_TEXT, "Learn More / Pricing", "Close"),
            0,
            Messages.getInformationIcon()
        )
        when (choice) {
            0 -> openLicenseDialog(
                project,
                "${feature.displayName} requires a dbt Studio Pro trial or license (${LicensePolicy.PRODUCT_CODE})."
            )
            1 -> BrowserUtil.browse(LicensePolicy.PRODUCT_URL)
        }
    }
}
