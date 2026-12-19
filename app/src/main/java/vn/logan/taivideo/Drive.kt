package vn.logan.taivideo

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Đưa file vừa tải lên Google Drive bằng chính app Drive trên máy (cách Gallery/Files của Google,
 * Samsung My Files… vẫn dùng: Chia sẻ → Drive). App Drive tự lo tài khoản, thư mục, tải lên chạy nền
 * và tự nối lại khi rớt mạng, nên app mình không cần đăng nhập Google hay giữ mật khẩu gì.
 */
object Drive {
    const val PKG = "com.google.android.apps.docs"
    const val PHONE = "phone"; const val DRIVE = "drive"; const val AUTO = "auto"
    /** Ngưỡng của chế độ Tự động: file lớn hơn mức này không gửi thẳng cho Claude được, nên đưa lên Drive. */
    const val AUTO_BYTES = 30L * 1000 * 1000
    private const val PREF = "dest"

    fun mode(ctx: Context): String = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("mode", AUTO) ?: AUTO
    fun setMode(ctx: Context, m: String) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("mode", m).apply()

    fun wants(mode: String, totalBytes: Long) = mode == DRIVE || (mode == AUTO && totalBytes > AUTO_BYTES)

    fun installed(ctx: Context) = try { ctx.packageManager.getPackageInfo(PKG, 0); true } catch (_: Exception) { false }

    /** Mở màn "Tải lên Drive" của app Drive (chọn tài khoản/thư mục rồi bấm Lưu). Không có app Drive thì mở bảng Chia sẻ. */
    fun intent(ctx: Context, uris: List<Uri>, mimes: List<String>): Intent {
        val mime = mimes.distinct().singleOrNull() ?: "*/*"
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.type = mime
        // Cấp quyền đọc qua ClipData: chắc ăn khi mở từ thông báo (PendingIntent không tự chuyển EXTRA_STREAM).
        val clip = ClipData.newRawUri("", uris[0]); uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        send.clipData = clip
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (installed(ctx)) send.setPackage(PKG)
        else Intent.createChooser(send, "Lưu lên Drive").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
