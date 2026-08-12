package io.github.sandroisu.releasely

import io.github.sandroisu.releasely.rules.ReleaseRuleEvaluator
import io.github.sandroisu.releasely.scanners.manifrest.ManifestComponentScanResult
import io.github.sandroisu.releasely.scanners.manifrest.ManifestComponentScanner
import io.github.sandroisu.releasely.scanners.manifrest.ManifestPermissionScanResult
import io.github.sandroisu.releasely.scanners.manifrest.ManifestPermissionScanner
import java.nio.file.Path

data class ProjectScanSnapshot(
    val project: ProjectDetectionResult,
    val gradleScan: GradleAndroidConfigScanResult,
    val permissionScan: ManifestPermissionScanResult,
    val componentScan: ManifestComponentScanResult,
    val findings: List<ReleaseFinding>
)

class ProjectSnapshotScanner(
    private val projectDetector: ProjectDetector = ProjectDetector(),
    private val gradleScanner: GradleAndroidConfigScanner = GradleAndroidConfigScanner(),
    private val permissionScanner: ManifestPermissionScanner = ManifestPermissionScanner(),
    private val componentScanner: ManifestComponentScanner = ManifestComponentScanner(),
    private val ruleEvaluator: ReleaseRuleEvaluator = ReleaseRuleEvaluator()
) {

    fun scan(projectRoot: Path): ProjectScanSnapshot {
        val project = projectDetector.detect(projectRoot)
        val gradleScan = gradleScanner.scan(project.gradleFiles)
        val permissionScan = permissionScanner.scan(project.manifestFiles)
        val componentScan = componentScanner.scan(project.manifestFiles)
        val findings = ruleEvaluator.evaluate(
            projectPath = project.path,
            permissions = permissionScan.permissions,
            manifestComponents = componentScan.components,
            gradleAndroidConfigs = gradleScan.configs
        )

        return ProjectScanSnapshot(
            project = project,
            gradleScan = gradleScan,
            permissionScan = permissionScan,
            componentScan = componentScan,
            findings = findings
        )
    }
}
