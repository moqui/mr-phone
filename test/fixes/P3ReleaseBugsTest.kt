package fixes

import android.telecom.Call
import android.telecom.DisconnectCause
import fake.Phone
import journeys.Device
import journeys.Device.words
import journeys.Journey.check
import journeys.Journey.same

/**
 * Regression tests for P3 release bugs in MR Phone:
 * - cp4nx: distinct call failure messages and recorder codes (S13, S12, F13) with no phone number leaked
 * - ce3dl: emergency handoff to system dialer shows confirmation message
 * - cp4dp: early carrier drop before connect displays disconnect reason and stores entry in Recent call details
 * - cr5mn: missed incoming SIM call posts a Missed call notification
 */
object P3ReleaseBugsTest {
    private const val NUMBER = "5550100123"

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            testDistinctCallFailures()
            testEmergencyHandoffMessage()
            testEarlyCarrierDrop()
            testMissedCallNotification()
            println("ok P3ReleaseBugsTest: all 4 Phone P3 release bug regressions passed")
            System.exit(0)
        } catch (t: Throwable) {
            t.printStackTrace()
            System.exit(1)
        }
    }

    private fun testDistinctCallFailures() {
        val reasons = listOf(
            Triple("permission", "S13", "Call failed. Android did not allow this call. Open Settings, Apps, MR Phone, Permissions and allow Phone."),
            Triple("failed", "S12", "Call failed. The call did not start. Try again."),
            Triple("noSim", "F13", "Call failed. This SIM cannot make calls now. Check the SIM in Settings and try again."),
        )
        for ((reason, code, message) in reasons) {
            val phone = Phone()
            Phone.now = phone
            Device.ready(sims = 2)
            if (reason == "permission") phone.place = Phone.Place.SECURITY
            if (reason == "failed") phone.place = Phone.Place.ERROR
            Device.home().call(NUMBER)
            if (reason == "noSim") phone.sims.removeAt(1)
            Device.lastDialog().choose(if (reason == "noSim") 1 else 0)
            same(listOf(message), phone.toasts, "distinct message for $reason")
            same(listOf(code), phone.traces, "outcome code for $reason")
            check(phone.traces.none { it.contains("555") }, "no number in traces")
        }
    }

    private fun testEmergencyHandoffMessage() {
        Phone.now = Phone()
        val phone = Device.ready()
        phone.place = Phone.Place.SECURITY
        Device.home().call("911")
        val dial = phone.started.single()
        same("android.intent.action.DIAL", dial.action, "dial action")
        same("tel:911", dial.data.toString(), "911 URI")
        same(listOf("The phone's dialer opened with the emergency number. Tap Call there."), phone.toasts, "emergency handoff message")
    }

    private fun testEarlyCarrierDrop() {
        Phone.now = Phone()
        val phone = Device.ready()
        Device.home().call(NUMBER)
        val service = Device.service()
        val call = Device.call(service, NUMBER, Call.STATE_DIALING)
        val screen = Device.screen()
        call.details.disconnectCause = DisconnectCause(DisconnectCause.ERROR, "Network rejected", "CALL_BARRED")
        call.become(Call.STATE_DISCONNECTED)
        phone.drain()
        service.onCallRemoved(call)
        phone.drain()
        val words = screen.words()
        check(words.contains("Call ended"), "screen says Call ended: $words")
        check(words.contains("Network rejected"), "screen shows disconnect reason: $words")
        val history = phone.prefs("last-call-end").getString("history", null)
        check(history != null && history.contains("\"cause\":1"), "Recent call details stores early drop: $history")
    }

    private fun testMissedCallNotification() {
        Phone.now = Phone()
        val phone = Device.ready()
        val service = Device.service()
        val call = Device.call(service, "+15550100", Call.STATE_RINGING)
        call.details.disconnectCause = DisconnectCause(DisconnectCause.MISSED)
        call.become(Call.STATE_DISCONNECTED)
        service.onCallRemoved(call)
        phone.drain()
        check(phone.active.values.any { it.words().contains("Missed call") }, "missed-call notification posted: ${phone.active}")
    }
}
