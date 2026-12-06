package vn.logan.taivideo

import android.app.Application
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Lịch nền: mỗi ngày cập nhật yt-dlp một lần khi có mạng (Seal chỉ kiểm khi mở app, mặc định mỗi tuần).
        val req = PeriodicWorkRequestBuilder<EngineUpdateWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this)
            .enqueueUniquePeriodicWork("engine-update", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}
