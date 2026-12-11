package dev.rnett.gradle.mcp.dependencies

import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.model.GradleDependencyReport
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.build.BoundedWait
import dev.rnett.gradle.mcp.gradle.build.EffectiveGradleUserHomeResolver
import dev.rnett.gradle.mcp.tools.GradlePathUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The reports Gradle made for `inspect_dependencies`, kept for each project root, which answer a later question they cover for as long as
 * the build's files match the snapshot taken before the report's run. Each question still runs Gradle when no kept report can answer it,
 * and a question with an update check always does, unless it's a later page of exactly the question that made the report.
 */
class KeptDependencyReports(
    private val dependencyService: GradleDependencyService,
    private val gradleUserHome: () -> Path = { EffectiveGradleUserHomeResolver().resolve().path }
) {
    /**
     * @property keptReportStartedAt when the run of the kept report that answered started, or null when Gradle ran for this answer.
     */
    class Answer(val report: GradleDependencyReport, val keptReportStartedAt: Instant?)

    private class KeptReport(
        /** Normalized, or null for every project of the build. */
        val projectPath: String?,
        val options: DependencyRequestOptions,
        val question: Any,
        val printed: PrintedDependencyReport,
        val snapshot: BuildFilesSnapshot,
        val startedAt: Instant,
        var lastUsed: Instant
    )

    // Most recently used first. Guarded by itself; nothing suspends while holding it.
    private val reportsByRoot = HashMap<Path, MutableList<KeptReport>>()

    /**
     * Answers from a kept report that covers the question, or runs Gradle and keeps its report.
     * Two calls that both find nothing to answer from each run Gradle.
     *
     * @param projectPath the project to report, or null for every project of the build
     * @param question the whole question as the agent asked it, pagination and `fresh` aside: a later page of a question with an update check
     *   is answered from the report its first page made only when this is equal
     * @param isLaterPage whether the question asks for a page after the first
     * @param handOffAfter how long to wait on Gradle before returning its run's Build ID, keeping nothing, or null to wait until it finishes
     */
    context(progress: ProgressReporter)
    suspend fun answer(
        projectRoot: GradleProjectRoot,
        projectPath: String?,
        options: DependencyRequestOptions,
        question: Any,
        isLaterPage: Boolean,
        handOffAfter: Duration?
    ): BoundedWait<Answer> {
        val root = GradlePathUtils.getExistingDirPath(projectRoot)
        val normalizedPath = projectPath?.let(DefaultGradleDependencyService::normalizeProjectPath)
        // Taken before Gradle starts, so an edit made while it runs leaves the new report stale at once.
        val snapshot = withContext(Dispatchers.IO) { BuildFilesSnapshot.take(root, gradleUserHome()) }

        if (!options.fresh) {
            for (kept in reportsMatching(root, snapshot)) {
                if (!kept.covers(normalizedPath, options, question, isLaterPage)) continue
                val printed = kept.printed.narrowedTo(kept.projectPath, kept.options, normalizedPath, options) ?: continue
                val report = narrowDependencyReport(printed, options)
                markUsed(root, kept)
                return BoundedWait.Finished(Answer(report, kept.startedAt))
            }
        }

        val startedAt = Clock.System.now()
        val printed = when (val run = dependencyService.runDependencyReport(projectRoot, projectPath, options, handOffAfter)) {
            is BoundedWait.HandedOff -> return run
            is BoundedWait.Finished -> run.value
        }
        keep(root, KeptReport(normalizedPath, options, question, printed, snapshot, startedAt, Clock.System.now()))
        return BoundedWait.Finished(Answer(narrowDependencyReport(printed.report, options), null))
    }

    private fun KeptReport.covers(projectPath: String?, options: DependencyRequestOptions, question: Any, isLaterPage: Boolean): Boolean {
        val printedFor = this.options
        return (this.projectPath == null || this.projectPath == projectPath) &&
            (printedFor.configuration == null || printedFor.configuration == options.configuration) &&
            (printedFor.sourceSet == null || printedFor.sourceSet == options.sourceSet) &&
            (!options.printsBuildscript() || printedFor.printsBuildscript()) &&
            (!printedFor.onlyDirect || options.onlyDirect) &&
            (printedFor.dependency == null || printedFor.dependency == options.dependency) &&
            // Release data is current when asked for: only the later pages of a question come from its check.
            (!options.checkUpdates || (isLaterPage && this.question == question))
    }

    /** Whether the init script prints the plugins' configurations for these options, as it prints the plugins' source set. */
    private fun DependencyRequestOptions.printsBuildscript(): Boolean =
        (configuration == null && sourceSet == null && !excludeBuildscript) || sourceSet == "buildscript" || configuration?.startsWith("buildscript:") == true

    private fun reportsMatching(root: Path, snapshot: BuildFilesSnapshot): List<KeptReport> = synchronized(reportsByRoot) {
        dropUnused()
        val reports = reportsByRoot[root] ?: return emptyList()
        reports.removeAll { it.snapshot != snapshot }
        reports.toList()
    }

    private fun markUsed(root: Path, kept: KeptReport) {
        synchronized(reportsByRoot) {
            kept.lastUsed = Clock.System.now()
            val reports = reportsByRoot[root] ?: return
            if (reports.remove(kept)) reports.add(0, kept)
        }
    }

    private fun keep(root: Path, report: KeptReport): Unit = synchronized(reportsByRoot) {
        val reports = reportsByRoot.getOrPut(root) { mutableListOf() }
        // The same request asked again replaces its report.
        reports.removeAll {
            it.snapshot != report.snapshot || (it.projectPath == report.projectPath && it.options.copy(fresh = false) == report.options.copy(fresh = false))
        }
        reports.add(0, report)
        while (reports.size > MAX_REPORTS_PER_ROOT) reports.removeAt(reports.lastIndex)
    }

    private fun dropUnused() {
        val cutoff = Clock.System.now() - UNUSED_REPORT_TTL
        reportsByRoot.values.forEach { reports -> reports.removeAll { it.lastUsed < cutoff } }
        reportsByRoot.values.removeAll { it.isEmpty() }
    }

    private companion object {
        const val MAX_REPORTS_PER_ROOT = 4
        val UNUSED_REPORT_TTL = 30.minutes
    }
}
