package vn.logan.taivideo

object Links {
    private val URL = Regex("""https?://\S+""")
    fun isInstagram(url: String) = Regex("""^https?://([a-z0-9-]+\.)?(instagram\.com|instagr\.am)/""").containsMatchIn(url)
    /** Lấy đường link đầu tiên trong đoạn chữ được chia sẻ (YouTube hay kèm tiêu đề phía trước). */
    fun first(text: String?): String? = text?.let { URL.find(it)?.value?.trimEnd('.', ',', ')', '"') }
}
