package vn.logan.taivideo

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Đẩy file thẳng lên thư mục Drive "Dạ khúc", không lưu lại trên máy.
 *
 * Cách làm (giao thức "resumable upload" chính thức của Drive API, cách app Drive/Photos dùng cho file lớn):
 * 1. Gọi script Google Apps Script của chính Logan (chạy bằng tài khoản của anh, nằm trong Drive của anh):
 *    script mở một "phiên tải lên" vào thư mục Dạ khúc và trả về địa chỉ phiên (session URI).
 *    App không giữ mật khẩu hay mã đăng nhập Google nào; địa chỉ phiên chỉ dùng được cho đúng một file.
 * 2. App gửi file vào địa chỉ phiên theo từng khúc 8 MB. Rớt mạng thì hỏi Drive đã nhận tới đâu rồi gửi tiếp.
 */
object DriveUp {
    private const val PREF = "driveup"
    var CHUNK = 32 * 256 * 1024 // 8 MB, phải là bội số của 256 KB

    fun url(ctx: Context): String = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("url", "") ?: ""
    fun setUrl(ctx: Context, u: String) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("url", u.trim()).apply()
    fun ready(ctx: Context) = url(ctx).startsWith("https://script.google.com/")

    data class Result(val id: String, val link: String)

    /** Hỏi script: còn chạy không, thư mục nào. Trả về tên thư mục, lỗi thì ném lỗi có lý do. */
    fun ping(base: String): String {
        val j = getJson("$base?ping=1")
        j.optString("error").takeIf { it.isNotBlank() }?.let { throw IOException(it) }
        return j.optString("folder", "?")
    }

    fun upload(base: String, f: File, mime: String, source: String, progress: (Long, Long) -> Unit, log: (String) -> Unit): Result {
        val total = f.length()
        var (session, token) = newSession(base, f.name, mime, total, source)
        // Địa chỉ phiên thường tự đủ quyền; nếu Drive đòi mã (401/403) thì mới kèm mã tạm 1 giờ do script cấp.
        var auth = false
        var sent = 0L
        var fails = 0
        RandomAccessFile(f, "r").use { raf ->
            while (true) {
                try {
                    if (sent >= total && total > 0) {
                        // Đã gửi đủ mà chưa nhận kết quả (mất mạng ở khúc cuối): hỏi lại trạng thái.
                        val st = status(session, total, if (auth) token else "")
                        st.first?.let { return it }; sent = st.second; continue
                    }
                    val end = minOf(sent + CHUNK, total) - 1
                    val len = (end - sent + 1).toInt()
                    val buf = ByteArray(len); raf.seek(sent); raf.readFully(buf)
                    val c = (URL(session).openConnection() as HttpURLConnection).apply {
                        requestMethod = "PUT"; doOutput = true; connectTimeout = 30000; readTimeout = 120000; instanceFollowRedirects = false
                        setFixedLengthStreamingMode(len)
                        setRequestProperty("Content-Range", "bytes $sent-$end/$total")
                        if (auth && token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
                    }
                    c.outputStream.use { it.write(buf) }
                    when (val code = c.responseCode) {
                        200, 201 -> return parse(c.inputStream.bufferedReader().readText())
                        308 -> { sent = rangeEnd(c.getHeaderField("Range")); fails = 0; progress(sent, total) }
                        401, 403 -> if (!auth && token.isNotBlank()) { log("Drive đòi mã ($code), gửi kèm mã của script"); auth = true }
                            else throw IOException("Drive từ chối ($code): ${c.errorStream?.bufferedReader()?.readText()?.take(200)}")
                        404, 410 -> { log("Phiên Drive hết hạn ($code), mở phiên mới"); newSession(base, f.name, mime, total, source).let { session = it.first; token = it.second }; sent = 0 }
                        else -> throw IOException("Drive trả mã $code: ${c.errorStream?.bufferedReader()?.readText()?.take(200)}")
                    }
                } catch (e: IOException) {
                    if (++fails > 6) throw IOException("Lên Drive lỗi sau 6 lần thử: ${e.message}")
                    log("Lên Drive rớt (${e.message}), thử lại lần $fails")
                    Thread.sleep(2000L * fails)
                    try { val st = status(session, total, if (auth) token else ""); st.first?.let { return it }; sent = st.second } catch (_: IOException) { }
                }
            }
        }
    }

    private fun newSession(base: String, name: String, mime: String, size: Long, source: String): Pair<String, String> {
        fun q(s: String) = URLEncoder.encode(s, "UTF-8")
        val j = getJson("$base?name=${q(name)}&mime=${q(mime)}&size=$size&src=${q(source)}")
        j.optString("error").takeIf { it.isNotBlank() }?.let { throw IOException("Script Drive báo: $it") }
        return j.optString("session").ifBlank { throw IOException("Script Drive không trả địa chỉ phiên") } to j.optString("token")
    }

    /** Hỏi Drive đã nhận bao nhiêu byte (PUT rỗng với Content-Range bytes * /tổng). Xong rồi thì trả kết quả. */
    private fun status(session: String, total: Long, token: String): Pair<Result?, Long> {
        val c = (URL(session).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"; doOutput = true; setFixedLengthStreamingMode(0); instanceFollowRedirects = false
            setRequestProperty("Content-Range", "bytes */$total"); connectTimeout = 30000; readTimeout = 60000
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
        }
        c.outputStream.close()
        return when (val code = c.responseCode) {
            200, 201 -> parse(c.inputStream.bufferedReader().readText()) to total
            308 -> null to rangeEnd(c.getHeaderField("Range"))
            else -> throw IOException("Hỏi trạng thái Drive lỗi $code")
        }
    }

    private fun rangeEnd(h: String?): Long = h?.substringAfterLast('-')?.trim()?.toLongOrNull()?.plus(1) ?: 0L

    private fun parse(body: String): Result {
        val j = try { JSONObject(body) } catch (_: Exception) { JSONObject() }
        val id = j.optString("id")
        return Result(id, j.optString("webViewLink").ifBlank { if (id.isNotBlank()) "https://drive.google.com/file/d/$id/view" else "" })
    }

    private fun getJson(u: String): JSONObject {
        // Web app của Apps Script trả lời qua một lần chuyển hướng sang script.googleusercontent.com (HttpURLConnection tự theo).
        val c = (URL(u).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true; connectTimeout = 30000; readTimeout = 60000
        }
        val code = c.responseCode
        val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
        if (code !in 200..299) throw IOException("Script Drive trả mã $code")
        return try { JSONObject(body) } catch (_: Exception) {
            throw IOException(if ("<html" in body.lowercase()) "Script chưa mở cho 'Bất kỳ ai' hoặc địa chỉ sai" else "Script trả về không đọc được")
        }
    }
}
