package org.moqui.mobile

import android.app.Activity
import android.app.PendingIntent
import android.content.*
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import org.moqui.simsms.SimProvider
import org.moqui.simsms.SimRole
import org.moqui.simsms.SimSms
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

internal class MmsFile(val name: String, val mime: String, val data: ByteArray) {
    init {
        require(data.size in 1..MAX_SIZE)
        require(name.matches(Regex("[a-zA-Z0-9_.-]{1,90}")))
        require(mime.matches(Regex("[a-zA-Z0-9.+_-]+/[a-zA-Z0-9.+_-]+")) && mime.length <= 120)
    }

    companion object {
        const val MAX_SIZE = 2_000_000
        fun read(context: Context, uri: android.net.Uri): MmsFile {
            require(uri.scheme == "content")
            val resolver = context.contentResolver
            val type = resolver.getType(uri) ?: "application/octet-stream"
            val title = resolver.query(uri, arrayOf("_display_name"), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }.orEmpty().replace(Regex("[^a-zA-Z0-9_.-]"), "_").trim('.').takeLast(90).ifEmpty { "file" }
            val data = ByteArrayOutputStream()
            requireNotNull(resolver.openInputStream(uri)).use { input ->
                val buffer = ByteArray(16384)
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    require(data.size() + n <= MAX_SIZE)
                    data.write(buffer, 0, n)
                }
            }
            return MmsFile(title, type, data.toByteArray())
        }
    }
}

/** One MMS with all recipients, never separate SMS messages. */
internal object MmsText {
    class UnknownResult : Exception()
    class TooLarge(val limit: Int) : Exception()
    @JvmOverloads fun encode(numbers: List<String>, text: String, transaction: String, attachment: MmsFile? = null): ByteArray {
        require(numbers.isNotEmpty() && numbers.all { it.matches(Regex("[+]?[0-9]{3,15}")) })
        val data = text.toByteArray()
        require(data.size <= 65535 && (data.isNotEmpty() || attachment != null))
        val out = ByteArrayOutputStream()
        fun bytes(vararg values: Int) = values.forEach { out.write(it) }
        fun ascii(value: String) { out.write(value.toByteArray(Charsets.US_ASCII)); out.write(0) }
        fun uint(value: Int) {
            if (value >= 16384) out.write(128 or (value shr 14))
            if (value >= 128) out.write(128 or ((value shr 7) and 127))
            out.write(value and 127)
        }
        // M-Send.req, transaction, MMS 1.2, MMSC inserts the From address.
        bytes(0x8c, 0x80, 0x98)
        ascii(transaction)
        bytes(0x8d, 0x92, 0x89, 1, 0x81)
        numbers.forEach { bytes(0x97); ascii("$it/TYPE=PLMN") }
        bytes(0x8a, 0x80, 0x84, 0xa3, if (attachment != null && data.isNotEmpty()) 2 else 1)
        if (data.isNotEmpty()) {
            uint(4)
            uint(data.size)
            bytes(3, 0x83, 0x81, 0xea)
            out.write(data)
        }
        if (attachment != null) {
            uint(attachment.mime.length + attachment.name.length + 3)
            uint(attachment.data.size)
            ascii(attachment.mime)
            bytes(0x8e) // Content-Location
            ascii(attachment.name)
            out.write(attachment.data)
        }
        return out.toByteArray()
    }

    fun send(context: Context, threadId: Long, numbers: List<String>, text: String, sub: Int, attachment: MmsFile?, complete: (Throwable?) -> Unit) {
        val app = context.applicationContext
        require(numbers.distinct().size == numbers.size)
        if (threadId > 0) {
            val current = SimProvider.recipients(app, threadId).map {
                android.telephony.PhoneNumberUtils.stripSeparators(providerAddress(it))
            }
            check(current.sorted() == numbers.sorted())
        }
        val token = UUID.randomUUID().toString()
        val data = encode(numbers, text, token, attachment)
        val max = runCatching { SimSms.smsManager(app, sub).carrierConfigValues.getInt("maxMessageSize") }
            .getOrDefault(0).takeIf { it > 0 } ?: 307200
        if (data.size > max) throw TooLarge(max)
        val file = File(SimSms.mmsDir(app), "reply-$token.pdu")
        if (SimRole.held(app)) {
            val part = File(SimSms.mmsDir(app), "part-$token")

            try {
                file.writeBytes(data)
                val args = JSONObject().put("tag", token).put("transactionId", token)
                    .put("numbers", JSONArray(numbers)).put("text", text).put("subId", sub)
                    .put("pduFile", file.absolutePath)
                attachment?.let {
                    part.writeBytes(it.data)
                    args.put("parts", JSONArray().put(JSONObject().put("name", it.name).put("location", it.name)
                        .put("file", part.absolutePath).put("contentType", it.mime)))
                }
                check(!JSONObject(SimSms.call(app, "sendMms", args.toString())).has("error"))
            } finally { part.delete(); file.delete() }
            Handler(Looper.getMainLooper()).post { complete(null) }
            return
        }
        val action = "${app.packageName}.MMS_RESULT.$token"
        val main = Handler(Looper.getMainLooper())
        val receiver = object : BroadcastReceiver(), Runnable {
            private val finished = java.util.concurrent.atomic.AtomicBoolean()
            fun finish(error: Throwable?, notify: Boolean = true) {
                if (!finished.compareAndSet(false, true)) return
                main.removeCallbacks(this)
                runCatching { app.unregisterReceiver(this) }
                file.delete()
                if (notify) complete(error)
            }
            override fun run() = finish(UnknownResult())
            override fun onReceive(c: Context, intent: Intent) {
                finish(if (resultCode == Activity.RESULT_OK) null else IllegalStateException("MMS failed"))
            }
        }
        try {
            file.writeBytes(data)
            ContextCompat.registerReceiver(app, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            main.postDelayed(receiver, 600000)
            val callback = PendingIntent.getBroadcast(app, 0, Intent(action).setPackage(app.packageName),
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE)
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.simsms", file)
            SimSms.smsManager(app, sub).sendMultimediaMessage(app, uri, null, null, callback)
        } catch (e: Exception) {
            receiver.finish(e, false)
            throw e
        }
    }
}
