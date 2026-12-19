package journeys

import android.provider.CallLog
import android.telecom.Call
import journeys.Journey.Step
import journeys.Journey.check
import journeys.Journey.same
import org.moqui.simdialer.SimScreeningService

/** Story ScreenCalls: the released screening service against the phone's copy of the Blocked list (the fake library's look). */
object ScreenCalls {
    @JvmField val STEPS = arrayOf(
        Step("cb4rf A call from a blocked number is refused with no ring and no notification, kept in the log, and Calls shows Blocked", "cb4rf"),
    )

    @JvmStatic fun cb4rf() {
        val phone = Device.ready()
        phone.screenLook = SimScreeningService.LOOK_BLOCK
        val screening = SimScreeningService()
        screening.onScreenCall(Call("+15550111", Call.STATE_RINGING).details)
        // the verdict comes from the screening's worker thread: wait for the answer, an event
        screening.responded.await()
        val answer = screening.response!!
        check(answer.disallow && answer.reject && answer.skipNotification, "the call is refused, with no ring and no notification")
        check(!answer.skipCallLog, "the call log keeps it")
        // an unblocked number rings
        phone.screenLook = SimScreeningService.LOOK_ALLOW
        val other = SimScreeningService()
        other.onScreenCall(Call("+15550112", Call.STATE_RINGING).details)
        other.responded.await()
        check(!other.response!!.disallow, "an unblocked number rings")
        phone.callLog.add(arrayOf(1, "5550100111", 1_000L, 0L, CallLog.Calls.BLOCKED_TYPE, "icc1", 0, null))
        same(listOf("+15550100111 | Blocked | Missed"), Device.home().recentRows(), "the row in Calls")
    }
}
