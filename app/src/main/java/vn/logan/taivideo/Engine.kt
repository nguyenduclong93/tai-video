package vn.logan.taivideo

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/** Khởi động yt-dlp + ffmpeg (đóng gói sẵn trong app) và cập nhật yt-dlp khi cần. */
object Engine {
    private var ready = false
    // Không cho tải trong lúc đang thay yt-dlp (Seal 1.12.1 sửa lỗi hỏng yt-dlp do việc này).
    private val lock = ReentrantReadWriteLock()
    fun <T> use(block: () -> T): T = lock.read(block)
    private const val PREF = "engine"
    private const val DAY_MS = 24L * 60 * 60 * 1000

    @Synchronized
    fun init(ctx: Context) {
        if (ready) return
        YoutubeDL.getInstance().init(ctx.applicationContext)
        FFmpeg.getInstance().init(ctx.applicationContext)
        ready = true
    }

    /** Cập nhật yt-dlp từ bản nightly chính thức (github.com/yt-dlp/yt-dlp-nightly-builds), như mặc định của Seal: bản vá chặn mới ra ở đây trước. */
    @Synchronized
    fun update(ctx: Context): String {
        init(ctx)
        val st = lock.write { YoutubeDL.getInstance().updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.NIGHTLY) }
        prefs(ctx).edit().putLong("last_update", System.currentTimeMillis()).apply()
        val v = version(ctx)
        return if (st == YoutubeDL.UpdateStatus.DONE) "Đã cập nhật lên $v" else "Đang là bản mới nhất ($v)"
    }

    fun updateIfStale(ctx: Context) {
        val last = prefs(ctx).getLong("last_update", 0)
        if (System.currentTimeMillis() - last > DAY_MS) {
            try { update(ctx) } catch (_: Exception) { /* mất mạng thì dùng bản đang có */ }
        }
    }

    /** Có cập nhật trong 10 phút qua thì khỏi cập nhật lại khi thử lại. */
    fun updatedRecently(ctx: Context) = System.currentTimeMillis() - prefs(ctx).getLong("last_update", 0) < 10 * 60 * 1000

    /**
     * Bộ chạy JavaScript QuickJS có sẵn trong lõi (libqjs.so). Từ cuối 2025 YouTube bắt giải thử thách JS,
     * thiếu nó yt-dlp chỉ lấy được một phần định dạng và hay dính lỗi 403 lúc tải (yt-dlp wiki EJS).
     * YTDLnis cũng dùng đúng bản QuickJS này.
     */
    fun addJsRuntime(ctx: Context, req: com.yausername.youtubedl_android.YoutubeDLRequest) {
        val qjs = java.io.File(ctx.applicationInfo.nativeLibraryDir, "libqjs.so")
        if (qjs.exists()) req.addOption("--js-runtimes", "quickjs:" + qjs.absolutePath)
    }

    fun version(ctx: Context): String = try {
        init(ctx); YoutubeDL.getInstance().versionName(ctx.applicationContext) ?: "bản có sẵn"
    } catch (_: Exception) { "bản có sẵn" }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
}
