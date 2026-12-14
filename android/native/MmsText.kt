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

/** Text-only MMS replies to an existing conversation. Never fan a group out into individual SMS. */
internal object MmsText {
    fun encode(numbers: List<String>, text: String, transaction: String): ByteArray {
        require(numbers.isNotEmpty() && numbers.all { it.matches(Regex("[+]?[0-9]{3,15}")) })
        val data = text.toByteArray()
        require(data.size in 1..65535)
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
        // Personal, application/vnd.wap.multipart.mixed, one UTF-8 text/plain part.
        bytes(0x8a, 0x80, 0x84, 0xa3, 1, 4)
        uint(data.size)
        bytes(3, 0x83, 0x81, 0xea)
        out.write(data)
        return out.toByteArray()
    }

    fun send(context: Context, threadId: Long, numbers: List<String>, text: String, sub: Int) {
        val app = context.applicationContext
        val current = SimProvider.recipients(app, threadId).map { android.telephony.PhoneNumberUtils.stripSeparators(it) }
        check(current.sorted() == numbers.sorted())
        val token = UUID.randomUUID().toString()
        val data = encode(numbers, text, token)
        val file = File(SimSms.mmsDir(app), "reply-$token.pdu")
        file.writeBytes(data)
        if (SimRole.held(app)) {
            try {
                val args = JSONObject().put("tag", token).put("transactionId", token)
                    .put("numbers", JSONArray(numbers)).put("text", text).put("subId", sub)
                    .put("pduFile", file.absolutePath)
                check(!JSONObject(SimSms.call(app, "sendMms", args.toString())).has("error"))
            } finally { file.delete() }
            return
        }
        val action = "${app.packageName}.MMS_RESULT.$token"
        val main = Handler(Looper.getMainLooper())
        val receiver = object : BroadcastReceiver(), Runnable {
            override fun run() {
                main.removeCallbacks(this)
                runCatching { app.unregisterReceiver(this) }
                file.delete()
            }
            override fun onReceive(c: Context, intent: Intent) {
                run()
                if (resultCode != Activity.RESULT_OK) android.widget.Toast.makeText(app, "MMS could not be sent", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        try {
            ContextCompat.registerReceiver(app, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            main.postDelayed(receiver, 600000)
            val callback = PendingIntent.getBroadcast(app, 0, Intent(action).setPackage(app.packageName),
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE)
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.simsms", file)
            SimSms.smsManager(app, sub).sendMultimediaMessage(app, uri, null, null, callback)
        } catch (e: Exception) {
            receiver.run()
            throw e
        }
    }
}
