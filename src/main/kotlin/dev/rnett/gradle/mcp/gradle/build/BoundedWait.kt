package dev.rnett.gradle.mcp.gradle.build

import dev.rnett.gradle.mcp.gradle.BuildId

/**
 * What a call gets from waiting, up to its client's bound, on a Gradle run it started: what it made of the finished run,
 * or the run's Build ID when the run outlasted the bound and was left running.
 */
sealed interface BoundedWait<out T> {
    data class Finished<out T>(val value: T) : BoundedWait<T>
    data class HandedOff(val buildId: BuildId) : BoundedWait<Nothing>
}
