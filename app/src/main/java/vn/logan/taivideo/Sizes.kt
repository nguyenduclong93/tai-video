package vn.logan.taivideo

import org.json.JSONArray
import org.json.JSONObject

/**
 * Dung lượng ước tính cho bảng chọn chất lượng (v1.7).
 *
 * Trước đây app tự đoán yt-dlp sẽ chọn bản nào rồi cộng dung lượng, nên lệch ở 3 chỗ:
 *  1. Bản có sẵn tiếng (vd. 18 = 360p, các bản HLS 9x) vẫn cộng thêm một luồng tiếng, trong khi yt-dlp
 *     bỏ luồng tiếng thừa khi ghép (YoutubeDL._merge, không bật --audio-multistreams).
 *  2. Bản HLS (m3u8) không có dung lượng thật; tbr của nó là BANDWIDTH trong danh sách HLS = bitrate ĐỈNH
 *     (RFC 8216 §4.3.4.2), nhân với thời lượng ra số lớn hơn file thật.
 *  3. Cách xếp hạng của YouTube (_format_sort_fields: channels, proto...) khác cách app tự đoán.
 * Giờ: hỏi thẳng yt-dlp (chạy lại trên JSON đã đọc, không lên mạng) xem với mỗi độ phân giải nó sẽ tải
 * đúng những luồng nào, rồi cộng dung lượng của chính các luồng đó; luồng HLS thì lấy dung lượng thật của
 * bản https cùng độ phân giải, cùng codec (cùng một bản mã hoá, chỉ khác cách chia gói) nếu có.
 */
object Sizes {
    data class Fmt(
        val id: String, val height: Int, val vcodec: String, val acodec: String, val ext: String,
        val proto: String, val filesize: Long, val approx: Long, val tbr: Double,
    ) {
        val hasV get() = vcodec.isNotEmpty() && vcodec != "none"
        val hasA get() = acodec.isNotEmpty() && acodec != "none"
        val hls get() = proto.startsWith("m3u8")
        companion object {
            fun of(j: JSONObject) = Fmt(
                j.optString("format_id"), j.optInt("height", 0), j.optString("vcodec").let { if (it == "null") "" else it },
                j.optString("acodec").let { if (it == "null") "" else it }, j.optString("ext"), j.optString("protocol"),
                j.optLong("filesize", 0), j.optLong("filesize_approx", 0), j.optDouble("tbr", 0.0).let { if (it.isNaN()) 0.0 else it },
            )
        }
    }

    fun formats(info: JSONObject): List<Fmt> {
        val a = info.optJSONArray("formats") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Fmt::of) }
    }

    fun duration(info: JSONObject) = info.optDouble("duration", 0.0).let { if (it.isNaN()) 0.0 else it }

    /** Dung lượng một luồng: số thật → số yt-dlp ước → tbr × thời lượng. */
    fun raw(f: Fmt, dur: Double): Long = when {
        f.filesize > 0 -> f.filesize
        f.approx > 0 -> f.approx
        f.tbr > 0 && dur > 0 -> (f.tbr * 1000 / 8 * dur).toLong()
        else -> -1
    }

    private fun family(codec: String) = codec.substringBefore('.').lowercase()

    /** Một luồng sẽ tải. Luồng HLS: mượn dung lượng thật của bản https cùng độ phân giải + codec (+ tiếng m4a nếu nó có tiếng). */
    fun stream(f: Fmt, all: List<Fmt>, dur: Double): Long {
        if (f.filesize > 0 || !f.hls) return raw(f, dur)
        if (f.hasV) {
            val twin = all.lastOrNull {
                !it.hls && it.filesize > 0 && it.hasV && !it.hasA && it.height == f.height && family(it.vcodec) == family(f.vcodec)
            }
            if (twin != null) {
                if (!f.hasA) return twin.filesize
                val aud = all.lastOrNull { !it.hls && it.filesize > 0 && !it.hasV && it.hasA && it.ext == "m4a" }
                if (aud != null) return twin.filesize + aud.filesize
            }
        } else if (f.hasA) {
            all.lastOrNull { !it.hls && it.filesize > 0 && !it.hasV && it.hasA && family(it.acodec) == family(f.acodec) }
                ?.let { return it.filesize }
        }
        return raw(f, dur)
    }

    /** Các độ phân giải cho bảng chọn (giữ như cũ: mọi chiều cao 360..2160 có hình). */
    fun heights(all: List<Fmt>) = all.filter { it.hasV && it.height in 360..2160 }.map { it.height }.distinct().sortedDescending()

    /**
     * Ước tính nhanh hiện ngay trong lúc chờ yt-dlp trả lời: bản cuối (tốt nhất) đúng chiều cao, ưu tiên H.264,
     * CHỈ cộng tiếng khi bản đó không có sẵn tiếng.
     */
    fun quick(all: List<Fmt>, h: Int, dur: Double): Long {
        val atH = all.filter { it.hasV && it.height == h }
        val pick = atH.lastOrNull { it.vcodec.startsWith("avc1") } ?: atH.lastOrNull() ?: return -1
        val vs = stream(pick, all, dur)
        if (vs < 0 || pick.hasA) return vs
        val a = audioPick(all) ?: return vs
        val asz = stream(a, all, dur)
        return if (asz < 0) vs else vs + asz
    }

    fun audioPick(all: List<Fmt>): Fmt? {
        val auds = all.filter { !it.hasV && it.hasA }
        return auds.lastOrNull { it.ext == "m4a" } ?: auds.lastOrNull()
    }

    /**
     * Đọc kết quả `yt-dlp --load-info-json … -f "sel1,sel2,…" -J`: requested_downloads có đúng một phần tử cho
     * mỗi bộ chọn, theo đúng thứ tự (đã thử với yt-dlp 2026.12.12). Trả về dung lượng cho từng bộ chọn (-1 = không biết)
     * và chiều cao thật của bản được chọn.
     */
    fun picked(out: JSONObject, all: List<Fmt>, dur: Double): List<Pair<Long, Int>> {
        val reqs: JSONArray = out.optJSONArray("requested_downloads") ?: return emptyList()
        return (0 until reqs.length()).map { i ->
            val r = reqs.getJSONObject(i)
            val parts = r.optJSONArray("requested_formats")
            val streams = if (parts != null && parts.length() > 0) (0 until parts.length()).map { Fmt.of(parts.getJSONObject(it)) } else listOf(Fmt.of(r))
            val sizes = streams.map { stream(it, all, dur) }
            (if (sizes.any { it < 0 }) -1L else sizes.sum()) to r.optInt("height", 0)
        }
    }

    fun human(b: Long): String = when {
        b >= 1_000_000_000 -> String.format("%.1f GB", b / 1e9)
        b >= 10_000_000 -> "${Math.round(b / 1e6)} MB"
        else -> String.format("%.1f MB", (b / 1e6).coerceAtLeast(0.1))
    }
}
