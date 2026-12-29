package com.floatingemail.app.data

object OtpExtractor {
    private val htmlTagRegex = Regex("<[^>]+>")
    private val keywordCodeRegex = Regex(
        """(?i)(?:otp|code|pin|verification|verify|passcode|security\s*code|confirmation)[^0-9]{0,24}(\d{4,8}|\d{3}[\s-]\d{3})"""
    )
    private val sixDigitRegex = Regex("""\b(\d{6})\b""")
    private val fallbackRegex = Regex("""\b(\d{4,8})\b""")
    private val ignoredYears = (2020..2035).map { it.toString() }.toSet()

    fun stripHtml(input: String): String = input
        .replace(Regex("""(?is)<style.*?</style>"""), " ")
        .replace(Regex("""(?is)<script.*?</script>"""), " ")
        .replace(htmlTagRegex, " ")
        .replace("&nbsp;", " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    fun extract(subject: String, textBody: String, htmlBody: String = ""): String? {
        val cleanHtml = if (htmlBody.isNotBlank()) stripHtml(htmlBody) else ""
        val combined = listOf(subject, textBody, cleanHtml).filter { it.isNotBlank() }.joinToString("\n")
        keywordCodeRegex.find(combined)?.groupValues?.getOrNull(1)?.let { return it.replace(" ", "").replace("-", "") }
        sixDigitRegex.findAll(combined).map { it.value }.firstOrNull()?.let { return it }
        return fallbackRegex.findAll(combined).map { it.value }.firstOrNull { it !in ignoredYears }
    }
}
