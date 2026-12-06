package vn.logan.taivideo

import android.content.Context

/** Nhật ký 15 lượt tải gần nhất, lưu trong máy. */
object History {
    private const val KEY = "items"
    fun add(ctx: Context, line: String) {
        val p = ctx.getSharedPreferences("history", Context.MODE_PRIVATE)
        val old = p.getString(KEY, "")!!.split("\n").filter { it.isNotBlank() }
        val items = (listOf(line) + old).take(15)
        p.edit().putString(KEY, items.joinToString("\n")).apply()
    }
    fun all(ctx: Context): List<String> =
        ctx.getSharedPreferences("history", Context.MODE_PRIVATE)
            .getString(KEY, "")!!.split("\n").filter { it.isNotBlank() }
}
