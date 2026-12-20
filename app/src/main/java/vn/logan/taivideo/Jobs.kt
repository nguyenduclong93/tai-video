package vn.logan.taivideo

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Danh sách lượt tải (kiểu bảng "Tác vụ" của Seal/YTDLnis): mỗi lượt có trạng thái
 * đang tải / xong / lỗi / đã huỷ, phần trăm, lý do lỗi và nhật ký đầy đủ để chép ra.
 * Lưu trong máy, giữ 30 lượt gần nhất.
 */
object Jobs {
    const val RUNNING = "running"; const val DONE = "done"; const val FAILED = "failed"; const val CANCELED = "canceled"
    private const val PREF = "jobs"; private const val KEY = "items"; private const val MAX = 30

    data class Job(
        val id: Int, val time: Long, val url: String, var title: String,
        val format: String, val audioOnly: Boolean,
        var status: String = RUNNING, var pct: Int = -1, var detail: String = "",
        var reason: String = "", var log: String = "", var file: String = "",
        val est: Long = -1, var size: Long = -1,
        val dest: String = Drive.PHONE, var uris: List<String> = emptyList(), var mimes: List<String> = emptyList(),
        var drive: Boolean = false, var link: String = "",
    ) {
        fun toJson() = JSONObject().put("id", id).put("time", time).put("url", url).put("title", title)
            .put("format", format).put("audio", audioOnly).put("status", status).put("pct", pct)
            .put("detail", detail).put("reason", reason).put("log", log).put("file", file)
            .put("est", est).put("size", size)
            .put("dest", dest).put("uris", JSONArray(uris)).put("mimes", JSONArray(mimes)).put("drive", drive).put("link", link)
        companion object {
            fun of(j: JSONObject) = Job(j.getInt("id"), j.getLong("time"), j.getString("url"), j.optString("title"),
                j.optString("format"), j.optBoolean("audio"), j.optString("status", FAILED), j.optInt("pct", -1),
                j.optString("detail"), j.optString("reason"), j.optString("log"), j.optString("file"),
                j.optLong("est", -1), j.optLong("size", -1),
                j.optString("dest", Drive.PHONE), strs(j.optJSONArray("uris")), strs(j.optJSONArray("mimes")), j.optBoolean("drive"), j.optString("link"))
            private fun strs(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
        }
    }

    @Synchronized
    fun all(ctx: Context): List<Job> {
        val s = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return try { JSONArray(s).let { a -> (0 until a.length()).map { Job.of(a.getJSONObject(it)) } } }
        catch (_: Exception) { emptyList() }
    }

    @Synchronized
    fun get(ctx: Context, id: Int) = all(ctx).firstOrNull { it.id == id }

    @Synchronized
    fun put(ctx: Context, job: Job) {
        val list = all(ctx).filter { it.id != job.id }.toMutableList()
        list.add(0, job)
        list.sortByDescending { it.time }
        val a = JSONArray(); list.take(MAX).forEach { a.put(it.toJson()) }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, a.toString()).apply()
    }

    /** Lượt "đang tải" còn sót lại khi app bị tắt giữa chừng thì coi là lỗi, để còn bấm Thử lại. */
    @Synchronized
    fun markStale(ctx: Context, liveIds: Set<Int>) {
        all(ctx).filter { it.status == RUNNING && it.id !in liveIds }.forEach {
            it.status = FAILED; it.reason = "Bị dừng giữa chừng (app hoặc máy đã tắt tiến trình tải)"; put(ctx, it)
        }
    }
}
