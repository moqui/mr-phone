package journeys

import android.app.NotificationManager
import android.telecom.Call
import journeys.Device.words
import journeys.Journey.Step
import journeys.Journey.check
import journeys.Journey.same
import org.moqui.simdialer.SimCallActivity
import org.moqui.simdialer.SimCallActionReceiver

/**
 * Story AnswerCall: a ring the fake Telecom hands the released in-call service (SimInCallService, SimCallStore), its
 * notification (SimCallNotifications) and the call screen (SimCallActivity). The lock screen is the logic level:
 * the full-screen intent, the window that shows over the lock, the public notification and the screen's menu.
 */
object AnswerCall {
    @JvmField val STEPS = arrayOf(
        Step("cn1rg A ring posts a silent notification on Incoming calls with Decline and Answer and a full-screen call screen", "cn1rg"),
        Step("cn2lk Locked: the call screen shows over the lock screen, the lock screen shows Incoming call with no caller, no report menu, and Answer works", "cn2lk"),
        Step("cn3sc The call screen shows a contact's name, a number, or Unknown number, with Incoming call, Decline, Reply with a text and Answer", "cn3sc"),
        Step("cn4an Answer from the call screen and from the notification answers audio only", "cn4an"),
        Step("cn4ol An old ring's Answer and Decline do nothing to the next ring", "cn4ol"),
        Step("cn4dc Decline from the call screen and from the notification rejects the call", "cn4dc"),
        Step("cn5en The caller hangs up while it rings: the ring notification goes at once, Call ended shows, then the screen closes", "cn5en"),
        Step("cn6ps A posted ring records S01, a ring with notifications off records S03 and opens the screen; nothing records that it was seen", "cn6ps"),
    )

    private const val CALLER = "+15550100"

    @JvmStatic fun cn1rg() {
        val phone = Device.ready()
        val service = Device.service()
        Device.call(service, CALLER, Call.STATE_RINGING, "Avery")
        val ring = Device.ring() ?: throw Journey.Failed("no ring notification: ${phone.posts}")
        same("sim-calls-ring", ring.channelId, "the ring's channel")
        val channel = phone.channels.getValue("sim-calls-ring")
        same("Incoming calls", channel.name.toString(), "the channel's name")
        same(NotificationManager.IMPORTANCE_HIGH, channel.importance, "the channel's importance")
        same(null, channel.sound, "the channel's own sound (Telecom rings)")
        same(false, channel.vibration, "the channel's own vibration")
        same("incoming call", ring.style, "the notification's style")
        same(listOf("Avery"), ring.people, "who calls")
        same(listOf("Decline", "Answer"), ring.actions.map { it.title.toString() }, "the actions")
        same(SimCallActionReceiver.DECLINE, ring.actions[0].actionIntent.intent.action, "Decline's action")
        same(SimCallActivity.ACTION_ANSWER, ring.actions[1].actionIntent.intent.action, "Answer's action")
        check(ring.fullScreenIntent != null, "the ring has a full-screen call screen")
        same("call", ring.category, "the category")
    }

    @JvmStatic fun cn2lk() {
        val phone = Device.ready()
        phone.locked = true
        val service = Device.service()
        val call = Device.call(service, CALLER, Call.STATE_RINGING, "Avery")
        val ring = Device.ring()!!
        same(android.app.Notification.VISIBILITY_PRIVATE, ring.visibility, "the ring's lock screen visibility")
        val public = ring.publicVersion!!
        same("Incoming call", public.title.toString(), "the lock screen's title")
        check(!public.words().contains("Avery") && !public.words().contains("555"), "no caller details on the lock screen: ${public.words()}")
        // Android starts the full-screen intent: the screen turns on, over the lock screen
        val full = ring.fullScreenIntent!!
        same("SimCallActivity", full.intent.component!!.className.substringAfterLast('.'), "the full-screen intent opens the call screen")
        val screen = Device.screen(full.intent)
        check(screen.showWhenLocked && screen.turnScreenOn, "the call screen shows over the lock screen and turns the screen on")
        val words = screen.words()
        check(words.contains("Incoming call") && words.contains("Answer"), "the call screen rings: $words")
        check(!words.contains("More options"), "no report menu on the locked call screen: $words")
        // Answer from the lock screen
        ring.actions[1].actionIntent.send()
        val answer = phone.started.last()
        Device.screen(answer)
        same(listOf("answer 0"), call.asked, "what the call was asked")
    }

    @JvmStatic fun cn3sc() {
        val phone = Device.ready()
        phone.contacts[CALLER] = "Avery Contact"
        val cases = listOf(CALLER to "Avery Contact", "+15550199" to "+15550199", null to "Unknown number")
        for ((number, shown) in cases) {
            val service = Device.service()
            val call = Device.call(service, number, Call.STATE_RINGING)
            call.details.capabilities = org.moqui.simdialer.SimCallRules.CAPABILITY_RESPOND_VIA_TEXT
            val words = Device.screen().words()
            for (word in listOf(shown, "Incoming call", "Decline", "Reply with a text", "Answer"))
                check(words.contains(word), "the screen for $number shows $word: $words")
            if (number == CALLER) check(words.contains(CALLER), "the contact's number under the name: $words")
            service.onCallRemoved(call)
            phone.drain()
        }
    }

    @JvmStatic fun cn4an() {
        val phone = Device.ready()
        var service = Device.service()
        var call = Device.call(service, CALLER, Call.STATE_RINGING)
        val screen = Device.screen()
        Device.tap(screen.content, "Answer")
        same(listOf("answer 0"), call.asked, "the call screen's Answer")
        service.onCallRemoved(call)
        service = Device.service()
        call = Device.call(service, CALLER, Call.STATE_RINGING)
        Device.ring()!!.actions[1].actionIntent.send()
        Device.screen(phone.started.last())
        same(listOf("answer 0"), call.asked, "the notification's Answer")
    }

    @JvmStatic fun cn4ol() {
        val phone = Device.ready()
        val service = Device.service()
        val first = Device.call(service, CALLER, Call.STATE_RINGING)
        val old = Device.ring()!!
        first.become(Call.STATE_DISCONNECTED)
        service.onCallRemoved(first)
        phone.drain()
        val second = Device.call(service, "+15550199", Call.STATE_RINGING)
        old.actions[1].actionIntent.send()
        Device.screen(phone.started.last())
        old.actions[0].actionIntent.send()
        phone.drain()
        same(emptyList<String>(), second.asked, "what the old intents did to the new ring")
    }

    @JvmStatic fun cn4dc() {
        val phone = Device.ready()
        var service = Device.service()
        var call = Device.call(service, CALLER, Call.STATE_RINGING)
        Device.tap(Device.screen().content, "Decline")
        same(listOf("reject false null"), call.asked, "the call screen's Decline")
        service.onCallRemoved(call)
        service = Device.service()
        call = Device.call(service, CALLER, Call.STATE_RINGING)
        Device.ring()!!.actions[0].actionIntent.send()
        same(listOf("reject false null"), call.asked, "the notification's Decline")
    }

    @JvmStatic fun cn5en() {
        val phone = Device.ready()
        val service = Device.service()
        val call = Device.call(service, CALLER, Call.STATE_RINGING)
        val screen = Device.screen()
        check(Device.ring() != null, "it rings")
        call.become(Call.STATE_DISCONNECTED)
        phone.drain()
        same(emptyList<Any>(), Device.callNotifications(), "the call notifications once the caller hung up")
        check(phone.foregroundId == null, "the ring is no longer a foreground notification")
        service.onCallRemoved(call)
        phone.drain()
        check(screen.words().contains("Call ended"), "the screen says Call ended: ${screen.words()}")
        check(!screen.words().contains("Answer"), "no Answer after the end: ${screen.words()}")
        phone.elapse()
        check(screen.finished, "the call screen closes")
        same(emptyList<Any>(), Device.callNotifications(), "the call notifications after the screen closed")
    }

    @JvmStatic fun cn6ps() {
        val phone = Device.ready()
        var service = Device.service()
        var call = Device.call(service, CALLER, Call.STATE_RINGING)
        same(listOf("S01"), phone.traces, "the recent app actions with notifications on")
        check(Device.started("SimCallActivity").isEmpty(), "the notification, not the screen, alerts")
        call.become(Call.STATE_DISCONNECTED)
        service.onCallRemoved(call)
        phone.drain()
        phone.notificationsEnabled = false
        service = Device.service()
        call = Device.call(service, "+15550199", Call.STATE_RINGING)
        same(listOf("S01", "S03"), phone.traces, "the recent app actions with notifications off")
        same(1, Device.started("SimCallActivity").size, "the call screen opens at once with notifications off")
        // the person sees the screen and answers: nothing records that a notification was seen
        Device.tap(Device.screen().content, "Answer")
        same(listOf("S01", "S03"), phone.traces, "the recent app actions after the person answered")
    }
}
