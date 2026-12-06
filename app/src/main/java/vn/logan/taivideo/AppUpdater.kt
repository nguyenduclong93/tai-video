package vn.logan.taivideo

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Tự cập nhật app (cách của Seal): đọc apk/version.json trên kho GitHub,
 * có bản mới thì tải APK về thư mục riêng của app rồi mở trình cài của Android.
 */
object AppUpdater {
    private val BASE = BuildConfig.UPDATE_BASE
    const val PAGE = "https://github.com/nguyenduclong93/tai-video/tree/main/apk"

    data class Latest(val code: Int, val name: String, val apk: String)

    /** null = không đọc được (mất mạng hoặc kho đang riêng tư). */
    fun latest(): Latest? = try {
        val c = URL(BASE + "version.json").openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 10000
        if (c.responseCode != 200) null else {
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            Latest(j.getInt("versionCode"), j.getString("versionName"), j.getString("apk"))
        }
    } catch (_: Exception) { null }

    fun currentCode(ctx: Context): Int =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode.toInt()

    /** Tải APK (báo tiến độ 0..100) rồi mở màn hình cài đặt. */
    fun downloadAndInstall(ctx: Context, l: Latest, progress: (Int) -> Unit) {
        val dir = File(ctx.getExternalFilesDir(null), "apk").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, l.apk)
        val c = URL(BASE + Uri.encode(l.apk)).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        val total = c.contentLengthLong
        c.inputStream.use { inp -> f.outputStream().use { out ->
            val buf = ByteArray(64 * 1024); var done = 0L; var n: Int
            while (inp.read(buf).also { n = it } > 0) {
                out.write(buf, 0, n); done += n
                if (total > 0) progress((done * 100 / total).toInt())
            }
        } }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        ctx.startActivity(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openPage(ctx: Context) = ctx.startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse(PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
