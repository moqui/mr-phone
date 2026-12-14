package org.moqui.mobile

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

private val emojiChoices = listOf("👍" to "Like", "❤️" to "Love", "😂" to "Laugh",
    "😮" to "Surprise", "😢" to "Sad", "👎" to "Dislike")

private fun excerpt(text: String): String {
    val compact = text.trim().replace(Regex("\\s+"), " ")
    if (compact.codePointCount(0, compact.length) <= 96) return compact
    return compact.substring(0, compact.offsetByCodePoints(0, 96)) + "…"
}

/** Fold an explicit quoted reaction only when exactly one loaded message matches. */
internal fun withReactions(messages: List<Bubble>): List<Bubble> {
    val originals = mutableMapOf<String, Int>()
    val rows = mutableListOf<Bubble>()
    val pattern = Regex("Added (👍|❤️|😂|😮|😢|👎) to “(.+)”")
    for (message in messages) {
        val match = pattern.matchEntire(message.text)
        val index = match?.let { originals[it.groupValues[2]] }
        if (match != null && index != null && index >= 0 && message.status.lowercase() !in listOf("failed", "sending…", "sending") && !message.status.startsWith("failed:")) {
            val original = rows[index]
            val who = if (message.mine) "You" else message.sender
            rows[index] = original.copy(reactions = original.reactions + (who to match.groupValues[1]))
        } else {
            val quote = excerpt(message.text)
            originals[quote] = if (quote in originals) -1 else rows.size
            rows.add(message)
        }
    }
    return rows
}

internal fun PhoneHomeActivity.messageActions(bubble: Bubble, input: EditText?, transport: String) {
    val sheet = box().apply {
        setPadding(dp(16), dp(18), dp(16), dp(18))
        background = pill(paper, 26).apply {
            val r = dp(26).toFloat()
            cornerRadii = floatArrayOf(r,r,r,r,0f,0f,0f,0f)
        }
    }
    val dialog = dialog(AlertDialog.Builder(this).setView(sheet))
    dialog.window?.apply {
        addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setGravity(Gravity.BOTTOM)
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    fun draft(text: String) {
        dialog.dismiss()
        if (input == null || !input.isShown || !input.isEnabled) return
        val existing = input.text.toString()
        input.setText(if (existing.isEmpty()) text else "$text\n$existing")
        input.setSelection(input.length())
        input.requestFocus()
    }
    val pending = bubble.mine && bubble.status.startsWith("Sending", ignoreCase = true)
    val failed = bubble.mine && bubble.status.startsWith("Failed", ignoreCase = true)
    if (pending) sheet.addView(caption("Sending…"), size())
    if (failed) {
        sheet.addView(caption("Message not sent"), size())
        if (input != null) sheet.addView(button("Edit and retry") { draft(bubble.text) }, size())
    }
    if (!pending && !failed && input != null && input.isShown && input.isEnabled) {
        val choices = box(false).apply { gravity = Gravity.CENTER }
        for ((emoji, title) in emojiChoices) {
            choices.addView(label(emoji, 23).apply {
                gravity = Gravity.CENTER
                contentDescription = "React: $title"
                isFocusable = true
                background = ripple(pill(soft))
                setPadding(0,0,0,0)
                setOnClickListener { draft("Added $emoji to “${excerpt(bubble.text)}”") }
            }, LinearLayout.LayoutParams(dp(48),dp(48)).apply { marginEnd = dp(3) })
        }
        sheet.addView(HorizontalScrollView(this).apply {
            isFillViewport = true
            addView(choices)
        }, size())
        sheet.addView(caption("Review before sending as $transport"), size())
        sheet.addView(button("Reply") { draft("“${excerpt(bubble.text)}”\n") }, size())
    }
    sheet.addView(button("Copy text") {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Message", bubble.text))
        dialog.dismiss()
    }, size())
}
