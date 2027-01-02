package com.fergusonconsultancy.solco

import android.os.Process
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.ForkJoinPool

/**
 * Where Settings has its pictures painted (2 Jan 2027). Sand drawn grain by grain takes a moment, and on the
 * screen's own thread a page of it stopped the page from answering. So the live view, the tiles and the picture
 * made ready for the whole screen are painted here, by fewer hands than the phone has, and the page never waits.
 */
object Bench {
    private fun hands(name: String, n: Int) = ForkJoinPool(n, { p ->
        ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(p).apply { this.name = "solco-$name-$poolIndex"; priority = Thread.MIN_PRIORITY }
    }, null, true)
    private val cores = Runtime.getRuntime().availableProcessors()
    private val near = hands("bench", (cores - 2).coerceIn(2, 6))
    private val far = hands("warm", 2)
    private fun line(name: String) = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "solco-$name").apply { isDaemon = true } }
    private val previews = line("preview")
    private val tiles = line("tiles")

    /** The live view: one picture at a time. */
    fun preview(f: () -> Unit) = previews.execute { on(near, f) }
    /** The tiles, in the order they are met. */
    fun tile(f: () -> Unit) = tiles.execute { on(near, f) }
    /** Work nobody is looking at yet, by two hands only. */
    fun quietly(f: () -> Unit) = on(far, f)

    private fun on(pool: ForkJoinPool, f: () -> Unit) {
        runCatching { pool.submit(Callable { f() }).get() }.onFailure { android.util.Log.w("Solco", "bench", it) }
    }
}
