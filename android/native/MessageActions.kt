package org.moqui.mobile

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

private val emojiChoices = listOf("👍" to "Like", "❤️" to "Love", "😂" to "Laugh",
    "😮" to "Surprise", "😢" to "Sad", "👎" to "Dislike")

internal fun excerpt(text: String): String {
    val compact = ReactionText.compact(text)
    if (compact.codePointCount(0, compact.length) <= 96) return compact
    return compact.substring(0, compact.offsetByCodePoints(0, 96)) + "…"
}

/** Fold an explicit quoted reaction only when exactly one loaded message matches. */
internal fun withReactions(messages: List<Bubble>): List<Bubble> {
    val originals = mutableMapOf<String, Int>()
    val rows = mutableListOf<Bubble>()
    for (message in messages) {
        val match = if (message.parts.isEmpty() && !message.status.startsWith("failed", true) &&
            !message.status.startsWith("sending", true)) ReactionText.parse(message.text) else null
        val index = match?.let { originals[it.quote] }
        if (match != null && index != null && index >= 0) {
            val original = rows[index]
            val who = if (message.mine) "You" else message.sender
            val current = original.reactions[who]
            if (!match.remove || current == match.emoji) {
                rows[index] = original.copy(reactions = if (match.remove) original.reactions - who
                    else original.reactions + (who to match.emoji))
                continue
            }
        }
        val full = ReactionText.compact(message.text)
        for (quote in setOf(full, excerpt(full))) {
            originals[quote] = if (quote in originals) -1 else rows.size
        }
        rows.add(message)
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
        val previous = bubble.reactions["You"]
        fun react(emoji: String) {
            if (input.text.isNotBlank()) {
                toast("Send or clear your draft before reacting.")
                return
            }
            draft(ReactionText.draft(emoji, bubble.text, previous))
        }
        val choices = box(false).apply { gravity = Gravity.CENTER }
        for ((emoji, title) in emojiChoices) {
            choices.addView(label(emoji, 23).apply {
                gravity = Gravity.CENTER
                contentDescription = if (previous == emoji) "Remove $title" else "React: $title"
                isFocusable = true
                background = ripple(pill(if (previous == emoji) selected else soft))
                setPadding(0,0,0,0)
                setOnClickListener { react(emoji) }
            }, LinearLayout.LayoutParams(dp(48),dp(48)).apply { marginEnd = dp(3) })
        }
        choices.addView(icon("Plus", "Choose another emoji") {
            val field = field("Emoji").apply { setSingleLine(); gravity = Gravity.CENTER }
            val picker = this@messageActions.dialog(AlertDialog.Builder(this)
                .setTitle("React with an emoji").setView(field)
                .setNegativeButton("Cancel", null).setPositiveButton("Use emoji", null))
            picker.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = field.text.toString().trim()
                if (!ReactionText.valid(value)) field.error = "Enter one emoji"
                else { picker.dismiss(); react(value) }
            }
        })
        if (previous != null && emojiChoices.none { it.first == previous })
            sheet.addView(button("Remove $previous") { react(previous) }, size())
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
