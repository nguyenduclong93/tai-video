package vn.logan.taivideo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tải từng link một (hàng đợi), hiện tiến độ trên thanh thông báo,
 * lưu file vào Download/DaKhuc và đưa nút "Gửi" để chia sẻ sang Claude.
 */
class DownloadService : Service() {

    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_FORMAT = "format"
        private const val EXTRA_AUDIO = "audio"
        private const val CH_PROGRESS = "progress"
        private const val CH_DONE = "done"
        private const val FG_ID = 1
        private val nextId = AtomicInteger(100)
        const val FOLDER = "DaKhuc"

        // Ưu tiên H.264 + âm thanh m4a để máy nào cũng mở được; không có thì lấy bản tốt nhất ≤ độ phân giải đã chọn.
        fun videoFormat(h: Int) = "bv*[height=$h][vcodec^=avc1]+ba[ext=m4a]/bv*[height=$h]+ba/" +
            "bv*[height<=$h][vcodec^=avc1]+ba[ext=m4a]/bv*[height<=$h]+ba/b[height<=$h]/b"
        const val AUDIO_FORMAT = "ba[ext=m4a]/ba"

        fun start(ctx: Context, url: String, format: String = videoFormat(1080), audioOnly: Boolean = false) {
            val i = Intent(ctx, DownloadService::class.java)
                .putExtra(EXTRA_URL, url).putExtra(EXTRA_FORMAT, format).putExtra(EXTRA_AUDIO, audioOnly)
            ctx.startForegroundService(i)
        }
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val pending = AtomicInteger(0)
    private lateinit var nm: NotificationManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_PROGRESS, "Đang tải", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_DONE, "Tải xong", NotificationManager.IMPORTANCE_DEFAULT))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(FG_ID, progressNote("Chuẩn bị tải…", -1), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val url = intent?.getStringExtra(EXTRA_URL)
        if (url == null) {
            if (pending.get() == 0) stopSelf()
            return START_NOT_STICKY
        }
        val format = intent!!.getStringExtra(EXTRA_FORMAT) ?: videoFormat(1080)
        val audioOnly = intent.getBooleanExtra(EXTRA_AUDIO, false)
        pending.incrementAndGet()
        worker.execute {
            try { runJob(url, format, audioOnly) } finally {
                if (pending.decrementAndGet() == 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun runJob(url: String, format: String, audioOnly: Boolean) {
        val stamp = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())
        try {
            Engine.init(this)
            Engine.updateIfStale(this)
            val files = try {
                download(url, format, audioOnly)
            } catch (first: Exception) {
                // Trang nguồn hay đổi cách chặn: cập nhật yt-dlp rồi thử lại đúng một lần.
                updateProgress("Lỗi, đang cập nhật trình tải rồi thử lại…", -1)
                try { Engine.update(this) } catch (_: Exception) { throw first }
                download(url, format, audioOnly)
            }
            val saved = files.map { saveToDownloads(it) to it }
            files.firstOrNull()?.parentFile?.deleteRecursively()
            val label = if (files.size == 1) files[0].name else "${files.size} tệp · ${files[0].name}"
            notifyDone(label, saved.map { it.first }, saved.map { mimeOf(it.second) })
            History.add(this, "$stamp  ✓ $label")
        } catch (e: Exception) {
            val reason = shortReason(e)
            notifyError(url, reason)
            History.add(this, "$stamp  ✗ $url  ($reason)")
        }
    }

    /** Tải về thư mục tạm riêng của app, trả về các tệp đã tải (Instagram có thể nhiều ảnh/video). */
    private fun download(url: String, format: String, audioOnly: Boolean): List<File> {
        val ig = Links.isInstagram(url)
        val dir = File(cacheDir, "job-${System.currentTimeMillis()}").apply { mkdirs() }
        val req = YoutubeDLRequest(url).apply {
            addOption("-f", format)
            if (!audioOnly) addOption("--merge-output-format", "mp4")
            addOption("--no-mtime")
            // Gắn link gốc ẩn vào thông tin của file (thẻ purl/comment), để sau này mở lại video gốc.
            addOption("--embed-metadata")
            addOption("--parse-metadata", "webpage_url:%(meta_comment)s")
            addOption("--parse-metadata", "webpage_url:%(meta_purl)s")
            if (ig) {
                // Bài Instagram có thể là ảnh, reel hoặc album: ảnh không có "định dạng video",
                // nên lấy ảnh gốc qua thumbnail lớn nhất (cách yt-dlp trả về ảnh của bài).
                addOption("--ignore-no-formats-error")
                addOption("--write-thumbnail")
                addOption("--convert-thumbnails", "jpg")
                addOption("-o", File(dir, "IG %(channel,uploader|insta)s [%(id)s].%(ext)s").absolutePath)
            } else {
                addOption("--no-playlist")
                addOption("-o", File(dir, "%(title).80B [%(id)s].%(ext)s").absolutePath)
            }
        }
        Engine.use {
            YoutubeDL.getInstance().execute(req, null) { progress, _, _ ->
                updateProgress("Đang tải ${progress.toInt().coerceIn(0, 100)}%", progress.toInt())
            }
        }
        val all = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
            ?: emptyList()
        val out = if (ig) {
            // Video đã có thì bỏ ảnh bìa của nó; ảnh nào không có video cùng tên chính là ảnh của bài.
            val videoBases = all.filter { it.extension != "jpg" }.map { it.nameWithoutExtension }.toSet()
            all.filter { it.extension != "jpg" || it.nameWithoutExtension !in videoBases }
                .filter { it.extension in setOf("mp4", "jpg", "m4a", "webm") }
                .sortedBy { it.name }
        } else {
            listOfNotNull(all.maxByOrNull { it.length() })
        }
        if (out.isEmpty()) throw IllegalStateException("Tải xong nhưng không thấy file")
        return out
    }

    /** Chép vào Download/DaKhuc qua MediaStore (không cần xin quyền bộ nhớ). */
    private fun saveToDownloads(src: File): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, src.name)
            put(MediaStore.Downloads.MIME_TYPE, mimeOf(src))
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Không ghi được vào thư mục Download")
        contentResolver.openOutputStream(uri)!!.use { out -> src.inputStream().use { it.copyTo(out) } }
        values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
        contentResolver.update(uri, values, null, null)
        return uri
    }

    private fun mimeOf(f: File) = when (f.extension.lowercase()) {
        "m4a" -> "audio/mp4"; "jpg", "jpeg" -> "image/jpeg"; "webm" -> "video/webm"; "opus" -> "audio/ogg"; "mp3" -> "audio/mpeg"; else -> "video/mp4"
    }

    private fun shortReason(e: Exception): String {
        val msg = (e.message ?: e.javaClass.simpleName).lines().lastOrNull { it.contains("ERROR") }
            ?: (e.message ?: e.javaClass.simpleName).lines().first()
        return msg.replace("ERROR: ", "").take(160)
    }

    // ---------- Thông báo ----------

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun progressNote(text: String, pct: Int): Notification =
        Notification.Builder(this, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Tải Video")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openAppIntent())
            .apply { if (pct in 0..100) setProgress(100, pct, false) else setProgress(0, 0, true) }
            .build()

    private var lastPct = -2
    private fun updateProgress(text: String, pct: Int) {
        if (pct == lastPct) return
        lastPct = pct
        nm.notify(FG_ID, progressNote(text, pct))
    }

    private fun notifyDone(name: String, uris: List<Uri>, mimes: List<String>) {
        val mime = mimes.distinct().singleOrNull() ?: "*/*"
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).apply {
            type = mime; putExtra(Intent.EXTRA_STREAM, uris[0])
        } else Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime; putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(send, "Gửi").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val id = nextId.incrementAndGet()
        val sendPi = PendingIntent.getActivity(this, id, chooser,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uris[0], mimes[0])
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val viewPi = PendingIntent.getActivity(this, id + 50000, view,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Tải xong")
            .setContentText(name)
            .setStyle(Notification.BigTextStyle().bigText("$name\nĐã lưu ở Download/$FOLDER"))
            .setContentIntent(viewPi)
            .addAction(Notification.Action.Builder(null, "Gửi", sendPi).build())
            .setAutoCancel(true)
            .build()
        nm.notify(id, n)
    }

    private fun notifyError(url: String, reason: String) {
        val n = Notification.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Tải không được")
            .setContentText(reason)
            .setStyle(Notification.BigTextStyle().bigText("$url\n$reason"))
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()
        nm.notify(nextId.incrementAndGet(), n)
    }
}
