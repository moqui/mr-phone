package journeys

import android.provider.CallLog
import journeys.Journey.Step
import journeys.Journey.check
import journeys.Journey.expectFailure
import journeys.Journey.same
import android.telecom.Call

/** Story ReviewCalls: the Calls tab's rows from the phone's call log (SimCalls.log, PhoneHomeActivity.recent). */
object ReviewCalls {
    @JvmField val STEPS = arrayOf(
        Step("cr1ls Calls lists the log newest first with the name, the number or Unknown caller, and the type words", "cr1ls"),
        Step("cr5mn A missed SIM call posts a missed-call notification", "cr5mn"),
    )

    @JvmStatic fun cr1ls() {
        val phone = Device.ready()
        // the provider gives the rows in the order asked: date DESC
        phone.callLog.add(arrayOf(5, "5550100123", 5_000L, 60L, CallLog.Calls.OUTGOING_TYPE, "icc1", 0, "Avery"))
        phone.callLog.add(arrayOf(4, "5550100124", 4_000L, 0L, CallLog.Calls.MISSED_TYPE, "icc1", 1, null))
        phone.callLog.add(arrayOf(3, "", 3_000L, 30L, CallLog.Calls.INCOMING_TYPE, "icc1", 0, null))
        phone.callLog.add(arrayOf(2, "5550100125", 2_000L, 0L, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE, "icc1", 0, null))
        phone.callLog.add(arrayOf(1, "5550100126", 1_000L, 0L, CallLog.Calls.BLOCKED_TYPE, "icc1", 0, null))
        val rows = Device.home().recentRows()
        same("date DESC", phone.callLogOrder, "the order asked of the call log")
        same(listOf(
            "Avery | Outgoing | Out",
            "+15550100124 | Missed | Missed | missed",
            "Unknown caller | Incoming | In",
            "+15550100125 | Answered on another device | In",
            "+15550100126 | Blocked | Missed",
        ), rows, "the rows of Calls")
    }

    @JvmStatic fun cr5mn() {
        val phone = Device.ready()
        val service = Device.service()
        val call = Device.call(service, "+15550100", Call.STATE_RINGING)
        call.details.disconnectCause = android.telecom.DisconnectCause(android.telecom.DisconnectCause.MISSED)
        call.become(Call.STATE_DISCONNECTED)
        service.onCallRemoved(call)
        phone.drain()
        expectFailure("cr5mn", "MR Phone posts no missed-call notification for SIM calls") {
            check(phone.active.values.any { it.words().contains("Missed call") }, "a missed-call notification: ${phone.active}")
        }
    }
}
