package vn.logan.taivideo

object Links {
    private val URL = Regex("""https?://\S+""")
    /** Lấy đường link đầu tiên trong đoạn chữ được chia sẻ (YouTube hay kèm tiêu đề phía trước). */
    fun first(text: String?): String? = text?.let { URL.find(it)?.value?.trimEnd('.', ',', ')', '"') }
}
