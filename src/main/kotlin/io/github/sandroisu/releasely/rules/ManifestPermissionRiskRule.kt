package io.github.sandroisu.releasely.rules

import io.github.sandroisu.releasely.ReleaseFinding
import io.github.sandroisu.releasely.ReleaseFindingIdentityMetadata
import io.github.sandroisu.releasely.ReleaseFindingSeverity

class ManifestPermissionRiskRule : ReleaseRule {

    override fun evaluate(context: ReleaseRuleContext): List<ReleaseFinding> =
        context.permissions
            .distinct()
            .mapNotNull(::findingFor)

    private fun findingFor(permission: String): ReleaseFinding? =
        when (permission) {
            "android.permission.SYSTEM_ALERT_WINDOW" -> ReleaseFinding(
                ruleId = "manifest.permission.system_alert_window",
                severity = ReleaseFindingSeverity.HIGH,
                title = "Sensitive overlay permission detected",
                description = "The manifest declares SYSTEM_ALERT_WINDOW, which requires strong justification and may affect review and security.",
                evidence = listOf(permission),
                recommendation = "Confirm that drawing over other apps is essential and review the permission's security and store-policy impact.",
                locationPath = null,
                identityMetadata = permissionIdentity(permission)
            )

            "android.permission.ACCESS_BACKGROUND_LOCATION" -> ReleaseFinding(
                ruleId = "manifest.permission.background_location",
                severity = ReleaseFindingSeverity.HIGH,
                title = "Background location permission detected",
                description = "The manifest declares privacy-sensitive background location access.",
                evidence = listOf(permission),
                recommendation = "Verify the background location use case, user disclosure, runtime flow, and store-policy compliance.",
                locationPath = null,
                identityMetadata = permissionIdentity(permission)
            )

            "android.permission.READ_EXTERNAL_STORAGE" -> legacyStorageFinding(permission)
            "android.permission.WRITE_EXTERNAL_STORAGE" -> legacyStorageFinding(permission)
            else -> null
        }

    private fun legacyStorageFinding(permission: String): ReleaseFinding =
        ReleaseFinding(
            ruleId = when (permission) {
                "android.permission.READ_EXTERNAL_STORAGE" -> "manifest.permission.read_external_storage"
                else -> "manifest.permission.write_external_storage"
            },
            severity = ReleaseFindingSeverity.MEDIUM,
            title = "Legacy storage permission detected",
            description = "The manifest declares a legacy storage permission whose behavior depends on targetSdk and scoped storage.",
            evidence = listOf(permission),
            recommendation = "Check whether the permission is still needed for the targetSdk and migrate to scoped storage APIs where possible.",
            locationPath = null,
            identityMetadata = permissionIdentity(permission)
        )

    private fun permissionIdentity(permission: String): ReleaseFindingIdentityMetadata =
        ReleaseFindingIdentityMetadata(
            projectRelativeLocation = ".",
            semanticSubject = "permission:$permission"
        )
}
