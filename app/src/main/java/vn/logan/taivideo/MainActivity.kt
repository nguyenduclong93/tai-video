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
    companion object { const val EXTRA_INSTALL = "install" }
    private val ink = Color.parseColor("#F2EBDD")
    private val dim = Color.parseColor("#9C9384")
    private val gold = Color.parseColor("#C9A86A")
    private lateinit var history: TextView
    private lateinit var versionText: TextView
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

        col.addView(text("Gần đây", 13f, gold).apply { setPadding(0, dp(32), 0, dp(8)) })
        history = text("", 14f, ink).apply { setLineSpacing(0f, 1.3f) }
        col.addView(history)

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
        val items = History.all(this)
        history.text = if (items.isEmpty()) "Chưa có lượt tải nào." else items.joinToString("\n")
        Thread {
            val v = Engine.version(this)
            runOnUiThread { versionText.text = "Trình tải: $v · lưu ở Download/${DownloadService.FOLDER}" }
        }.start()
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
