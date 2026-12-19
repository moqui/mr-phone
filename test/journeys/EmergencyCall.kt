package journeys

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.TelecomManager
import android.view.WindowManager
import fake.Phone
import journeys.Device.words
import journeys.Journey.Step
import journeys.Journey.check
import journeys.Journey.expectFailure
import journeys.Journey.same
import org.moqui.simdialer.SimCalls
import org.moqui.simdialer.SimScreeningService

/**
 * Story EmergencyCall with the test emergency number 911 of the fake phone. Nothing here calls a real number:
 * Telecom is the fake's, which only records what it was asked.
 */
object EmergencyCall {
    @JvmField val STEPS = arrayOf(
        Step("ce1ky On Android 11 an emergency call's screen takes a tap through an overlay; another call's does not", "ce1ky"),
        Step("ce2pl With two SIMs and no default phone role, 911 goes to Telecom at once with no SIM choice and no role check", "ce2pl"),
        Step("ce3dl Telecom refuses 911: the phone's dialer opens with 911 filled in, and MR Phone says so", "ce3dl"),
        Step("ce3nf Telecom refuses 911 and no other dialer opens: Call failed. Use the system emergency dialer.", "ce3nf"),
        Step("ce4sc The emergency call screen shows Emergency call · …, its allowed controls, and keeps the screen on", "ce4sc"),
        Step("ce5cb Within 30 minutes a call from a blocked number rings as Emergency callback with Answer only", "ce5cb"),
        Step("ce6lg The emergency call is not kept in Recent call details", "ce6lg"),
    )

    @JvmStatic fun ce1ky() {
        val phone = Device.ready()
        Build.VERSION.SDK_INT = 30
        val service = Device.service()
        val call = Device.call(service, "911", Call.STATE_DIALING)
        val screen = Device.screen()
        same(false, screen.window.decorView.filterTouchesWhenObscured, "the emergency screen drops taps through an overlay")
        call.become(Call.STATE_DISCONNECTED)
        service.onCallRemoved(call)
        phone.drain()
        Device.call(service, "+15550100", Call.STATE_DIALING)
        same(true, Device.screen().window.decorView.filterTouchesWhenObscured, "another call's screen drops taps through an overlay")
    }

    @JvmStatic fun ce2pl() {
        val phone = Device.ready(sims = 2)
        phone.dialerRole = false
        phone.defaultDialer = "com.example.dialer"
        phone.dialers.add("com.example.dialer")
        Device.home().call("911")
        same(listOf("tel:911"), phone.placed.map { it.toString() }, "the calls Telecom placed")
        same(null, phone.placedExtras[0].get(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE), "the SIM account (none: the carrier chooses)")
        same(0, Device.dialogs().size, "SIM choices shown")
        same(0, phone.started.size, "apps opened (no role check)")
        check(SimCalls.lastEmergencyMs(android.content.Context()) > 0, "the emergency call is noted for its callback window")
    }

    @JvmStatic fun ce3dl() {
        val phone = Device.ready()
        phone.place = Phone.Place.SECURITY
        Device.home().call("911")
        val dial = phone.started.single()
        same("android.intent.action.DIAL", dial.action, "the action")
        same("tel:911", dial.data.toString(), "the number filled in")
        same("com.android.dialer", dial.`package`, "the phone's own dialer")
        expectFailure("ce3dl", "the release shows nothing when it hands 911 to the phone's dialer") {
            same(listOf("The phone's dialer opened with the emergency number. Tap Call there."), phone.toasts, "what MR Phone shows")
        }
    }

    @JvmStatic fun ce3nf() {
        val phone = Device.ready()
        phone.place = Phone.Place.SECURITY
        phone.dialers.clear()
        phone.systemDialer = null
        Device.home().call("911")
        same(listOf("Call failed. Use the system emergency dialer."), phone.toasts, "what MR Phone shows")
    }

    @JvmStatic fun ce4sc() {
        val phone = Device.ready()
        val service = Device.service()
        val call = Device.call(service, "911", Call.STATE_DIALING)
        val screen = Device.screen()
        check(screen.words().contains("Emergency call · Calling…"), "the dialing screen: ${screen.words()}")
        check(screen.window.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0, "the screen stays on while it dials")
        call.details.capabilities = org.moqui.simdialer.SimCallRules.CAPABILITY_HOLD or org.moqui.simdialer.SimCallRules.CAPABILITY_MUTE
        call.become(Call.STATE_ACTIVE)
        phone.drain()
        val words = screen.words()
        for (control in listOf("Emergency call", "Mute", "Keypad", "Hold", "Add call", "End"))
            check(words.contains(control), "the active emergency call offers $control: $words")
        check(screen.window.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0, "the screen stays on for the whole call")
    }

    @JvmStatic fun ce5cb() {
        val phone = Device.ready()
        phone.screenLook = SimScreeningService.LOOK_BLOCK
        Device.home().call("911")
        // the centre calls back from a number on a Blocked list
        val details = Call("+15550111", Call.STATE_RINGING).details
        val screening = SimScreeningService()
        screening.onScreenCall(details)
        screening.responded.await()
        val answer: CallScreeningService.CallResponse = screening.response!!
        check(!answer.disallow && !answer.reject && !answer.skipNotification, "the callback rings")
        val service = Device.service()
        Device.call(service, "+15550111", Call.STATE_RINGING)
        val ring = Device.ring()!!
        same("Emergency callback", ring.text.toString(), "the ring's text")
        same(listOf("Answer"), ring.actions.map { it.title.toString() }, "the ring's actions")
        val words = Device.screen().words()
        check(words.contains("Emergency callback") && words.contains("Answer"), "the screen: $words")
        check(!words.contains("Decline") && !words.contains("Reply with a text"), "no Decline or reply: $words")
    }

    @JvmStatic fun ce6lg() {
        val phone = Device.ready()
        val service = Device.service()
        val call = Device.call(service, "911", Call.STATE_DIALING)
        call.details.connectTimeMillis = 5_000L
        call.become(Call.STATE_ACTIVE)
        call.become(Call.STATE_DISCONNECTED)
        service.onCallRemoved(call)
        phone.drain()
        same(null, phone.prefs("last-call-end").getString("history", null), "Recent call details")
        // an ordinary call is kept
        val other = Device.call(service, "+15550100", Call.STATE_DIALING)
        other.details.connectTimeMillis = 6_000L
        other.become(Call.STATE_ACTIVE)
        check(phone.prefs("last-call-end").getString("history", null)?.contains("6000") == true, "an ordinary call is kept")
    }
}
