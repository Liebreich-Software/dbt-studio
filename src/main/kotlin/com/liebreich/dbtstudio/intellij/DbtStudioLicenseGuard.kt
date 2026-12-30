// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.intellij

import com.intellij.ide.BrowserUtil
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.LicensingFacade
import com.liebreich.dbtstudio.core.LicensePolicy
import java.awt.event.InputEvent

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
            if (dispatchRegisterAction(registerAction, asRegisterDataContext(LicensePolicy.PRODUCT_CODE, dialogMessage))) {
                return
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

    /**
     * Cross-version dispatcher covering IntelliJ Platform 2024.2 (build 242) through 2026.3+ (build 263+):
     * - 252+: official `AnActionEvent.createEvent(..., ActionUiKind.NONE, null)` + `ActionUtil.performAction`
     * - 242..251: `ActionUtil.invokeAction(action, dataContext, "", null, null)` (never calls @OverrideOnly actionPerformed directly)
     */
    private fun dispatchRegisterAction(action: AnAction, dataContext: DataContext): Boolean {
        val presentation = Presentation()
        val event: AnActionEvent? = createCrossVersionActionEvent(dataContext, presentation)
        return try {
            val actionUtilCls = Class.forName("com.intellij.openapi.actionSystem.ex.ActionUtil")
            if (event != null) {
                try {
                    val performMethod = actionUtilCls.getMethod("performAction", AnAction::class.java, AnActionEvent::class.java)
                    performMethod.invoke(null, action, event)
                    return true
                } catch (_: NoSuchMethodException) {
                    // Fall through to cross-version ActionUtil.invokeAction (242..251)
                }
            }
            val invokeMethod = actionUtilCls.getMethod(
                "invokeAction",
                AnAction::class.java,
                DataContext::class.java,
                String::class.java,
                InputEvent::class.java,
                Runnable::class.java
            )
            invokeMethod.invoke(null, action, dataContext, "", null, null)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun createCrossVersionActionEvent(dataContext: DataContext, presentation: Presentation): AnActionEvent? {
        try {
            val uiKindCls = Class.forName("com.intellij.openapi.actionSystem.ActionUiKind")
            val noneField = uiKindCls.getField("NONE").get(null)
            val createEvent = AnActionEvent::class.java.getMethod(
                "createEvent",
                DataContext::class.java,
                Presentation::class.java,
                String::class.java,
                uiKindCls,
                InputEvent::class.java
            )
            val ev = createEvent.invoke(null, dataContext, presentation, "", noneField, null)
            if (ev is AnActionEvent) return ev
        } catch (_: ReflectiveOperationException) {
            // Fall through to 242-compatible factory
        } catch (_: Throwable) {
            return null
        }
        return try {
            val legacy = AnActionEvent::class.java.getMethod(
                "createFromDataContext",
                String::class.java,
                Presentation::class.java,
                DataContext::class.java
            )
            legacy.invoke(null, "", presentation, dataContext) as? AnActionEvent
        } catch (_: Throwable) {
            null
        }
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
