package vn.logan.taivideo

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Màn hình duy nhất: dán link để tải, cập nhật trình tải, xem các lượt tải gần đây. */
class MainActivity : Activity() {
    companion object {
        const val EXTRA_INSTALL = "install"; const val EXTRA_JOB = "job"
        @Volatile var visible = false
    }
    private val ink = Color.parseColor("#F2EBDD")
    private val dim = Color.parseColor("#9C9384")
    private val gold = Color.parseColor("#C9A86A")
    private lateinit var history: LinearLayout
    private lateinit var historyHead: TextView
    /** Menu "Lượt tải gần đây" đang mở (Logan 12-24: danh sách ra menu riêng, mỗi dòng tên + link gốc). */
    private var recentList: LinearLayout? = null
    private lateinit var notifBanner: TextView
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastRender = ""
    private val ticker = object : Runnable {
        override fun run() { renderJobs(); handler.postDelayed(this, 1000) }
    }
    private lateinit var versionText: TextView
    private lateinit var driveText: TextView
    private lateinit var appUpdate: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        val pad = dp(24)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(40), pad, pad)
            setBackgroundColor(Color.parseColor("#1E1B18"))
        }
        window.statusBarColor = Color.parseColor("#1E1B18")
        col.addView(text("Tải Video", 30f, ink).apply { typeface = Typeface.SERIF })
        // Thông báo bị tắt thì không thấy tiến độ/lỗi (lý do 12/12 không có thông báo nào): báo rõ + nút bật.
        notifBanner = text("Thông báo đang tắt nên không thấy tiến độ hay lỗi khi tải. Bấm vào đây để bật.", 14f, Color.parseColor("#1E1B18")).apply {
            setBackgroundColor(gold); setPadding(dp(14), dp(10), dp(14), dp(10)); visibility = android.view.View.GONE
            setOnClickListener { enableNotifications() }
        }
        col.addView(notifBanner, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        col.addView(text("Trong YouTube hoặc Instagram bấm Chia sẻ, chọn Tải Video. Hoặc dán link vào đây.", 15f, dim)
            .apply { setPadding(0, dp(8), 0, dp(24)) })

        val input = EditText(this).apply {
            hint = "https://youtu.be/…"
            setTextColor(ink); setHintTextColor(dim)
            setSingleLine()
        }
        col.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        row.addView(Button(this).apply {
            text = "Dán"
            setOnClickListener {
                val clip = getSystemService(ClipboardManager::class.java).primaryClip
                input.setText(clip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString() ?: "")
            }
        })
        row.addView(Button(this).apply {
            text = "Tải"
            setOnClickListener {
                val url = Links.first(input.text.toString())
                if (url == null) toast("Chưa có link") else {
                    startActivity(android.content.Intent(this@MainActivity, ShareActivity::class.java)
                        .putExtra(android.content.Intent.EXTRA_TEXT, url)); input.setText("")
                }
            }
        })
        col.addView(row)

        // Màn chính chỉ còn một dòng mở menu; lượt đang tải vẫn hiện ngay dưới để thấy tiến độ.
        historyHead = text("Lượt tải gần đây", 15f, ink).apply {
            setPadding(dp(14), dp(14), dp(14), dp(14)); isClickable = true
            setBackgroundColor(Color.parseColor("#2A2622"))
            setOnClickListener { openRecent() }
        }
        col.addView(historyHead, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(32) })
        history = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(history, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        // Nối Drive: dán địa chỉ script Google của Logan để video lên thẳng thư mục Dạ khúc (xem DriveUp).
        col.addView(text("Lên thẳng Drive", 13f, gold).apply { setPadding(0, dp(32), 0, dp(4)) })
        driveText = text("", 13f, dim)
        col.addView(driveText)
        col.addView(Button(this).apply {
            text = "Nối Drive (dán địa chỉ script)"
            setOnClickListener { connectDrive() }
        })

        versionText = text("", 12f, dim).apply { setPadding(0, dp(40), 0, dp(4)) }
        col.addView(versionText)
        col.addView(Button(this).apply {
            text = "Cập nhật trình tải"
            setOnClickListener {
                versionText.text = "Đang cập nhật…"
                Thread {
                    val msg = try { Engine.update(this@MainActivity) } catch (e: Exception) {
                        "Không cập nhật được: ${e.message?.take(120)}"
                    }
                    runOnUiThread { versionText.text = "yt-dlp: $msg" }
                }.start()
            }
        })

        appUpdate = Button(this).apply {
            text = "Kiểm tra bản mới của app"
            setOnClickListener { checkApp(userTap = true) }
        }
        col.addView(appUpdate)
        col.addView(text("Bản app ${packageManager.getPackageInfo(packageName, 0).versionName}", 12f, dim)
            .apply { setPadding(0, dp(4), 0, 0) })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#1E1B18"))
            addView(col)
        })
    }

    override fun onNewIntent(i: android.content.Intent) { super.onNewIntent(i); setIntent(i) }

    override fun onResume() {
        super.onResume()
        // Mở từ thông báo "Có bản mới": tải và cài luôn, không cần bấm thêm.
        val fromNotice = intent?.getBooleanExtra(EXTRA_INSTALL, false) == true
        intent?.removeExtra(EXTRA_INSTALL)
        checkApp(userTap = fromNotice)
        notifBanner.visibility = if (getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled())
            android.view.View.GONE else android.view.View.VISIBLE
        Jobs.markStale(this, DownloadService.live.toSet())
        paintDrive()
        lastRender = ""
        handler.post(ticker)
        // Mở từ thông báo lỗi: hiện luôn chi tiết lỗi của lượt đó.
        intent?.getIntExtra(EXTRA_JOB, 0)?.takeIf { it != 0 }?.let { id ->
            intent?.removeExtra(EXTRA_JOB); Jobs.get(this, id)?.let { showJob(it) }
        }
        Thread {
            val v = Engine.version(this)
            runOnUiThread { versionText.text = "Trình tải: $v · lưu ở Download/${DownloadService.FOLDER}" }
        }.start()
    }

    override fun onStart() { super.onStart(); visible = true }
    override fun onStop() { super.onStop(); visible = false }
    override fun onPause() { super.onPause(); handler.removeCallbacks(ticker) }

    private fun enableNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else {
            // Đã từ chối hẳn hoặc tắt trong Cài đặt: mở thẳng trang thông báo của app.
            startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        notifBanner.visibility = if (getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled())
            android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun paintDrive() {
        driveText.text = if (DriveUp.ready(this)) "Đã nối. Video chọn \"Lên Drive\" (hoặc Tự động, trên 30 MB) sẽ vào thẳng thư mục Dạ khúc, không lưu trên máy."
        else "Chưa nối. Hiện \"Lên Drive\" sẽ lưu máy rồi mở app Drive để anh bấm Lưu."
    }

    private fun connectDrive() {
        val input = EditText(this).apply {
            hint = "https://script.google.com/macros/s/…/exec"; setSingleLine(); setText(DriveUp.url(this@MainActivity))
            getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()
                ?.trim()?.takeIf { it.startsWith("https://script.google.com/") }?.let { setText(it) }
        }
        val box = LinearLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        android.app.AlertDialog.Builder(this).setTitle("Địa chỉ script Drive").setView(box)
            .setPositiveButton("Kiểm tra và lưu") { _, _ ->
                val u = input.text.toString().trim()
                if (u.isEmpty()) { DriveUp.setUrl(this, ""); paintDrive(); toast("Đã bỏ nối Drive"); return@setPositiveButton }
                driveText.text = "Đang kiểm tra…"
                Thread {
                    val msg = try { "Đã nối, thư mục: " + DriveUp.ping(u) } catch (e: Exception) { null.also { err = e.message } }
                    runOnUiThread {
                        if (msg != null) { DriveUp.setUrl(this, u); paintDrive(); toast(msg) }
                        else driveText.text = "Chưa nối được: $err"
                    }
                }.start()
            }
            .setNeutralButton("Bỏ nối") { _, _ -> DriveUp.setUrl(this, ""); paintDrive() }
            .setNegativeButton("Đóng", null).show()
    }
    @Volatile private var err: String? = null

    private val timeFmt = java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.getDefault())

    /** Màn chính: dòng mở menu (có số lượt) + các lượt đang tải. Menu đang mở thì vẽ lại menu luôn. */
    private fun renderJobs() {
        val jobs = Jobs.all(this)
        val legacy = History.all(this)
        val key = jobs.joinToString { "${it.id}${it.status}${it.pct}${it.detail}${it.title}" } + legacy.size + (recentList != null)
        if (key == lastRender) return
        lastRender = key
        val total = jobs.size + legacy.size
        historyHead.text = if (total == 0) "Lượt tải gần đây" else "Lượt tải gần đây · $total   ›"
        history.removeAllViews()
        for (j in jobs.filter { it.status == Jobs.RUNNING }) history.addView(jobRow(j, withLink = false))
        recentList?.let { fillRecent(it, jobs, legacy) }
    }

    /** Menu riêng: mỗi lượt một dòng tên, dưới là link gốc bấm được, dưới nữa là trạng thái. */
    private fun openRecent() {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), dp(24)) }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(16), dp(24), dp(8))
        }
        val d = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar)
        head.addView(text("‹", 30f, ink).apply { setPadding(dp(16), 0, dp(16), dp(4)); setOnClickListener { d.dismiss() } })
        head.addView(text("Lượt tải gần đây", 22f, ink).apply { typeface = Typeface.SERIF })
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#1E1B18")) }
        page.addView(head)
        page.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        d.setContentView(page)
        d.window?.statusBarColor = Color.parseColor("#1E1B18")
        d.setOnDismissListener { recentList = null; lastRender = "" }
        recentList = list; lastRender = ""
        renderJobs()
        d.show()
    }

    private fun fillRecent(list: LinearLayout, jobs: List<Jobs.Job>, legacy: List<String>) {
        list.removeAllViews()
        if (jobs.isEmpty() && legacy.isEmpty()) { list.addView(text("Chưa có lượt tải nào.", 14f, dim)); return }
        for (j in jobs) list.addView(jobRow(j, withLink = true))
        // Lượt tải của bản cũ (chỉ là dòng chữ), giữ lại để không mất lịch sử.
        if (legacy.isNotEmpty()) list.addView(text(legacy.joinToString("\n"), 14f, dim).apply {
            setLineSpacing(0f, 1.3f); setPadding(0, dp(8), 0, 0)
        })
    }

    /** Tên dễ đọc: tiêu đề video; không có thì tên file bỏ đuôi "[ID].mp4". */
    private fun nameOf(j: Jobs.Job) = j.title.ifBlank {
        j.file.replace(Regex("""\s*\[[^\]]+]\.[A-Za-z0-9]+$"""), "").ifBlank { j.url }
    }

    private fun jobRow(j: Jobs.Job, withLink: Boolean): LinearLayout {
        val (mark, color) = when (j.status) {
            Jobs.RUNNING -> "↓" to gold; Jobs.DONE -> "✓" to ink; Jobs.CANCELED -> "–" to dim
            else -> "✗" to Color.parseColor("#E07A5F")
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8))
            isClickable = true; setBackgroundResource(android.R.drawable.list_selector_background)
            setOnClickListener { showJob(j) }
        }
        row.addView(text("$mark ${nameOf(j)}", 15f, ink).apply { setLineSpacing(0f, 1.2f) })
        if (withLink && j.url.isNotBlank()) row.addView(text(j.url, 13f, gold).apply {
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(16), dp(2), 0, 0)
            setOnClickListener {
                try { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(j.url))) }
                catch (e: Exception) { toast("Không mở được link") }
            }
        })
        val sub = when (j.status) {
            Jobs.RUNNING -> j.detail
            Jobs.FAILED -> j.reason.ifBlank { "Không rõ lỗi" } + "  · bấm để xem, thử lại"
            Jobs.CANCELED -> "Đã huỷ · bấm để tải lại"
            else -> if (j.link.isNotBlank()) "Đã lên Drive · Dạ khúc" else if (j.drive) "Chờ lên Drive · bấm thông báo hoặc bấm vào đây" else sizeLine(j)
        }
        val line = listOf(timeFmt.format(java.util.Date(j.time)), sub).filter { it.isNotBlank() }.joinToString("  ·  ")
        row.addView(text(line, 12f, if (j.status == Jobs.DONE) dim else color).apply { setPadding(dp(16), dp(2), 0, 0) })
        if (j.status == Jobs.RUNNING) row.addView(android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = j.pct !in 0..100; max = 100; progress = j.pct.coerceAtLeast(0)
            progressTintList = android.content.res.ColorStateList.valueOf(gold)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { leftMargin = dp(16) })
        return row
    }

    /** "52 MB · ước tính 50 MB": để so số trong bảng chọn với file thật. */
    private fun sizeLine(j: Jobs.Job) = if (j.size <= 0) "" else
        Sizes.human(j.size) + (if (j.est > 0) " · ước tính " + Sizes.human(j.est) else "")

    private fun showJob(j: Jobs.Job) {
        val b = android.app.AlertDialog.Builder(this)
            .setTitle(j.title.ifBlank { j.file.ifBlank { "Lượt tải" } })
        when (j.status) {
            Jobs.RUNNING -> b.setMessage("${j.detail}\n\n${j.url}")
                .setPositiveButton("Huỷ lượt tải") { _, _ -> DownloadService.cancel(this, j.id) }
                .setNegativeButton("Đóng", null)
            Jobs.DONE -> b.setMessage("${j.file}\n${j.detail.ifBlank { "Đã lưu ở Download/${DownloadService.FOLDER}" }}" + sizeLine(j).let { if (it.isBlank()) "" else "\n$it" } + "\n\n${j.url}")
                .setPositiveButton("Tải lại") { _, _ -> DownloadService.retry(this, j.id) }
                .setNegativeButton("Đóng", null)
                .apply {
                    if (j.link.isNotBlank()) setNeutralButton("Mở trên Drive") { _, _ ->
                        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(j.link)))
                    } else if (j.uris.isNotEmpty()) setNeutralButton("Lên Drive") { _, _ ->
                        try { startActivity(Drive.intent(this@MainActivity, j.uris.map { android.net.Uri.parse(it) }, j.mimes)) }
                        catch (e: Exception) { toast("Không mở được Drive (file đã bị xoá?)") }
                    }
                }
            else -> {
                val scroll = ScrollView(this)
                scroll.addView(text("Lý do: ${j.reason.ifBlank { if (j.status == Jobs.CANCELED) "Đã huỷ" else "Không rõ" }}\n\n${j.url}\n\nNhật ký:\n${j.log.takeLast(4000)}", 12f, ink)
                    .apply { setPadding(dp(24), dp(8), dp(24), dp(8)); setTextIsSelectable(true) })
                b.setView(scroll)
                    .setPositiveButton("Thử lại") { _, _ -> DownloadService.retry(this, j.id); toast("Đang thử lại…") }
                    .setNeutralButton("Chép lỗi") { _, _ ->
                        getSystemService(ClipboardManager::class.java).setPrimaryClip(
                            android.content.ClipData.newPlainText("Lỗi Tải Video", "${j.reason}\n${j.url}\n\n${j.log}"))
                        toast("Đã chép, dán gửi Claude")
                    }
                    .setNegativeButton("Đóng", null)
            }
        }
        b.show()
    }

    /** Kiểm tra kho GitHub; có bản mới thì nút chuyển sang "Cập nhật lên x.y", bấm là tải và mở trình cài. */
    private fun checkApp(userTap: Boolean) {
        Thread {
            val l = AppUpdater.latest()
            val cur = AppUpdater.currentCode(this)
            runOnUiThread {
                when {
                    l == null -> if (userTap) AppUpdater.openPage(this) // kho riêng tư hoặc mất mạng: mở trang tải
                    l.code > cur -> {
                        appUpdate.text = "Cập nhật app lên ${l.name}"
                        appUpdate.setTextColor(gold)
                        appUpdate.setOnClickListener { installApp(l) }
                        if (userTap) installApp(l)
                    }
                    userTap -> toast("Đang là bản mới nhất")
                }
            }
        }.start()
    }

    private fun installApp(l: AppUpdater.Latest) {
        appUpdate.isEnabled = false
        Thread {
            try {
                AppUpdater.downloadAndInstall(this, l) { p -> runOnUiThread { appUpdate.text = "Đang tải bản mới $p%" } }
                runOnUiThread { appUpdate.isEnabled = true; appUpdate.text = "Cập nhật app lên ${l.name}" }
            } catch (e: Exception) {
                runOnUiThread { appUpdate.isEnabled = true; appUpdate.text = "Tải bản mới lỗi, bấm để thử lại" }
            }
        }.start()
    }

    private fun text(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
