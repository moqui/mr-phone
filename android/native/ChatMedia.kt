package org.moqui.mobile

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.FileProvider
import org.moqui.simsms.SimSms
import java.io.File
import java.util.concurrent.Executors

data class ChatPart(val id: Long, val type: String, val name: String) {
    val category get() = when (type.substringBefore('/')) {
        "image" -> "Photos"
        "video" -> "Videos"
        "audio" -> "Audio"
        else -> "Files"
    }
    val uri get() = Uri.parse("content://mms/part/$id")
    val description get() = name.ifBlank { type }
}

internal val searchKinds = listOf("All", "Photos", "Videos", "Audio", "Files", "Links")
private val link = Regex("""(?i)\b(?:https?://|www\.)[^\s]+""")
internal fun matchesMedia(kind: String, term: String, text: String, parts: List<ChatPart>): Boolean {
    if (kind == "Links" && !link.containsMatchIn(text)) return false
    val candidates = if (kind == "All" || kind == "Links") parts else parts.filter { it.category == kind }
    if (kind != "All" && kind != "Links" && candidates.isEmpty()) return false
    return text.contains(term, true) || candidates.any {
        it.name.contains(term, true) || it.type.contains(term, true) || it.category.contains(term, true)
    }
}

/** Decode bounded thumbnails away from the provider queries. Only share a selected part with a viewer. */
private val decoding = Executors.newSingleThreadExecutor()
internal fun PhoneHomeActivity.attachment(part: ChatPart, parent: LinearLayout, side: Int, actions: (() -> Unit)? = null) {
    val row = box().apply {
        gravity = side
        setPadding(dp(4),dp(4),dp(4),dp(4))
        background = pill(soft, 18)
        contentDescription = "Open " + part.description
        isFocusable = true
        setOnClickListener { openAttachment(part) }
        setOnLongClickListener {
            val options = if (actions == null) arrayOf("Open", "Share") else arrayOf("Open", "Share", "Message actions")
            dialog(android.app.AlertDialog.Builder(this@attachment).setTitle(part.description)
                .setItems(options) { _, i -> if (i == 2) actions?.invoke() else openAttachment(part, i == 1) })
            true
        }
    }
    parent.addView(row, LinearLayout.LayoutParams(-2, -2).apply { gravity = side; topMargin = dp(4) })
    row.addView(label(part.description, 14, accent).apply {
        maxWidth = dp(218)
        maxLines = 2
        setPadding(dp(10),dp(10),dp(10),dp(10))
    })
    if (part.category != "Photos") return
    row.post {
        decoding.execute {
            if (!row.isAttachedToWindow) return@execute
            val bitmap = runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(part.uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                if (opts.outWidth <= 0 || opts.outHeight <= 0) return@runCatching null
                while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > 420)
                    opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
                opts.inJustDecodeBounds = false
                contentResolver.openInputStream(part.uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            }.getOrNull() ?: return@execute
            runOnUiThread {
                if (row.isAttachedToWindow) row.addView(ImageView(this).apply {
                    setImageBitmap(bitmap)
                    adjustViewBounds = true
                    maxHeight = dp(200)
                }, 0, LinearLayout.LayoutParams(dp(218), -2))
            }
        }
    }
}

private fun PhoneHomeActivity.openAttachment(part: ChatPart, share: Boolean = false) {
    decoding.execute {
        val uri = runCatching {
            val dir = File(SimSms.mmsDir(this), "view").apply { mkdirs() }
            dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3600000 }?.forEach { it.delete() }
            val file = File.createTempFile("part-", ".bin", dir)
            try {
                checkNotNull(contentResolver.openInputStream(part.uri)).use { input ->
                    file.outputStream().use { output ->
                        val buf = ByteArray(8192)
                        var size = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            size += n
                            require(size <= 32 * 1024 * 1024)
                            output.write(buf, 0, n)
                        }
                    }
                }
                FileProvider.getUriForFile(this, "$packageName.simsms", file,
                    part.name.substringAfterLast('/').replace(Regex("[^a-zA-Z0-9_. -]"), "_").takeLast(96).ifBlank { "attachment" })
            } catch (e: Exception) { file.delete(); throw e }
        }.getOrNull()
        runOnUiThread {
            if (!isResumedForMedia()) return@runOnUiThread
            if (uri == null) toast("Could not open this attachment.")
            else {
                val intent = if (share) Intent(Intent.ACTION_SEND).setType(part.type).putExtra(Intent.EXTRA_STREAM, uri)
                    else Intent(Intent.ACTION_VIEW).setDataAndType(uri, part.type)
                intent.clipData = android.content.ClipData.newUri(contentResolver, part.description, uri)
                open(Intent.createChooser(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    if (share) "Share attachment" else "Open attachment"))
            }
        }
    }
}
private fun PhoneHomeActivity.isResumedForMedia() =
    lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
