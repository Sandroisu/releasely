package io.github.sandroisu.releasely

import java.nio.file.Path

data class ReleaseFindingIdentityMetadata(
    val projectRelativeLocation: String,
    val semanticSubject: String
)

data class FindingIdentity(
    val ruleId: String,
    val projectRelativeLocation: String,
    val semanticSubject: String
)

class FindingDiffer {

    fun subtract(
        currentFindings: List<ReleaseFinding>,
        baselineFindings: List<ReleaseFinding>
    ): List<ReleaseFinding> {
        val remainingBaselineIdentities = baselineFindings
            .groupingBy(ReleaseFinding::stableIdentity)
            .eachCount()
            .toMutableMap()

        return currentFindings.filter { currentFinding ->
            val identity = currentFinding.stableIdentity()
            val baselineCount = remainingBaselineIdentities[identity] ?: 0
            if (baselineCount == 0) {
                true
            } else {
                if (baselineCount == 1) {
                    remainingBaselineIdentities.remove(identity)
                } else {
                    remainingBaselineIdentities[identity] = baselineCount - 1
                }
                false
            }
        }
    }
}

fun ReleaseFinding.stableIdentity(): FindingIdentity {
    val metadata = requireNotNull(identityMetadata) {
        "Finding $ruleId does not declare stable identity metadata"
    }
    return FindingIdentity(
        ruleId = ruleId,
        projectRelativeLocation = metadata.projectRelativeLocation,
        semanticSubject = metadata.semanticSubject
    )
}

fun Path.normalizedRelativeTo(projectRoot: Path): String {
    val normalizedRoot = projectRoot.toAbsolutePath().normalize()
    val normalizedPath = toAbsolutePath().normalize()
    require(normalizedPath.startsWith(normalizedRoot)) {
        "Path $normalizedPath is outside project root $normalizedRoot"
    }
    val relativePath = normalizedRoot.relativize(normalizedPath)
    return relativePath.joinToString("/") { pathPart -> pathPart.toString() }
        .ifEmpty { "." }
}
