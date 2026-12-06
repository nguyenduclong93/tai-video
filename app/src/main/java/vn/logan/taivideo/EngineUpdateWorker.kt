package vn.logan.taivideo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Worker
import androidx.work.WorkerParameters

/** Chạy ngầm mỗi ngày: cập nhật yt-dlp, và báo thông báo nếu có bản app mới (bấm vào là mở app để cài). */
class EngineUpdateWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val engineOk = try { Engine.update(applicationContext); true } catch (_: Exception) { false }
        try {
            val l = AppUpdater.latest()
            if (l != null && l.code > AppUpdater.currentCode(applicationContext)) notifyNewApp(l)
        } catch (_: Exception) { }
        return if (engineOk) Result.success() else Result.retry()
    }

    private fun notifyNewApp(l: AppUpdater.Latest) {
        val ctx = applicationContext
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("app-update", "Bản app mới", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_INSTALL, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(ctx, 7, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(7, Notification.Builder(ctx, "app-update")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Có bản Tải Video ${l.name}")
            .setContentText("Bấm để cài bản mới")
            .setContentIntent(pi).setAutoCancel(true).build())
    }
}
