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
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_EST = "est"
        private const val EXTRA_JOB = "job"
        private const val EXTRA_DEST = "dest"
        const val ACTION_CANCEL = "vn.logan.taivideo.CANCEL"
        const val ACTION_RETRY = "vn.logan.taivideo.RETRY"
        private const val CH_PROGRESS = "progress"
        private const val CH_DONE = "done"
        private const val CH_ERROR = "error"
        private const val CH_DRIVE = "drive"
        private const val FG_ID = 1
        const val FOLDER = "DaKhuc"
        /** Các lượt đang chạy hoặc chờ trong phiên này (để biết lượt "đang tải" nào là sót lại sau khi app bị tắt). */
        val live: MutableSet<Int> = java.util.Collections.synchronizedSet(mutableSetOf())

        // Ưu tiên H.264 + âm thanh m4a để máy nào cũng mở được; không có thì lấy bản tốt nhất ≤ độ phân giải đã chọn.
        fun videoFormat(h: Int) = "bv*[height=$h][vcodec^=avc1]+ba[ext=m4a]/bv*[height=$h]+ba/" +
            "bv*[height<=$h][vcodec^=avc1]+ba[ext=m4a]/bv*[height<=$h]+ba/b[height<=$h]/b"
        const val AUDIO_FORMAT = "ba[ext=m4a]/ba"

        fun start(ctx: Context, url: String, format: String = videoFormat(1080), audioOnly: Boolean = false, title: String = "", est: Long = -1,
                  dest: String = Drive.mode(ctx)) {
            val i = Intent(ctx, DownloadService::class.java)
                .putExtra(EXTRA_URL, url).putExtra(EXTRA_FORMAT, format).putExtra(EXTRA_AUDIO, audioOnly)
                .putExtra(EXTRA_TITLE, title).putExtra(EXTRA_EST, est).putExtra(EXTRA_DEST, dest)
            ctx.startForegroundService(i)
        }

        fun retry(ctx: Context, jobId: Int) =
            ctx.startForegroundService(Intent(ctx, DownloadService::class.java).setAction(ACTION_RETRY).putExtra(EXTRA_JOB, jobId))

        fun cancel(ctx: Context, jobId: Int) =
            ctx.startService(Intent(ctx, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_JOB, jobId))

        private fun newId() = (System.currentTimeMillis() % 1_000_000_000L).toInt() + 1000
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val pending = AtomicInteger(0)
    private val canceled: MutableSet<Int> = java.util.Collections.synchronizedSet(mutableSetOf())
    private lateinit var nm: NotificationManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_PROGRESS, "Đang tải", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_DONE, "Tải xong", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_ERROR, "Tải lỗi", NotificationManager.IMPORTANCE_HIGH))
        // Kênh riêng, ưu tiên cao (hiện nổi trên màn hình) để bấm một chạm là lên Drive ngay khi tải xong.
        nm.createNotificationChannel(NotificationChannel(CH_DRIVE, "Tải xong, chờ lên Drive", NotificationManager.IMPORTANCE_HIGH))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(FG_ID, progressNote(null, "Chuẩn bị tải…", -1), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val job: Jobs.Job? = when (intent?.action) {
            ACTION_CANCEL -> {
                val id = intent.getIntExtra(EXTRA_JOB, 0)
                canceled.add(id)
                try { YoutubeDL.getInstance().destroyProcessById(id.toString()) } catch (_: Exception) { }
                null
            }
            ACTION_RETRY -> {
                val old = Jobs.get(this, intent.getIntExtra(EXTRA_JOB, 0))
                if (old != null) nm.cancel(old.id)
                old?.let { Jobs.Job(newId(), System.currentTimeMillis(), it.url, it.title, it.format, it.audioOnly, est = it.est, dest = it.dest) }
            }
            else -> intent?.getStringExtra(EXTRA_URL)?.let {
                Jobs.Job(newId(), System.currentTimeMillis(), it, intent.getStringExtra(EXTRA_TITLE) ?: "",
                    intent.getStringExtra(EXTRA_FORMAT) ?: videoFormat(1080), intent.getBooleanExtra(EXTRA_AUDIO, false),
                    est = intent.getLongExtra(EXTRA_EST, -1), dest = intent.getStringExtra(EXTRA_DEST) ?: Drive.mode(this))
            }
        }
        if (job == null) {
            if (pending.get() == 0) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
            return START_NOT_STICKY
        }
        job.detail = if (pending.get() > 0) "Đang chờ lượt trước tải xong" else "Chuẩn bị tải…"
        Jobs.put(this, job)
        live.add(job.id)
        pending.incrementAndGet()
        worker.execute {
            try { runJob(job) } finally {
                live.remove(job.id)
                if (pending.decrementAndGet() == 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    /** Nhật ký của lượt đang chạy: các dòng yt-dlp in ra + lỗi của từng lần thử (để "Chép lỗi"). */
    private val log = StringBuilder()
    private fun logLine(s: String) { log.append(s).append('\n'); if (log.length > 20000) log.delete(0, log.length - 15000) }

    private fun runJob(job: Jobs.Job) {
        log.setLength(0)
        lastPct = -2
        if (job.id in canceled) { finishCanceled(job); return }
        try {
            update(job, "Chuẩn bị tải…", -1)
            Engine.init(this)
            Engine.updateIfStale(this)
            logLine("Tải Video ${packageManager.getPackageInfo(packageName, 0).versionName} · yt-dlp ${Engine.version(this)}")
            logLine("Link: ${job.url}")
            // Thử lần lượt như các app tải lớn: (1) bình thường; (2) cập nhật yt-dlp nightly rồi thử lại;
            // (3) YouTube: ép IPv4 — maintainer yt-dlp khuyên khi YouTube chặn 403 theo địa chỉ IPv6 (issue #18226, 12/2026).
            val tries = mutableListOf<Pair<String, List<String>>>("Lần 1" to emptyList(), "Lần 2 (sau khi cập nhật yt-dlp)" to emptyList())
            if (!Links.isInstagram(job.url)) tries += "Lần 3 (ép IPv4)" to listOf("--force-ipv4")
            var files: List<File>? = null
            var last: Exception? = null
            for ((i, t) in tries.withIndex()) {
                if (i == 1) {
                    update(job, "Lỗi, đang cập nhật trình tải rồi thử lại…", -1)
                    if (!Engine.updatedRecently(this)) try { logLine("→ " + Engine.update(this)) } catch (e: Exception) { logLine("Cập nhật yt-dlp lỗi: ${e.message}") }
                } else if (i > 1) update(job, "Lỗi, thử lại cách khác…", -1)
                logLine("--- ${t.first} ---")
                try { files = download(job, t.second); break }
                catch (e: YoutubeDL.CanceledException) { throw e }
                catch (e: Exception) {
                    if (job.id in canceled) throw YoutubeDL.CanceledException()
                    last = e
                    logLine("Lỗi: " + (e.message?.ifBlank { null } ?: e.javaClass.name))
                }
            }
            if (files == null) throw last ?: IllegalStateException("Không rõ lỗi")
            // Ghi dung lượng thật cạnh số đã ước tính, để soát độ chính xác của bảng chọn trên máy thật.
            val real = files.sumOf { it.length() }
            job.size = real
            logLine("Dung lượng: thật ${Sizes.human(real)} ($real B) · ước tính ${if (job.est > 0) "${Sizes.human(job.est)} (${job.est} B)" else "không có"}")
            val total = real
            val label0 = if (files.size == 1) files[0].name else "${files.size} tệp · ${files[0].name}"
            var driveErr = ""
            if (Drive.wants(job.dest, total) && DriveUp.ready(this)) {
                // Đã nối script Drive: đẩy thẳng vào thư mục Dạ khúc, không chép vào bộ nhớ máy.
                try {
                    val results = files.mapIndexed { i, f ->
                        val of = if (files.size > 1) " · ${i + 1}/${files.size}" else ""
                        update(job, "Đang lên Drive…$of", -1)
                        DriveUp.upload(DriveUp.url(this), f, mimeOf(f), job.url, { sent, all ->
                            if (job.id in canceled) throw YoutubeDL.CanceledException()
                            val pct = if (all > 0) (sent * 100 / all).toInt() else -1
                            update(job, "Đang lên Drive $pct%$of · ${Sizes.human(sent)}/${Sizes.human(all)}", pct)
                        }, ::logLine)
                    }
                    files.firstOrNull()?.parentFile?.deleteRecursively()
                    job.status = Jobs.DONE; job.pct = 100; job.file = label0; job.detail = "Đã lên Drive · thư mục Dạ khúc"
                    job.link = results.first().link; job.drive = false
                    logLine("Đã lên Drive: ${results.joinToString { it.link }}")
                    Jobs.put(this, job)
                    notifyOnDrive(job, label0, total)
                    return
                } catch (e: YoutubeDL.CanceledException) { files.firstOrNull()?.parentFile?.deleteRecursively(); throw e }
                catch (e: Exception) {
                    driveErr = e.message ?: e.javaClass.simpleName
                    logLine("Lên Drive thẳng lỗi, lưu vào máy thay thế: $driveErr")
                }
            }
            val saved = files.map { saveToDownloads(it) to it }
            files.firstOrNull()?.parentFile?.deleteRecursively()
            val label = if (files.size == 1) files[0].name else "${files.size} tệp · ${files[0].name}"
            val uris = saved.map { it.first }; val mimes = saved.map { mimeOf(it.second) }
            job.status = Jobs.DONE; job.pct = 100; job.file = label
            job.detail = if (driveErr.isNotBlank()) "Lên Drive lỗi ($driveErr), đã lưu ở Download/$FOLDER" else "Đã lưu ở Download/$FOLDER"
            job.uris = uris.map { it.toString() }; job.mimes = mimes
            job.drive = Drive.wants(job.dest, total)
            logLine("Xong: ${total / 1_000_000} MB · nơi lưu: ${job.dest}${if (job.drive) " → Drive" else ""}")
            Jobs.put(this, job)
            notifyDone(job, label, uris, mimes, total)
            // Đang mở app Tải Video (có cửa sổ hiện trên màn hình) thì Android cho mở Drive luôn, khỏi bấm thông báo.
            if (job.drive && MainActivity.visible) try { startActivity(Drive.intent(this, uris, mimes)); nm.cancel(job.id) } catch (_: Exception) { }
        } catch (e: YoutubeDL.CanceledException) {
            finishCanceled(job)
        } catch (e: Exception) {
            if (job.id in canceled) { finishCanceled(job); return }
            job.status = Jobs.FAILED; job.reason = reasonOf(e); job.log = log.toString(); job.detail = ""
            Jobs.put(this, job)
            notifyError(job)
        }
    }

    private fun finishCanceled(job: Jobs.Job) {
        job.status = Jobs.CANCELED; job.detail = "Đã huỷ"; Jobs.put(this, job)
        canceled.remove(job.id)
    }

    /** Tải về thư mục tạm riêng của app, trả về các tệp đã tải (Instagram có thể nhiều ảnh/video). */
    private fun download(job: Jobs.Job, extra: List<String>): List<File> {
        val url = job.url; val format = job.format; val audioOnly = job.audioOnly
        val ig = Links.isInstagram(url)
        val dir = File(cacheDir, "job-${System.currentTimeMillis()}").apply { mkdirs() }
        val req = YoutubeDLRequest(url).apply {
            addOption("-f", format)
            if (!audioOnly) addOption("--merge-output-format", "mp4")
            addOption("--no-mtime")
            // Gắn link gốc ẩn vào thông tin của file (thẻ purl/comment), để sau này mở lại video gốc.
            addOption("--embed-metadata")
            Engine.addJsRuntime(this@DownloadService, this)
            extra.forEach { addOption(it) }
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
            YoutubeDL.getInstance().execute(req, job.id.toString()) { progress, eta, line ->
                if (line.isNotBlank() && !line.startsWith("[download] ") ) logLine(line)
                if (job.title.isBlank()) DEST.find(line)?.let { m ->
                    job.title = File(m.groupValues[1]).nameWithoutExtension.replace(Regex("""\s*\[[^\]]+]$"""), "")
                }
                val pct = progress.toInt().coerceIn(-1, 100)
                val speed = SPEED.find(line)?.groupValues?.get(1)
                val parts = mutableListOf("Đang tải ${pct.coerceAtLeast(0)}%")
                if (speed != null) parts += speed.replace("iB", "B")
                if (eta > 0) parts += "còn " + (if (eta >= 60) "${eta / 60}:${"%02d".format(eta % 60)}" else "${eta}s")
                update(job, parts.joinToString(" · "), pct)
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

    private val DEST = Regex("""\[(?:download|Merger)\] (?:Destination: |Merging formats into ")(.+?)"?$""")
    private val SPEED = Regex("""at\s+([0-9.]+\s*[KMG]?i?B/s)""")

    /**
     * Lý do lỗi ngắn gọn để hiện trong danh sách và thông báo. Trước đây chỉ lấy dòng đầu của stderr,
     * stderr trống thì ra "()" (lỗi 12/12). Giờ: dòng ERROR cuối → dòng cuối không rỗng → mô tả theo loại lỗi.
     */
    private fun reasonOf(e: Exception): String {
        val lines = (e.message ?: "").lines().map { it.trim() }.filter { it.isNotBlank() }
        val raw = lines.lastOrNull { it.startsWith("ERROR") } ?: lines.lastOrNull { !it.startsWith("WARNING") }
            ?: lines.lastOrNull()
        val msg = raw?.replace(Regex("""^ERROR:\s*(\[[^\]]+]\s*)?"""), "")
            ?: "yt-dlp dừng mà không báo lỗi (${e.javaClass.simpleName}). Bấm để xem nhật ký"
        val hint = when {
            "403" in msg -> " · YouTube chặn lượt tải này, thử lại sau ít phút hoặc đổi mạng (Wi-Fi ↔ 4G)"
            "Sign in to confirm" in msg || "bot" in msg -> " · YouTube nghi là máy tự động, đổi mạng rồi thử lại"
            "Private video" in msg || "unavailable" in msg -> " · video riêng tư hoặc đã gỡ"
            "Unable to download" in msg || "timed out" in msg || "Network" in msg -> " · kiểm tra mạng"
            else -> ""
        }
        return (msg.take(180) + hint)
    }

    // ---------- Thông báo (theo cách Seal/YTDLnis: tiến độ có nút Huỷ, xong có Mở/Gửi, lỗi có Thử lại/Chép lỗi) ----------

    private fun openAppIntent(jobId: Int = 0): PendingIntent = PendingIntent.getActivity(
        this, jobId, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_JOB, jobId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun progressNote(job: Jobs.Job?, text: String, pct: Int): Notification {
        val waiting = (pending.get() - 1).coerceAtLeast(0)
        return Notification.Builder(this, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(job?.title?.ifBlank { null } ?: "Tải Video")
            .setContentText(text)
            .apply { if (waiting > 0) setSubText("còn $waiting lượt chờ") }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .apply { if (pct in 0..100) setProgress(100, pct, false) else setProgress(0, 0, true) }
            .apply {
                if (job != null) {
                    val pi = PendingIntent.getService(this@DownloadService, job.id,
                        Intent(this@DownloadService, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_JOB, job.id),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    addAction(Notification.Action.Builder(null, "Huỷ", pi).build())
                }
            }
            .build()
    }

    private var lastPct = -2
    private var lastSave = 0L
    /** Cập nhật thông báo tiến độ + dòng "đang tải" trong app (ghi tối đa 1 lần/giây cho nhẹ máy). */
    private fun update(job: Jobs.Job, text: String, pct: Int) {
        val now = System.currentTimeMillis()
        if (pct == lastPct && text == job.detail && now - lastSave < 1000) return
        val pctChanged = pct != lastPct
        lastPct = pct
        job.pct = pct; job.detail = text
        if (pctChanged || now - lastSave >= 1000) {
            nm.notify(FG_ID, progressNote(job, text, pct))
            Jobs.put(this, job); lastSave = now
        }
    }

    private fun notifyDone(job: Jobs.Job, name: String, uris: List<Uri>, mimes: List<String>, total: Long) {
        val mime = mimes.distinct().singleOrNull() ?: "*/*"
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).apply {
            type = mime; putExtra(Intent.EXTRA_STREAM, uris[0])
        } else Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime; putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(send, "Gửi").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val sendPi = PendingIntent.getActivity(this, job.id, chooser,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uris[0], mimes[0])
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val viewPi = PendingIntent.getActivity(this, job.id + 1, view,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val mb = "${(total / 1_000_000).coerceAtLeast(1)} MB"
        val n = if (job.drive) {
            // Android không cho app đang chạy nền tự bật màn hình khác, nên cần một chạm: bấm thông báo
            // là mở thẳng màn "Tải lên Drive" của app Drive, bấm Lưu là xong (Drive tự tải lên nền).
            val drivePi = PendingIntent.getActivity(this, job.id + 2, Drive.intent(this, uris, mimes),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            Notification.Builder(this, CH_DRIVE)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Tải xong · bấm để lên Drive")
                .setContentText("$mb · $name")
                .setStyle(Notification.BigTextStyle().bigText("$mb · $name\nĐã lưu ở Download/$FOLDER. Bấm để mở Drive, chọn Lưu."))
                .setContentIntent(drivePi)
                .addAction(Notification.Action.Builder(null, "Lên Drive", drivePi).build())
                .addAction(Notification.Action.Builder(null, "Mở", viewPi).build())
                .addAction(Notification.Action.Builder(null, "Gửi", sendPi).build())
                .setAutoCancel(true)
                .build()
        } else Notification.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Tải xong")
            .setContentText("$mb · $name")
            .setStyle(Notification.BigTextStyle().bigText("$mb · $name\nĐã lưu ở Download/$FOLDER"))
            .setContentIntent(viewPi)
            .addAction(Notification.Action.Builder(null, "Mở", viewPi).build())
            .addAction(Notification.Action.Builder(null, "Gửi", sendPi).build())
            .addAction(Notification.Action.Builder(null, "Lên Drive", PendingIntent.getActivity(this, job.id + 2,
                Drive.intent(this, uris, mimes), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            .setAutoCancel(true)
            .build()
        nm.notify(job.id, n)
    }

    private fun notifyOnDrive(job: Jobs.Job, name: String, total: Long) {
        val mb = "${(total / 1_000_000).coerceAtLeast(1)} MB"
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(job.link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val openPi = PendingIntent.getActivity(this, job.id + 3, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // "Gửi link": chia sẻ đường link Drive (gửi cho Claude thay cho file nặng).
        val share = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "$name\n${job.link}\nNguồn: ${job.url}"), "Gửi link").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val sharePi = PendingIntent.getActivity(this, job.id + 4, share, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Đã lên Drive · Dạ khúc")
            .setContentText("$mb · $name")
            .setStyle(Notification.BigTextStyle().bigText("$mb · $name\nĐã nằm trong thư mục Dạ khúc trên Drive, không lưu trên máy."))
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "Mở", openPi).build())
            .addAction(Notification.Action.Builder(null, "Gửi link", sharePi).build())
            .setAutoCancel(true)
            .build()
        nm.notify(job.id, n)
    }

    private fun notifyError(job: Jobs.Job) {
        val retryPi = PendingIntent.getForegroundService(this, job.id,
            Intent(this, DownloadService::class.java).setAction(ACTION_RETRY).putExtra(EXTRA_JOB, job.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CH_ERROR)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Tải không được" + (job.title.ifBlank { null }?.let { ": $it" } ?: ""))
            .setContentText(job.reason)
            .setStyle(Notification.BigTextStyle().bigText("${job.reason}\n${job.url}"))
            .setContentIntent(openAppIntent(job.id))
            .addAction(Notification.Action.Builder(null, "Thử lại", retryPi).build())
            .addAction(Notification.Action.Builder(null, "Xem lỗi", openAppIntent(job.id)).build())
            .setAutoCancel(true)
            .build()
        nm.notify(job.id, n)
    }
}
