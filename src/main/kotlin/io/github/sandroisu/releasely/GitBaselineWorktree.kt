package io.github.sandroisu.releasely

import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

class BaselineAuditException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

class GitBaselineWorktree {

    fun <T> withProjectAtRevision(
        currentProjectRoot: Path,
        revision: String,
        operation: (Path) -> T
    ): T {
        val projectRoot = try {
            currentProjectRoot.toRealPath()
        } catch (failure: Exception) {
            throw BaselineAuditException(
                "Unable to resolve current project path $currentProjectRoot",
                failure
            )
        }
        val repositoryRoot = resolveRepositoryRoot(projectRoot)
        if (!projectRoot.startsWith(repositoryRoot)) {
            throw BaselineAuditException(
                "Project path $projectRoot is outside Git repository root $repositoryRoot"
            )
        }

        val relativeProjectPath = repositoryRoot.relativize(projectRoot)
        val existingSubmoduleConfigKeys = submoduleConfigKeys(repositoryRoot)
        val temporaryRoot = try {
            Files.createTempDirectory("releasely-baseline-")
        } catch (failure: Exception) {
            throw BaselineAuditException("Unable to create temporary baseline directory", failure)
        }
        val worktreeRoot = temporaryRoot.resolve("worktree")
        var propagatedFailure: Throwable? = null

        try {
            val addResult = runGit(
                repositoryRoot,
                "worktree",
                "add",
                "--detach",
                "--quiet",
                worktreeRoot.toString(),
                revision
            )
            if (addResult.exitCode != 0) {
                throw BaselineAuditException(
                    addResult.output.trim().ifEmpty {
                        "Unable to materialize baseline revision $revision"
                    }
                )
            }

            val submoduleArguments = buildList {
                if (isFileProtocolExplicitlyAllowed(repositoryRoot)) {
                    add("-c")
                    add("protocol.file.allow=always")
                }
                add("submodule")
                add("update")
                add("--init")
                add("--recursive")
            }
            val submoduleResult = runGit(worktreeRoot, *submoduleArguments.toTypedArray())
            if (submoduleResult.exitCode != 0) {
                throw BaselineAuditException(
                    "Unable to materialize submodules for baseline revision $revision" +
                        submoduleResult.output.trim().let { details ->
                            if (details.isEmpty()) "" else ": $details"
                        }
                )
            }

            val baselineProjectRoot = worktreeRoot.resolve(relativeProjectPath).normalize()
            if (!Files.isDirectory(baselineProjectRoot)) {
                throw BaselineAuditException(
                    "Project path ${relativeProjectPath.toGitPath()} does not exist at baseline revision $revision"
                )
            }

            return operation(baselineProjectRoot)
        } catch (failure: Throwable) {
            val baselineFailure = if (failure is BaselineAuditException) {
                failure
            } else {
                BaselineAuditException(
                    "Unable to scan project at baseline revision $revision: ${failure.message ?: failure::class.simpleName}",
                    failure
                )
            }
            propagatedFailure = baselineFailure
            throw baselineFailure
        } finally {
            try {
                cleanup(
                    repositoryRoot,
                    temporaryRoot,
                    worktreeRoot,
                    existingSubmoduleConfigKeys
                )
            } catch (cleanupFailure: Throwable) {
                if (propagatedFailure != null) {
                    propagatedFailure.addSuppressed(cleanupFailure)
                } else {
                    throw cleanupFailure
                }
            }
        }
    }

    private fun resolveRepositoryRoot(projectRoot: Path): Path {
        val result = runGit(projectRoot, "rev-parse", "--show-toplevel")
        if (result.exitCode != 0) {
            throw BaselineAuditException(
                result.output.trim().ifEmpty {
                    "Unable to find Git repository containing $projectRoot"
                }
            )
        }
        return try {
            Path.of(result.output.trim()).toRealPath()
        } catch (failure: Exception) {
            throw BaselineAuditException("Unable to resolve Git repository root", failure)
        }
    }

    private fun cleanup(
        repositoryRoot: Path,
        temporaryRoot: Path,
        worktreeRoot: Path,
        existingSubmoduleConfigKeys: Set<String>
    ) {
        var cleanupFailure: BaselineAuditException? = null
        try {
            if (isRegisteredWorktree(repositoryRoot, worktreeRoot)) {
                val removeResult = runGit(
                    repositoryRoot,
                    "worktree",
                    "remove",
                    "--force",
                    "--force",
                    worktreeRoot.toString()
                )
                if (removeResult.exitCode != 0) {
                    cleanupFailure = BaselineAuditException(
                        removeResult.output.trim().ifEmpty {
                            "Unable to remove temporary baseline worktree $worktreeRoot"
                        }
                    )
                }
            }
        } catch (failure: Throwable) {
            cleanupFailure = if (failure is BaselineAuditException) {
                failure
            } else {
                BaselineAuditException("Unable to inspect or remove temporary baseline worktree", failure)
            }
        }

        try {
            removeNewSubmoduleConfigKeys(repositoryRoot, existingSubmoduleConfigKeys)
        } catch (failure: BaselineAuditException) {
            if (cleanupFailure == null) {
                cleanupFailure = failure
            } else {
                cleanupFailure.addSuppressed(failure)
            }
        }

        try {
            deleteRecursively(temporaryRoot)
        } catch (failure: Exception) {
            val deletionFailure = BaselineAuditException(
                "Unable to delete temporary baseline directory $temporaryRoot",
                failure
            )
            if (cleanupFailure == null) {
                cleanupFailure = deletionFailure
            } else {
                cleanupFailure.addSuppressed(deletionFailure)
            }
        }

        cleanupFailure?.let { throw it }
    }

    private fun isRegisteredWorktree(repositoryRoot: Path, worktreeRoot: Path): Boolean {
        val listResult = runGit(repositoryRoot, "worktree", "list", "--porcelain", "-z")
        if (listResult.exitCode != 0) {
            throw BaselineAuditException(
                listResult.output.trim().ifEmpty {
                    "Unable to inspect Git worktrees during baseline cleanup"
                }
            )
        }

        val expectedPath = worktreeRoot.toAbsolutePath().normalize()
        return listResult.output
            .split('\u0000')
            .asSequence()
            .filter { it.startsWith("worktree ") }
            .map { Path.of(it.removePrefix("worktree ")).toAbsolutePath().normalize() }
            .any { it == expectedPath }
    }

    private fun isFileProtocolExplicitlyAllowed(repositoryRoot: Path): Boolean {
        val configResult = runGit(repositoryRoot, "config", "--get", "protocol.file.allow")
        return configResult.exitCode == 0 && configResult.output.trim().equals("always", ignoreCase = true)
    }

    private fun submoduleConfigKeys(repositoryRoot: Path): Set<String> {
        val configResult = runGit(
            repositoryRoot,
            "config",
            "--local",
            "--name-only",
            "--get-regexp",
            "^submodule\\."
        )
        if (configResult.exitCode == 1) {
            return emptySet()
        }
        if (configResult.exitCode != 0) {
            throw BaselineAuditException(
                configResult.output.trim().ifEmpty {
                    "Unable to inspect Git submodule configuration"
                }
            )
        }
        return configResult.output.lineSequence().filter(String::isNotBlank).toSet()
    }

    private fun removeNewSubmoduleConfigKeys(
        repositoryRoot: Path,
        existingSubmoduleConfigKeys: Set<String>
    ) {
        val addedConfigKeys = submoduleConfigKeys(repositoryRoot) - existingSubmoduleConfigKeys
        addedConfigKeys.forEach { configKey ->
            val unsetResult = runGit(
                repositoryRoot,
                "config",
                "--local",
                "--unset-all",
                configKey
            )
            if (unsetResult.exitCode != 0) {
                throw BaselineAuditException(
                    unsetResult.output.trim().ifEmpty {
                        "Unable to remove temporary Git submodule configuration $configKey"
                    }
                )
            }
        }
    }

    private fun deleteRecursively(root: Path) {
        if (!Files.exists(root)) {
            return
        }
        Files.walk(root).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }

    private fun runGit(workingDirectory: Path, vararg arguments: String): GitCommandResult =
        try {
            val process = ProcessBuilder(listOf("git", "-C", workingDirectory.toString()) + arguments)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
            val exitCode = process.waitFor()
            GitCommandResult(exitCode = exitCode, output = output)
        } catch (failure: Exception) {
            throw BaselineAuditException("Unable to run Git in $workingDirectory", failure)
        }

    private fun Path.toGitPath(): String =
        joinToString("/") { pathPart -> pathPart.toString() }.ifEmpty { "." }

    private data class GitCommandResult(
        val exitCode: Int,
        val output: String
    )
}
