package org.moqui.mobile

import android.content.Context
import android.net.Uri
import java.util.Locale
import org.moqui.simsms.SimProvider

/** Keep a group's participant set independent of the order Android returns its members in. */
internal fun conversationKey(members: List<String>): String {
    val ids = members.distinct().sorted()
    return if (ids.size == 1) ids.single() else ids.joinToString("|", "group:")
}

private val telPrefix = Regex("(?i)^tel:")
private val addressType = Regex("(?i)/TYPE=[a-z]+$")
internal fun providerAddress(address: String): String =
    address.trim().replaceFirst(telPrefix, "").replace(addressType, "").trim()

internal fun eligibleNumber(raw: String) = raw.matches(Regex("[+]?[0-9]{3,15}"))

private val opaqueAddress = Regex("(?i)^(?:sip:)?[a-z0-9_+=.-]{24,}(?:@.*)?$")
internal fun hiddenAddress(raw: String) = raw.isBlank() || raw.startsWith("unknown:") ||
    raw.equals("insert-address-token", true) || opaqueAddress.matches(raw)

internal fun historyKey(thread: Long, record: String, addresses: List<String>): String {
    if (addresses.isEmpty() || addresses.any(::hiddenAddress)) {
        return if (thread > 0) "unknown:thread:$thread" else "unknown:record:$record"
    }
    return conversationKey(addresses)
}

internal data class HistoryParts(val text: String, val files: List<ChatPart>)
internal data class HistoryPeople(val members: List<String>, val sender: String, val verified: Boolean)

/** Resolve Android's shared message store afresh on each reload. Never send to a guessed recipient. */
internal class PhoneHistory(private val context: Context, private val normalize: (String) -> String) {
    private val resolver = context.contentResolver
    private val canonical = mutableMapOf<Long, List<String>>()
    private fun clean(raw: String): String {
        val address = providerAddress(raw)
        return if (address.matches(Regex("[+0-9 ().-]+"))) android.telephony.PhoneNumberUtils.stripSeparators(address) else address
    }
    private fun participants(id: Long): List<String> {
        if (id <= 0) return emptyList()
        return canonical.getOrPut(id) {
            runCatching { SimProvider.recipients(context, id).map(::clean).filter { it.isNotBlank() }
                .distinctBy(normalize) }.getOrDefault(emptyList())
        }
    }

    fun people(thread: Long, message: Long, incoming: Boolean, needSender: Boolean): HistoryPeople {
        val known = participants(thread)
        if (known.isNotEmpty() && known.none(::hiddenAddress) && (!incoming || !needSender || known.size == 1)) return HistoryPeople(known, "", known.all(::eligibleNumber))
        val to = mutableListOf<String>()
        var from = ""
        runCatching {
            resolver.query(Uri.parse("content://mms/$message/addr"), arrayOf("type", "address"), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val value = clean(c.getString(1).orEmpty())
                    if (hiddenAddress(value)) continue
                    when (c.getInt(0)) {
                        137 -> from = value
                        151, 130, 129 -> to.add(value)
                    }
                }
            }
        }
        if (known.any(::hiddenAddress)) {
            // Opaque group IDs identify a thread, never a number to reply to.
            return HistoryPeople(known, from, false)
        }
        if (known.isNotEmpty()) return HistoryPeople(known, from, known.all(::eligibleNumber))
        // An incoming To header can include our own SIM. Do not offer reply-all without confirmation.
        val addresses = if (incoming && from.isNotEmpty() && to.size <= 1) listOf(from)
            else (if (incoming) listOf(from) + to else to).filter { it.isNotBlank() }.distinctBy(normalize)
        return HistoryPeople(addresses, from, false)
    }

    fun parts(message: Long): HistoryParts {
        val text = mutableListOf<String>()
        val files = mutableListOf<ChatPart>()
        resolver.query(Uri.parse("content://mms/$message/part"),
            arrayOf("_id","ct","text","name","cl"), null, null, "_id ASC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val type = c.getString(1).orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
                val name = c.getString(3) ?: c.getString(4).orEmpty()
                if (type == "application/smil") continue
                if (type == "text/plain") {
                    val value = c.getString(2) ?: runCatching {
                        resolver.openInputStream(Uri.parse("content://mms/part/$id"))?.bufferedReader()?.use {
                            val buffer = CharArray(65536)
                            var n = 0
                            while (n < buffer.size) {
                                val count = it.read(buffer, n, buffer.size - n)
                                if (count <= 0) break
                                n += count
                            }
                            String(buffer, 0, n)
                        }
                    }.getOrNull()
                    if (!value.isNullOrBlank()) { text.add(value); continue }
                }
                if (id > 0) files.add(ChatPart(id, type.ifBlank { "application/octet-stream" }, name))
            }
        } ?: error("MMS parts unavailable")
        return HistoryParts(text.joinToString("\n"), files)
    }
}
