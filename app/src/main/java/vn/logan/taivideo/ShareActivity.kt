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
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject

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

    data class Choice(val label: String, var size: Long, val format: String, val audioOnly: Boolean)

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
        box.addView(destPicker())
        val status = label("Đang đọc thông tin video…", 14f, dim).apply { setPadding(0, dp(12), 0, dp(12)) }
        box.addView(status)
        box.addView(ProgressBar(this).apply { tag = "spin" })
        setContentView(box, android.view.ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        Thread {
            val result = try {
                Engine.init(this)
                val req = YoutubeDLRequest(url).apply {
                    addOption("--no-playlist"); addOption("-J"); Engine.addJsRuntime(this@ShareActivity, this)
                }
                val raw = Engine.use { YoutubeDL.getInstance().execute(req).out }
                Result.success(raw to JSONObject(raw))
            } catch (e: Exception) {
                Result.failure(e)
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                box.findViewWithTag<ProgressBar>("spin")?.let { box.removeView(it) }
                result.onSuccess { (raw, info) ->
                    videoTitle = info.optString("title")
                    status.text = videoTitle.ifBlank { url }
                    val choices = choicesFor(info)
                    showChoices(url, choices)
                    exactSizes(raw, info, choices)
                }.onFailure {
                    // Không đọc được (thường do yt-dlp cũ): vẫn cho tải 1080p, service sẽ tự cập nhật rồi thử lại.
                    status.text = "Chưa đọc được danh sách chất lượng. Vẫn có thể tải bản 1080p."
                    showChoices(url, listOf(Choice("1080p", -1, DownloadService.videoFormat(1080), false)))
                }
            }
        }.start()
    }

    /**
     * Bước 2: hỏi yt-dlp (chạy trên JSON vừa đọc, không lên mạng lại) xem mỗi dòng sẽ tải đúng luồng nào,
     * rồi thay số ước tính nhanh bằng dung lượng của chính các luồng đó (xem Sizes).
     */
    private fun exactSizes(raw: String, info: JSONObject, choices: List<Choice>) {
        if (choices.isEmpty()) return
        Thread {
            val got = try {
                val f = java.io.File(cacheDir, "info-${System.currentTimeMillis()}.json").apply { writeText(raw) }
                val req = YoutubeDLRequest(emptyList()).apply {
                    addOption("--load-info-json", f.absolutePath)
                    addOption("-f", choices.joinToString(",") { it.format })
                    addOption("-J")
                }
                val out = try { Engine.use { YoutubeDL.getInstance().execute(req).out } } finally { f.delete() }
                Sizes.picked(JSONObject(out), Sizes.formats(info), Sizes.duration(info))
            } catch (_: Exception) { emptyList() }
            if (got.size != choices.size) return@Thread // không chắc thứ tự thì giữ số ước tính nhanh
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                got.forEachIndexed { i, (size, _) ->
                    if (size > 0) {
                        choices[i].size = size
                        box.findViewWithTag<TextView>("size$i")?.text = "~" + Sizes.human(size)
                    }
                }
            }
        }.start()
    }

    /**
     * Nơi lưu sau khi tải (nhớ lựa chọn lần trước): như ô "Lưu vào" của trình tải Chrome/Samsung, nhưng thêm
     * "Tự động" vì file trên 30 MB không gửi thẳng cho Claude được. File luôn lưu ở máy; Drive là thêm một bản.
     */
    private fun destPicker(): LinearLayout {
        val opts = listOf(Drive.PHONE to "Lưu máy", Drive.AUTO to "Tự động", Drive.DRIVE to "Lên Drive")
        val hint = label("", 12f, dim).apply { setPadding(0, dp(6), 0, 0) }
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = mutableListOf<TextView>()
        fun paint(sel: String) {
            opts.forEachIndexed { i, (k, _) ->
                val on = k == sel
                chips[i].setTextColor(if (on) Color.parseColor("#1E1B18") else ink)
                chips[i].background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    if (on) setColor(gold) else { setColor(Color.TRANSPARENT); setStroke(dp(1), dim) }
                }
            }
            hint.text = when (sel) {
                Drive.PHONE -> "Lưu vào Download/${DownloadService.FOLDER}"
                Drive.DRIVE -> if (DriveUp.ready(this)) "Vào thẳng thư mục Dạ khúc trên Drive, không lưu máy"
                    else "Lưu máy, xong bấm thông báo → Drive → Lưu"
                else -> if (DriveUp.ready(this)) "Trên 30 MB vào thẳng Drive/Dạ khúc, nhỏ hơn lưu máy"
                    else "Trên 30 MB thì đưa lên Drive, nhỏ hơn chỉ lưu máy"
            }
        }
        opts.forEach { (k, name) ->
            val c = label(name, 14f, ink).apply {
                gravity = Gravity.CENTER; setPadding(dp(10), dp(7), dp(10), dp(7))
                setOnClickListener { Drive.setMode(this@ShareActivity, k); paint(k) }
            }
            chips += c
            row.addView(c, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        }
        paint(Drive.mode(this))
        wrap.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        wrap.addView(hint)
        return wrap
    }

    private fun showChoices(url: String, choices: List<Choice>) {
        for ((i, c) in choices.withIndex()) {
            val size = if (c.size > 0) "~" + Sizes.human(c.size) else ""
            val hint = if (c.label == "1080p") "  · nên chọn để chép bài" else ""
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(14), 0, dp(14))
                isClickable = true
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener {
                    DownloadService.start(this@ShareActivity, url, c.format, c.audioOnly, videoTitle, c.size)
                    Toast.makeText(this@ShareActivity, "Đang tải ${c.label}…", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
            row.addView(label(c.label + hint, 16f, if (hint.isNotEmpty()) gold else ink),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(label(size, 15f, dim).apply { tag = "size$i" })
            box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    /** Mỗi độ phân giải một dòng; số hiện ngay = ước tính nhanh (Sizes.quick), vài giây sau thay bằng số theo đúng bản yt-dlp chọn. */
    private fun choicesFor(info: JSONObject): List<Choice> {
        val all = Sizes.formats(info)
        val dur = Sizes.duration(info)
        val out = Sizes.heights(all).map { h -> Choice("${h}p", Sizes.quick(all, h, dur), DownloadService.videoFormat(h), false) }.toMutableList()
        Sizes.audioPick(all)?.let { out += Choice("Chỉ âm thanh", Sizes.stream(it, all, dur), DownloadService.AUDIO_FORMAT, true) }
        if (out.isEmpty() && all.isNotEmpty()) out += Choice("Bản tốt nhất", Sizes.stream(all.last(), all, dur), "b", false)
        return out
    }

    private fun label(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
