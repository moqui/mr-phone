package journeys

import android.os.Build
import android.os.ParcelUuid
import android.telecom.Call
import android.telecom.CallEndpoint
import journeys.Device.words
import journeys.Journey.Step
import journeys.Journey.check
import journeys.Journey.same
import org.moqui.simdialer.SimAudio
import org.moqui.simdialer.SimCallRules
import org.moqui.simdialer.SimCallStore

/** Story InCall: an answered call on the released call screen, notification, audio routes and ear lock. */
object InCall {
    @JvmField val STEPS = arrayOf(
        Step("cc1tm The call's time reads 2:31 and 1:02:03; the ongoing notification counts from the connect time, then On hold, then · Muted", "cc1tm"),
        Step("cc2er The ear lock is held while dialing and on the earpiece, and let go on the speaker and with the keypad open", "cc2er"),
        Step("cc3mt Mute asks Telecom to mute and shows Muted; again unmutes", "cc3mt"),
        Step("cc4rt With a headset and Bluetooth, the route button opens Audio with each route, the device's name and ✓ on the current one", "cc4rt"),
        Step("cc9en End on the call screen and in the notification ends the call; Call ended shows and the screen closes", "cc9en"),
    )

    private fun active(): Pair<org.moqui.simdialer.SimInCallService, Call> {
        Device.ready()
        val service = Device.service()
        val call = Device.call(service, "+15550100", Call.STATE_DIALING)
        call.details.connectTimeMillis = 1_000L
        call.details.capabilities = SimCallRules.CAPABILITY_HOLD or SimCallRules.CAPABILITY_MUTE
        call.become(Call.STATE_ACTIVE)
        Device.phone.drain()
        return service to call
    }

    @JvmStatic fun cc1tm() {
        same("2:31", SimCallRules.duration(1_000L, 152_000L), "the time after 151 seconds")
        same("1:02:03", SimCallRules.duration(1_000L, 3_724_000L), "the time after an hour")
        same("", SimCallRules.duration(0L, 152_000L), "the time before it connects")
        val (_, call) = active()
        val ongoing = Device.ongoing()!!
        same("On a call", ongoing.text.toString(), "the notification's text")
        check(ongoing.chronometer && ongoing.`when` == 1_000L, "the notification counts from the connect time")
        same(listOf("Hang up"), ongoing.actions.map { it.title.toString() }, "the notification's action")
        call.become(Call.STATE_HOLDING)
        Device.phone.drain()
        same("On hold", Device.ongoing()!!.text.toString(), "the notification on hold")
        check(Device.screen().words().contains("On hold"), "the screen on hold")
        call.become(Call.STATE_ACTIVE)
        SimAudio.muteChanged(true)
        Device.phone.drain()
        same("On a call · Muted", Device.ongoing()!!.text.toString(), "the notification muted")
    }

    @JvmStatic fun cc2er() {
        Device.ready()
        val service = Device.service()
        val call = Device.call(service, "+15550100", Call.STATE_DIALING)
        same(listOf("acquire moqui:simcall ${SimCallRules.EAR_LEASE_MS}"), Device.phone.wakeLocks, "the ear lock while it dials")
        call.become(Call.STATE_ACTIVE)
        Device.phone.drain()
        Build.VERSION.SDK_INT = 34
        SimAudio.endpointChanged(CallEndpoint("Speaker", CallEndpoint.TYPE_SPEAKER, ParcelUuid("s")))
        Device.phone.drain()
        same("release moqui:simcall", Device.phone.wakeLocks.last(), "the ear lock on the speaker")
        SimAudio.endpointChanged(CallEndpoint("Phone", CallEndpoint.TYPE_EARPIECE, ParcelUuid("e")))
        Device.phone.drain()
        check(Device.phone.wakeLocks.last().startsWith("acquire"), "the ear lock back on the earpiece")
        SimCallStore.setKeypadOpen(true)
        same("release moqui:simcall", Device.phone.wakeLocks.last(), "the ear lock with the keypad open")
    }

    @JvmStatic fun cc3mt() {
        val (service, _) = active()
        val screen = Device.screen()
        Device.tap(screen.content, "Mute")
        same(listOf("mute true"), service.asked, "what Telecom was asked")
        check(screen.words().contains("Muted"), "the screen shows Muted: ${screen.words()}")
        Device.tap(screen.content, "Muted")
        same(listOf("mute true", "mute false"), service.asked, "what Telecom was asked")
    }

    @JvmStatic fun cc4rt() {
        val (service, _) = active()
        SimAudio.endpointsChanged(listOf(
            CallEndpoint("Phone", CallEndpoint.TYPE_EARPIECE, ParcelUuid("e")),
            CallEndpoint("Speaker", CallEndpoint.TYPE_SPEAKER, ParcelUuid("s")),
            CallEndpoint("Headset", CallEndpoint.TYPE_WIRED_HEADSET, ParcelUuid("w")),
            CallEndpoint("Pixel Buds", CallEndpoint.TYPE_BLUETOOTH, ParcelUuid("b")),
        ))
        SimAudio.endpointChanged(CallEndpoint("Pixel Buds", CallEndpoint.TYPE_BLUETOOTH, ParcelUuid("b")))
        val screen = Device.screen()
        Device.tap(screen.content, "Pixel Buds")
        val audio = Device.lastDialog()
        same("Audio", audio.title.toString(), "the route chooser")
        same(listOf("Phone", "Speaker", "Headset", "✓ Pixel Buds"), audio.items!!.map { it.toString() }, "the routes")
        audio.choose(1)
        same("endpoint Speaker", service.asked.last(), "what Telecom was asked")
    }

    @JvmStatic fun cc9en() {
        val (service, call) = active()
        val screen = Device.screen()
        Device.tap(screen.content, "End")
        same(listOf("disconnect"), call.asked, "the call screen's End")
        call.become(Call.STATE_DISCONNECTED)
        service.onCallRemoved(call)
        Device.phone.drain()
        check(screen.words().contains("Call ended"), "Call ended: ${screen.words()}")
        Device.phone.elapse()
        check(screen.finished, "the screen closes")
        same(emptyList<Any>(), Device.callNotifications(), "the call notifications")
        // from the notification
        val second = Device.call(service, "+15550199", Call.STATE_DIALING)
        second.become(Call.STATE_ACTIVE)
        Device.phone.drain()
        Device.ongoing()!!.actions.single().actionIntent.send()
        same(listOf("disconnect"), second.asked, "the notification's Hang up")
        val history = Device.phone.prefs("last-call-end").getString("history", null) ?: ""
        check(history.contains("\"action\":\"Call screen\""), "the end source is kept: $history")
    }
}
