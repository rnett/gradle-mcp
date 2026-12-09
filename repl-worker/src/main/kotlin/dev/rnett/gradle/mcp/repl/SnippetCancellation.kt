package dev.rnett.gradle.mcp.repl

/**
 * One snippet's cancel, made when its request arrives so a cancel that comes before it starts is still its own. A [cancel] from any
 * thread interrupts the snippet while it evaluates, or as soon as its evaluation starts when it comes during compilation, and does
 * nothing once the snippet has finished (design/invariants.md, "A session has one snippet in flight").
 */
class SnippetCancellation {
    private var evaluatingThread: Thread? = null
    private var isCancelled = false
    private var isFinished = false

    @Synchronized
    fun cancel() {
        if (isFinished) return
        isCancelled = true
        evaluatingThread?.interrupt()
    }

    /** Called on the snippet's thread as its evaluation starts, so the compiler itself is never interrupted. */
    @Synchronized
    fun evaluationStarting() {
        val thread = Thread.currentThread()
        evaluatingThread = thread
        if (isCancelled) thread.interrupt()
    }

    /**
     * Called on the snippet's thread once it has ended, and returns whether it was cancelled. Its interrupt is cleared after a
     * later [cancel] can no longer set it, so it never reaches the next snippet.
     */
    fun finish(): Boolean {
        val cancelled = synchronized(this) {
            isFinished = true
            evaluatingThread = null
            isCancelled
        }
        Thread.interrupted()
        return cancelled
    }
}
