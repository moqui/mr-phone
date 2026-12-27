package journeys

import android.content.Intent
import android.os.Bundle
import android.provider.Telephony
import android.telephony.SmsMessage
import androidx.core.app.NotificationCompat
import journeys.Journey.Step
import journeys.Journey.check
import journeys.Journey.same
import org.json.JSONArray
import org.json.JSONObject
import org.moqui.simsms.SimNotifications
import org.moqui.simsms.SmsDeliverReceiver

/** Story ReceiveTexts: the released SMS_DELIVER receiver, the text's notification and its Reply. */
object ReceiveTexts {
    @JvmField val STEPS = arrayOf(
        Step("cv1tx A text in three parts is kept as one message in Android's store before its notification", "cv1tx"),
        Step("cv2nt The notification on Texts shows the contact's name with Reply and Mark read; a picture alone reads Picture; nothing says it was seen", "cv2nt"),
        Step("cv3rp Reply from the notification sends on the text's SIM, marks the conversation read and takes the notification off", "cv3rp"),
    )

    private const val FROM = "+15550100"

    private fun deliver(vararg parts: String) {
        val intent = Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).putExtra(android.telephony.SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, 2)
        intent.extras.values["parts"] = parts.map { SmsMessage(FROM, it, 9_000L) }.toTypedArray()
        val receiver = SmsDeliverReceiver()
        receiver.onReceive(android.content.Context(), intent)
        // the receiver keeps the text on its own thread: wait for its finish, an event
        receiver.finished.await()
    }

    private fun shown() = Device.phone.active.entries.single { it.key.startsWith("sim#") }.value

    @JvmStatic fun cv1tx() {
        val phone = Device.ready()
        deliver("Running 10 minutes late, ", "save me a seat at the ", "back table.")
        same(listOf("inbox $FROM: Running 10 minutes late, save me a seat at the back table."), phone.provider, "Android's store")
        same(listOf("store inbox", "notify sim#7"), phone.posts, "the store first, then the notification")
        same(listOf("Running 10 minutes late, save me a seat at the back table."), shown().messages, "the notification's message")
    }

    @JvmStatic fun cv2nt() {
        val phone = Device.ready()
        phone.contacts[FROM] = "Avery"
        deliver("Are you home?")
        val n = shown()
        same("sim-texts", n.channelId, "the channel")
        same("Texts", phone.channels.getValue("sim-texts").name.toString(), "the channel's name")
        same("messaging", n.style, "the style")
        same(listOf("Avery"), n.people, "the sender")
        same(listOf("Reply", "Mark read"), n.actions.map { it.title.toString() }, "the actions")
        check(n.actions[0].remoteInput && n.actions[0].semantic == NotificationCompat.Action.SEMANTIC_ACTION_REPLY, "Reply takes a typed reply")
        same(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ, n.actions[1].semantic, "Mark read's meaning")
        // posted is observable: Android lists it; seen is unknown: nothing records it
        val manager = android.content.Context().getSystemService(android.app.NotificationManager::class.java)!!
        check(manager.activeNotifications.any { it.tag == "sim" && it.id == 7 }, "Android lists the posted notification")
        same(emptyList<String>(), phone.traces, "the recent app actions")
        check(phone.provider.none { it.startsWith("read") }, "the conversation is not marked read by the post")
        // a picture alone
        val picture = JSONObject().put("id", 9).put("threadId", 8).put("date", 9_500L).put("text", "")
            .put("sender", JSONObject().put("raw", FROM)).put("parts", JSONArray().put(JSONObject().put("type", "image/jpeg")))
        SimNotifications.show(android.content.Context(), picture)
        same(listOf("Picture"), phone.active.getValue("sim#8").messages, "a picture alone")
    }

    @JvmStatic fun cv3rp() {
        val phone = Device.ready()
        deliver("Are you home?")
        val reply = shown().actions[0].actionIntent
        val filled = Bundle().apply { putCharSequence(SimNotifications.REPLY_KEY, "Yes, come in") }
        reply.intent.extras.putParcelable("remoteInput", filled)
        val receiver = reply.send()!!
        receiver.finished.await()
        val sent = JSONObject(phone.replies.single())
        same("Yes, come in", sent.getString("text"), "the reply")
        same(7L, sent.getLong("threadId"), "the conversation")
        same(2, sent.getInt("subId"), "the SIM the text came on")
        check(phone.provider.contains("read 7"), "the conversation is read: ${phone.provider}")
        check(phone.active.keys.none { it == "sim#7" }, "the notification is taken off: ${phone.active.keys}")
    }
}
