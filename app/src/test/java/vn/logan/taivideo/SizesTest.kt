package vn.logan.taivideo

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Dữ liệu thử: danh sách định dạng kiểu YouTube (có bản 18 sẵn tiếng, bản HLS 96 sẵn tiếng), kết quả thật của yt-dlp 2026.12.12. */
class SizesTest {
    private fun res(n: String) = JSONObject(javaClass.classLoader!!.getResource(n)!!.readText())
    private val info = res("info.json")
    private val all = Sizes.formats(info)
    private val dur = Sizes.duration(info)

    @Test fun pickedFollowsYtDlp() {
        val p = Sizes.picked(res("picked.json"), all, dur).map { it.first }
        // 1440 = vp9 271 + opus 251; 1080 = 137 + 140; 720; 480; 360 = bản 18 (đã có tiếng, KHÔNG cộng thêm); chỉ tiếng
        assertEquals(listOf(154_000_000L, 83_900_000L, 23_900_000L, 13_900_000L, 12_000_000L, 3_900_000L), p)
    }

    @Test fun quickDoesNotAddAudioToMuxed() {
        assertEquals(12_000_000L, Sizes.quick(all, 360, dur))     // trước đây 15,9 MB
        assertEquals(83_900_000L, Sizes.quick(all, 1080, dur))
    }

    @Test fun hlsUsesHttpsTwin() {
        // yt-dlp chọn bản HLS 96 (1080p, sẵn tiếng): tbr đỉnh 4500 kbps × 240 s = 135 MB; file thật ≈ 137 + 140 = 83,9 MB
        val p = Sizes.picked(res("picked_hls.json"), all, dur)
        assertEquals(83_900_000L, p.single().first)
    }

    @Test fun human() {
        assertEquals("84 MB", Sizes.human(83_900_000L))
        assertEquals(true, Sizes.human(3_900_000L).matches(Regex("3[.,]9 MB")))
    }
}
