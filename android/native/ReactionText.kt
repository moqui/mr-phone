package org.moqui.mobile

/** Text fallbacks only. The provider keeps the original, including formatting marks. */
internal object ReactionText {
    private val marks = Regex("[\u200B\u200E\u200F\u2060\u2066-\u2069\uFEFF]")
    private val spaces = Regex("[\\s\\p{Z}]+")
    private val pairs = mapOf('“' to '”', '"' to '"', '«' to '»', '‘' to '’')
    private val words = mapOf("Loved" to "❤️", "Liked" to "👍", "Disliked" to "👎",
        "Laughed at" to "😂", "Emphasized" to "‼️", "Questioned" to "❓")
    private val removals = mapOf("Removed a heart from" to "❤️", "Removed a like from" to "👍",
        "Removed a dislike from" to "👎", "Removed a laugh from" to "😂",
        "Removed an emphasis from" to "‼️", "Removed a question mark from" to "❓")
    private val syntax = Regex("""^(?:(Added|Reacted|Removed) )?(\S{1,48}) (to|from) (.+)$""")
    private const val part = """[🀀-🫿☀-➿‼⁉™ℹ↔-↙↩↪⌚-⏿▪-◾⬅-⭿⭐⭕〰〽㊗㊙©®]️?[🏻-🏿]?"""
    private val single = Regex("""(?:[🇦-🇿]{2}|[0-9#*]️?⃣|$part(?:\u200D$part)*)""")
    data class Parsed(val emoji: String, val quote: String, val remove: Boolean)

    fun valid(emoji: String) = emoji.codePointCount(0, emoji.length) <= 48 && single.matches(emoji)
    fun compact(text: String) = spaces.replace(marks.replace(text, ""), " ").trim()
    private fun unquote(s: String): String? {
        if (s.length < 2 || pairs[s.first()] != s.last()) return null
        return s.substring(1, s.lastIndex).trim().takeIf { it.isNotEmpty() }
    }
    private fun canonical(emoji: String) = if (emoji == "❤") "❤️" else emoji

    fun parse(text: String): Parsed? {
        val clean = compact(text)
        val body = unquote(clean) ?: clean
        val match = syntax.matchEntire(body)
        if (match != null) {
            val (verb, token, prep, quoted) = match.destructured
            if (!valid(token) || (verb != "Removed" && prep != "to")) return null
            return Parsed(canonical(token), unquote(quoted) ?: return null, verb == "Removed")
        }
        val start = body.indexOfFirst { it in pairs }
        if (start <= 0 || body[start - 1] != ' ') return null
        val verb = body.substring(0, start - 1)
        val emoji = words[verb] ?: removals[verb] ?: return null
        return Parsed(emoji, unquote(body.substring(start)) ?: return null, verb in removals)
    }

    fun preview(text: String): String {
        val parsed = parse(text) ?: return text
        return if (parsed.remove) "Removed ${parsed.emoji}" else "${parsed.emoji} · ${parsed.quote}"
    }

    fun draft(emoji: String, original: String, previous: String?): String {
        require(valid(emoji))
        val quote = excerpt(original)
        return if (canonical(emoji) == previous) "Removed $emoji from “$quote”"
            else "\u200B$emoji\u200B to “$quote”"
    }
}
