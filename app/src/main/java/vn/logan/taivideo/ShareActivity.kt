package vn.logan.taivideo

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo

/**
 * Nhận link (từ nút Chia sẻ hoặc ô dán), đọc danh sách chất lượng của video,
 * cho chọn độ phân giải kèm dung lượng ước tính (kiểu hộp tải của NewPipe/Seal), rồi giao cho DownloadService.
 */
class ShareActivity : Activity() {
    private val ink = Color.parseColor("#F2EBDD")
    private val dim = Color.parseColor("#9C9384")
    private val gold = Color.parseColor("#C9A86A")
    private lateinit var box: LinearLayout
    private var videoTitle = ""

    data class Choice(val label: String, val size: Long, val format: String, val audioOnly: Boolean)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = Links.first(intent?.getStringExtra(Intent.EXTRA_TEXT))
        if (url == null) {
            Toast.makeText(this, "Không thấy link video trong nội dung chia sẻ", Toast.LENGTH_LONG).show()
            finish(); return
        }
        if (!getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()) {
            Toast.makeText(this, "Thông báo của Tải Video đang tắt: mở app để bật, không thì sẽ không thấy tiến độ", Toast.LENGTH_LONG).show()
        }
        if (Links.isInstagram(url)) {
            // Instagram: không cần chọn chất lượng (reel tối đa 1080p), tải luôn ảnh/video của bài.
            DownloadService.start(this, url, "bv*+ba/b", false)
            Toast.makeText(this, "Đang tải bài Instagram…", Toast.LENGTH_SHORT).show()
            finish(); return
        }
        setFinishOnTouchOutside(true)
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(16))
            setBackgroundColor(Color.parseColor("#1E1B18"))
            minimumWidth = dp(300)
        }
        box.addView(label("Chọn chất lượng", 20f, ink).apply { typeface = Typeface.SERIF })
        val status = label("Đang đọc thông tin video…", 14f, dim).apply { setPadding(0, dp(12), 0, dp(12)) }
        box.addView(status)
        box.addView(ProgressBar(this).apply { tag = "spin" })
        setContentView(box, android.view.ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        Thread {
            val result = try {
                Engine.init(this)
                val req = com.yausername.youtubedl_android.YoutubeDLRequest(url).apply {
                    addOption("--no-playlist"); Engine.addJsRuntime(this@ShareActivity, this)
                }
                Result.success(Engine.use { YoutubeDL.getInstance().getInfo(req) })
            } catch (e: Exception) {
                Result.failure(e)
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                box.findViewWithTag<ProgressBar>("spin")?.let { box.removeView(it) }
                result.onSuccess { info ->
                    status.text = info.title ?: url
                    videoTitle = info.title ?: ""
                    showChoices(url, choicesFor(info))
                }.onFailure {
                    // Không đọc được (thường do yt-dlp cũ): vẫn cho tải 1080p, service sẽ tự cập nhật rồi thử lại.
                    status.text = "Chưa đọc được danh sách chất lượng. Vẫn có thể tải bản 1080p."
                    showChoices(url, listOf(Choice("1080p", -1, DownloadService.videoFormat(1080), false)))
                }
            }
        }.start()
    }

    private fun showChoices(url: String, choices: List<Choice>) {
        for (c in choices) {
            val size = if (c.size > 0) "~" + human(c.size) else ""
            val hint = if (c.label == "1080p") "  · nên chọn để chép bài" else ""
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(14), 0, dp(14))
                isClickable = true
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener {
                    DownloadService.start(this@ShareActivity, url, c.format, c.audioOnly, videoTitle)
                    Toast.makeText(this@ShareActivity, "Đang tải ${c.label}…", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
            row.addView(label(c.label + hint, 16f, if (hint.isNotEmpty()) gold else ink),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(label(size, 15f, dim))
            box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    /** Mỗi độ phân giải một dòng; dung lượng = hình (ưu tiên H.264) + tiếng tốt nhất. */
    private fun choicesFor(info: VideoInfo): List<Choice> {
        val formats = info.formats ?: return emptyList()
        val dur = info.duration.coerceAtLeast(0)
        fun sizeOf(f: VideoFormat): Long = when {
            f.fileSize > 0 -> f.fileSize
            f.fileSizeApproximate > 0 -> f.fileSizeApproximate
            f.tbr > 0 && dur > 0 -> f.tbr.toLong() * 1000 / 8 * dur
            else -> -1
        }
        fun hasV(f: VideoFormat) = f.vcodec != null && f.vcodec != "none"
        fun hasA(f: VideoFormat) = f.acodec != null && f.acodec != "none"
        val audios = formats.filter { !hasV(it) && hasA(it) }
        // yt-dlp xếp danh sách định dạng từ kém nhất đến tốt nhất theo đúng thứ tự nó dùng để chọn,
        // nên "bản tốt nhất khớp điều kiện" = phần tử CUỐI khớp điều kiện. Làm y như vậy để
        // dung lượng ước tính đúng là của file sẽ tải (trước đây lấy bitrate cao nhất, dính các
        // bản HLS/Premium mà yt-dlp không chọn, nên ước tính gấp 3-5 lần).
        val audio = audios.lastOrNull { it.ext == "m4a" } ?: audios.lastOrNull()
        val audioSize = audio?.let { sizeOf(it) } ?: -1
        val videos = formats.filter { hasV(it) && it.height > 0 }
        val heights = videos.map { it.height }.filter { it in 360..2160 }.distinct().sortedDescending()
        val out = mutableListOf<Choice>()
        for (h in heights) {
            // Giống bộ chọn DownloadService.videoFormat(h): đúng độ phân giải h, ưu tiên H.264, rồi ghép tiếng m4a.
            val atH = videos.filter { it.height == h }
            val pick = atH.lastOrNull { it.vcodec!!.startsWith("avc1") } ?: atH.last()
            val vs = sizeOf(pick)
            val total = if (vs < 0) -1 else if (audioSize < 0) vs else vs + audioSize
            out += Choice("${h}p", total, DownloadService.videoFormat(h), false)
        }
        if (audio != null) out += Choice("Chỉ âm thanh", audioSize, DownloadService.AUDIO_FORMAT, true)
        if (out.isEmpty()) out += Choice("Bản tốt nhất", formats.lastOrNull()?.let { sizeOf(it) } ?: -1, "b", false)
        return out
    }

    private fun human(b: Long): String =
        if (b >= 1_000_000_000) String.format("%.1f GB", b / 1e9) else "${(b / 1e6).toInt().coerceAtLeast(1)} MB"

    private fun label(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
