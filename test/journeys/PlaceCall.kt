package journeys

import android.telecom.Call
import android.telecom.TelecomManager
import android.telecom.PhoneAccountHandle
import fake.Phone
import journeys.Device.words
import journeys.Journey.Step
import journeys.Journey.check
import journeys.Journey.expectFailure
import journeys.Journey.same

/**
 * Story PlaceCall: the released keypad call (PhoneHomeActivity.call), SimCalls.place and the call screen
 * (SimCallActivity) on the fake phone. Telecom's answer is the phone's: placed, refused for permission, or an error.
 */
object PlaceCall {
    @JvmField val STEPS = arrayOf(
        Step("cp2dl Call on one SIM: Telecom places the number on that SIM, and the call screen shows Calling… and End", "cp2dl"),
        Step("cp3em No digits gives Enter a number.; 12ab gives Check the number.", "cp3em"),
        Step("cp3nd Not the default phone app: the default dialer opens with the number; with none, Choose a default phone app first.", "cp3nd"),
        Step("cp3pm Without the place-calls permission, Call asks for the role's permissions and places nothing", "cp3pm"),
        Step("cp3ns With no SIM, No SIM available. Check your SIM and phone permissions.", "cp3ns"),
        Step("cp3tw Two SIMs: Call … with lists each SIM with its carrier; Telecom asking shows Choose a SIM for this call", "cp3tw"),
        Step("cp4rf A refused call (SIM account gone, then no permission) is shown each time, the digits stay, and it is not only logged", "cp4rf"),
        Step("cp4nx Each refusal reason shows its CallOutcome message and records its code with no number", "cp4nx"),
        Step("cp4dp A call the carrier ends before it connects shows a reason and is kept in Recent call details", "cp4dp"),
        Step("cp5ac A row of Calls offers the four actions; Edit number before calling puts the number on Keypad with no separators", "cp5ac"),
    )

    private const val NUMBER = "5550100123"

    private fun handleOf(index: Int): String? = (Phone.now.placedExtras[index].get(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE) as? PhoneAccountHandle)?.id

    @JvmStatic fun cp2dl() {
        val phone = Device.ready()
        val home = Device.home()
        home.call("555-010-0123")
        same(listOf("tel:$NUMBER"), phone.placed.map { it.toString() }, "the calls Telecom placed")
        same("icc1", handleOf(0), "the SIM account of the call")
        same(emptyList<String>(), phone.toasts, "messages")
        // Telecom hands the placed call to the app's in-call service: the call screen opens
        val service = Device.service()
        Device.call(service, NUMBER, Call.STATE_DIALING)
        check(Device.started("SimCallActivity").isNotEmpty(), "the call screen opens")
        val screen = Device.screen()
        val words = screen.words()
        check(words.contains("Calling…"), "the screen says Calling…: $words")
        check(words.contains(NUMBER), "the screen shows the number: $words")
        check(words.contains("End"), "the screen offers End: $words")
    }

    @JvmStatic fun cp3em() {
        val phone = Device.ready()
        val home = Device.home()
        home.call("")
        same(listOf("Enter a number."), phone.toasts, "the message for no digits")
        phone.toasts.clear()
        // Android's stripSeparators drops letters (only digits, +, *, #, comma, semicolon and N stay), so "12ab"
        // reaches the check as "12" and is called.
        expectFailure("cp3em", "letters are stripped before the check, so 12ab is called as 12 and Check the number. never shows") {
            home.call("12ab")
            same(listOf("Check the number."), phone.toasts, "the message for 12ab")
            same(0, phone.placed.size, "calls placed for 12ab")
        }
    }

    @JvmStatic fun cp3nd() {
        val phone = Device.ready()
        phone.dialerRole = false
        phone.defaultDialer = "com.example.dialer"
        phone.dialers.add("com.example.dialer")
        val home = Device.home()
        home.call(NUMBER)
        val opened = phone.started.single()
        same("android.intent.action.DIAL", opened.action, "the action the other app gets")
        same("tel:$NUMBER", opened.data.toString(), "the number the other app gets")
        same("com.example.dialer", opened.`package`, "the app that opens")
        same(0, phone.placed.size, "calls MR Phone placed")
        phone.started.clear()
        phone.defaultDialer = null
        home.call(NUMBER)
        same(listOf("Choose a default phone app first."), phone.toasts, "the message with no other phone app")
        same(0, phone.started.size, "apps opened")
    }

    @JvmStatic fun cp3pm() {
        val phone = Device.ready()
        phone.granted.remove("android.permission.CALL_PHONE")
        Device.home().call(NUMBER)
        same(1, Device.started("SimRoleActivity").size, "the role's permission request opens")
        same(0, phone.placed.size, "calls placed")
    }

    @JvmStatic fun cp3ns() {
        val phone = Device.ready(sims = 0)
        Device.home().call(NUMBER)
        same(listOf("No SIM available. Check your SIM and phone permissions."), phone.toasts, "the message with no SIM")
        same(0, phone.placed.size, "calls placed")
    }

    @JvmStatic fun cp3tw() {
        val phone = Device.ready(sims = 2)
        Device.home().call(NUMBER)
        val chooser = Device.lastDialog()
        same("Call $NUMBER with", chooser.title.toString(), "the chooser's title")
        same(listOf("SIM 1, Test Mobile", "SIM 2, Second Net"), chooser.items!!.map { it.toString() }, "the SIMs offered")
        same(0, phone.placed.size, "calls placed before a SIM is chosen")
        chooser.choose(1)
        same("icc2", handleOf(0), "the SIM account of the call")
        // a dual-SIM phone set to ask every time: Telecom waits for a SIM on the call screen
        val service = Device.service()
        Device.call(service, NUMBER, Call.STATE_SELECT_PHONE_ACCOUNT)
        val words = Device.screen().words()
        check(words.contains("Choose a SIM for this call"), "the call screen asks for a SIM: $words")
    }

    @JvmStatic fun cp4rf() {
        val phone = Device.ready(sims = 2)
        val home = Device.home()
        home.digits = NUMBER
        // the SIM account is gone between the chooser and the tap
        home.call(home.digits)
        phone.sims.removeAt(1)
        Device.lastDialog().choose(1)
        same(listOf("Call could not start. Check your SIM and phone permissions."), phone.toasts, "the message when the SIM account is gone")
        same(NUMBER, home.digits, "the digits on the keypad")
        // Telecom refuses for permission (one SIM left: no chooser)
        phone.toasts.clear()
        phone.place = Phone.Place.SECURITY
        home.call(home.digits)
        same(listOf("Call could not start. Check your SIM and phone permissions."), phone.toasts, "the message when Telecom refuses")
        check(phone.logs.any { it.contains("Telecom refused the call") }, "the refusal is logged too")
        same(NUMBER, home.digits, "the digits on the keypad")
        same(0, phone.placed.size, "calls placed")
    }

    @JvmStatic fun cp4nx() {
        // the refusals the keypad can reach: Telecom refuses for permission, Telecom fails, the SIM account is gone
        val reasons = listOf(
            Triple("permission", "S13", "Call failed. Android did not allow this call. Open Settings, Apps, MR Phone, Permissions and allow Phone."),
            Triple("failed", "S12", "Call failed. The call did not start. Try again."),
            Triple("noSim", "F13", "Call failed. This SIM cannot make calls now. Check the SIM in Settings and try again."),
        )
        expectFailure("cp4nx", "the detailed messages and outcome codes are on fix/show-call-failures, not in the release") {
            for ((reason, code, message) in reasons) {
                val phone = Phone()
                Phone.now = phone
                Device.ready(sims = 2)
                if (reason == "permission") phone.place = Phone.Place.SECURITY
                if (reason == "failed") phone.place = Phone.Place.ERROR
                Device.home().call(NUMBER)
                if (reason == "noSim") phone.sims.removeAt(1)
                Device.lastDialog().choose(if (reason == "noSim") 1 else 0)
                same(listOf(message), phone.toasts, "the message for $reason")
                same(listOf(code), phone.traces, "the outcome code for $reason")
                check(phone.traces.none { it.contains("555") }, "no number in the recent app actions")
            }
        }
    }

    @JvmStatic fun cp4dp() {
        val phone = Device.ready()
        val home = Device.home()
        home.call(NUMBER)
        val service = Device.service()
        val call = Device.call(service, NUMBER, Call.STATE_DIALING)
        val screen = Device.screen()
        // the carrier rejects the call before it connects: no connect time
        call.details.disconnectCause = android.telecom.DisconnectCause(android.telecom.DisconnectCause.ERROR, "Network rejected", "CALL_BARRED")
        call.become(Call.STATE_DISCONNECTED)
        phone.drain()
        service.onCallRemoved(call)
        phone.drain()
        val words = screen.words()
        check(words.contains("Call ended"), "the screen says Call ended: $words")
        expectFailure("cp4dp", "an early carrier drop shows only Call ended, with no reason, and Recent call details keeps no entry") {
            val shown = words.replace("⋮ (More options)", "").replace("|", "").trim()
            check(shown != "Call ended", "a reason is shown with Call ended: $words")
            val history = phone.prefs("last-call-end").getString("history", null)
            check(history != null && history.contains("\"cause\":1"), "Recent call details keeps the call: $history")
        }
    }

    @JvmStatic fun cp5ac() {
        val phone = Device.ready()
        val home = Device.home()
        home.rowActions("Avery", "+1 (555) 010-0123")
        val sheet = Device.lastDialog()
        same("Avery\n+1 (555) 010-0123", sheet.title.toString(), "the row's title")
        same(listOf("Call", "Send message", "Edit number before calling", "Add to contacts"), sheet.items!!.map { it.toString() }, "the actions")
        sheet.choose(2)
        same("+15550100123", home.digits, "the number on Keypad")
        same("Keypad", home.page, "the page")
        same(0, phone.placed.size, "calls placed")
        home.rowActions("Avery", "+1 (555) 010-0123")
        Device.lastDialog().choose(0)
        same(listOf("tel:+15550100123"), phone.placed.map { it.toString() }, "the call from the row's Call")
    }
}
