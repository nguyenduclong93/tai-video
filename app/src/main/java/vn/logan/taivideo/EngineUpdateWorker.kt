package vn.logan.taivideo

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

class EngineUpdateWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result = try {
        Engine.update(applicationContext); Result.success()
    } catch (_: Exception) { Result.retry() }
}
