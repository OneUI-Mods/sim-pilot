package dev.simpilot

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** 処理をバックグラウンドで直列実行し、待機中のスレッドを解放する。 */
internal object BackgroundExecutors {
    fun serial(
        name: String,
        daemon: Boolean = false,
        idleMillis: Long = 30_000,
        queueCapacity: Int = Int.MAX_VALUE,
    ): ThreadPoolExecutor =
        ThreadPoolExecutor(
                1,
                1,
                idleMillis,
                TimeUnit.MILLISECONDS,
                LinkedBlockingQueue<Runnable>(queueCapacity),
                { task -> Thread(task, name).apply { isDaemon = daemon } },
            )
            .apply { allowCoreThreadTimeOut(true) }
}
