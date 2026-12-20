package telemetry

import android.content.Intent
import android.telecom.Call
import android.telecom.DisconnectCause
import fake.Phone
import journeys.Device
import org.moqui.mobile.AttemptEmitter
import org.moqui.mobile.Composer
import org.moqui.simdialer.SimCallStore
import org.moqui.simdialer.SimCalls
import org.moqui.simsms.SimSentReceiver
import org.moqui.simsms.SimSms
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Host JVM unit and replay tests for MR Phone story attempt emitters (Phase P10a).
 * Exercises the real SimCalls, SimInCallService/SimCallStore, SimSentReceiver, PhoneHomeActivity,
 * Composer (LocalChats), and MessageActions against fake Android classes.
 */
object AttemptEmitterTest {
    private var passed = 0
    private var failed = 0

    private fun check(name: String, block: () -> Unit) {
        AttemptEmitter.reset()
        AttemptEmitter.attachPlugins()
        try {
            block()
            passed++
            println("ok $name")
        } catch (t: Throwable) {
            failed++
            println("not ok $name: ${t.message}")
            t.printStackTrace(System.out)
        } finally {
            AttemptEmitter.reset()
        }
    }

    private fun assertTrue(cond: Boolean, msg: String) {
        if (!cond) throw AssertionError(msg)
    }

    private fun assertEq(expected: Any?, actual: Any?, msg: String) {
        if (expected != actual) throw AssertionError("$msg (expected=$expected, actual=$actual)")
    }

    private fun assertNoCanary(records: List<AttemptEmitter.Record>, vararg canaries: String) {
        val text = records.joinToString("\n") { r ->
            "${r.kind}|${r.name}|" + r.attributes.entries.joinToString(";") { "${it.key}=${it.value}" }
        }
        for (c in canaries) {
            assertTrue(!text.contains(c), "Privacy leak: found canary [$c] in $text")
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val root = System.getProperty("telemetry.root", ".")

        // 1. Default off means off
        check("off_means_off_emits_nothing") {
            assertEq(AttemptEmitter.Level.OFF, AttemptEmitter.getLevel(), "default level must be OFF")
            val phone = Device.ready()
            val home = Device.home()
            home.call("555-010-9999")
            val btn = home.button("Refresh messages") {}
            btn.performClick()
            AttemptEmitter.search("conversations", 0, false)
            assertEq(0, AttemptEmitter.snapshot().size, "OFF must emit zero records")
            assertTrue(phone.placed.isNotEmpty(), "app call still works while telemetry is off")
        }

        // 2. Place a call: active ok, telecom_refused, not_placed, carrier_drop, zero phone number PII
        check("place_call_ok_refused_not_placed_and_carrier_drop") {
            val now = AtomicLong(1_750_000_000_000L)
            AttemptEmitter.setClock { now.addAndGet(50) }
            AttemptEmitter.setLevel(AttemptEmitter.Level.INTERACTION)

            // 2a. Placed -> Active = ok
            val phone = Device.ready()
            val home = Device.home()
            val secretNumber = "5550198765"
            home.call(secretNumber)
            val service = Device.service()
            val call = Device.call(service, secretNumber, Call.STATE_DIALING)
            call.become(Call.STATE_ACTIVE)
            val okRecs = AttemptEmitter.drain()
            assertEq(1, okRecs.size, "expected 1 place call ok span")
            assertEq(AttemptEmitter.TASK_PLACE_CALL, okRecs[0].attributes["moqui.attempt.task"], "task")
            assertEq(AttemptEmitter.OUTCOME_OK, okRecs[0].attributes["moqui.attempt.outcome"], "outcome ok")
            assertTrue((okRecs[0].attributes["moqui.wait.ms"] as Long) > 0L, "wait_ms > 0")
            assertNoCanary(okRecs, secretNumber, "555019")
            service.onCallRemoved(call)

            // 2b. telecom_refused (SecurityException)
            phone.place = Phone.Place.SECURITY
            SimCalls.place(home, secretNumber, 1L)
            val refused = AttemptEmitter.drain()
            assertEq(1, refused.size, "expected 1 telecom_refused span")
            assertEq(AttemptEmitter.OUTCOME_FAILED, refused[0].attributes["moqui.attempt.outcome"], "failed")
            assertEq("telecom_refused", refused[0].attributes["moqui.attempt.reason"], "reason telecom_refused")
            assertNoCanary(refused, secretNumber)

            // 2c. not_placed (generic exception)
            phone.place = Phone.Place.ERROR
            SimCalls.place(home, secretNumber, 1L)
            val notPlaced = AttemptEmitter.drain()
            assertEq(1, notPlaced.size, "expected 1 not_placed span")
            assertEq("not_placed", notPlaced[0].attributes["moqui.attempt.reason"], "reason not_placed")

            // 2d. carrier_drop (outgoing disconnected before active)
            phone.place = Phone.Place.OK
            home.call(secretNumber)
            val dropped = Device.call(service, secretNumber, Call.STATE_DIALING)
            dropped.become(Call.STATE_DISCONNECTED)
            val dropRecs = AttemptEmitter.drain()
            assertEq(1, dropRecs.size, "expected 1 carrier_drop span")
            assertEq(AttemptEmitter.OUTCOME_FAILED, dropRecs[0].attributes["moqui.attempt.outcome"], "failed")
            assertEq("carrier_drop", dropRecs[0].attributes["moqui.attempt.reason"], "reason carrier_drop")
            assertNoCanary(dropRecs, secretNumber)
            service.onCallRemoved(dropped)
        }

        // 3. Answer a call: ring -> answer -> active (ok), missed, answered_elsewhere
        check("answer_call_ok_missed_and_answered_elsewhere") {
            val now = AtomicLong(1_750_000_100_000L)
            AttemptEmitter.setClock { now.addAndGet(50) }
            AttemptEmitter.setLevel(AttemptEmitter.Level.INTERACTION)

            Device.ready()
            val service = Device.service()
            val caller = "+15550143210"

            // 3a. Answer -> active = ok
            val c1 = Device.call(service, caller, Call.STATE_RINGING)
            SimCallStore.answer(SimCallStore.token(c1))
            c1.become(Call.STATE_ACTIVE)
            val ansOk = AttemptEmitter.drain()
            assertEq(1, ansOk.size, "expected 1 answer ok span")
            assertEq(AttemptEmitter.TASK_ANSWER_CALL, ansOk[0].attributes["moqui.attempt.task"], "task")
            assertEq(AttemptEmitter.OUTCOME_OK, ansOk[0].attributes["moqui.attempt.outcome"], "outcome ok")
            assertEq(1L, ansOk[0].attributes["moqui.input.pointer"], "pointer=1 on answer")
            assertNoCanary(ansOk, caller, "555014")
            service.onCallRemoved(c1)

            // 3b. Missed (disconnected while ringing with default/missed cause)
            val c2 = Device.call(service, caller, Call.STATE_RINGING)
            c2.details.disconnectCause = DisconnectCause(DisconnectCause.MISSED)
            c2.become(Call.STATE_DISCONNECTED)
            val missed = AttemptEmitter.drain()
            assertEq(1, missed.size, "expected 1 missed span")
            assertEq(AttemptEmitter.OUTCOME_FAILED, missed[0].attributes["moqui.attempt.outcome"], "failed")
            assertEq("missed", missed[0].attributes["moqui.attempt.reason"], "reason missed")
            service.onCallRemoved(c2)

            // 3c. Answered elsewhere
            val c3 = Device.call(service, caller, Call.STATE_RINGING)
            c3.details.disconnectCause = DisconnectCause(AttemptEmitter.CAUSE_ANSWERED_ELSEWHERE)
            c3.become(Call.STATE_DISCONNECTED)
            val elsewhere = AttemptEmitter.drain()
            assertEq(1, elsewhere.size, "expected 1 answered_elsewhere span")
            assertEq("answered_elsewhere", elsewhere[0].attributes["moqui.attempt.reason"], "reason answered_elsewhere")
            service.onCallRemoved(c3)
        }

        // 4. Send a message: compose -> send -> SimSentReceiver ok & not_sent, retry backtrack, zero text/number PII
        check("send_message_ok_not_sent_retry_and_zero_pii") {
            val now = AtomicLong(1_750_000_200_000L)
            AttemptEmitter.setClock { now.addAndGet(50) }
            AttemptEmitter.setLevel(AttemptEmitter.Level.INTERACTION)

            val phone = Device.ready()
            val home = Device.home()
            val chat = Composer(home)
            val peer = "+15550188888"
            val secretMsg = "Secret dinner code 987654"
            chat.open(peer)
            chat.input.setText(secretMsg)
            chat.send.performClick()
            chat.worker.runAll()
            phone.drain()

            // Carrier reports sent OK via SimSentReceiver
            SimSentReceiver.onTelemetry?.invoke("message.sent.ok", null)
            val okRecs = AttemptEmitter.drain()
            assertEq(1, okRecs.size, "expected 1 send message ok span")
            assertEq(AttemptEmitter.TASK_SEND_MESSAGE, okRecs[0].attributes["moqui.attempt.task"], "task")
            assertEq(AttemptEmitter.OUTCOME_OK, okRecs[0].attributes["moqui.attempt.outcome"], "ok")
            assertNoCanary(okRecs, peer, secretMsg, "Secret", "987654")

            // Immediate failure -> not_sent
            phone.sendError = "Radio off"
            chat.input.setText(secretMsg)
            chat.send.performClick()
            chat.worker.runAll()
            phone.drain()
            val failRecs = AttemptEmitter.drain()
            assertEq(1, failRecs.size, "expected 1 immediate not_sent span")
            assertEq(AttemptEmitter.OUTCOME_FAILED, failRecs[0].attributes["moqui.attempt.outcome"], "failed")
            assertEq("not_sent", failRecs[0].attributes["moqui.attempt.reason"], "not_sent")
            assertNoCanary(failRecs, peer, secretMsg)

            // Retry + carrier not_sent via SimSentReceiver
            AttemptEmitter.onMessageRetry()
            SimSentReceiver.onTelemetry?.invoke("message.sent.failed", "not_sent")
            val retryFail = AttemptEmitter.drain()
            assertEq(1, retryFail.size, "expected 1 retry fail span")
            assertEq(1L, retryFail[0].attributes["moqui.attempt.backtracks"], "backtracks=1 on retry")
            assertEq("not_sent", retryFail[0].attributes["moqui.attempt.reason"], "not_sent")
        }

        // 5. Find a conversation + stable app.widget.click IDs (replacing generic A10)
        check("find_conversation_search_zero_bucket_and_stable_widget_ids") {
            val now = AtomicLong(1_750_000_300_000L)
            AttemptEmitter.setClock { now.addAndGet(50) }
            AttemptEmitter.setLevel(AttemptEmitter.Level.INTERACTION)

            Device.ready()
            val home = Device.home()

            // Button click emits app.widget.click with stable widget ID, never generic A10 or dynamic text
            val b1 = home.button("Refresh messages") {}
            val b2 = home.button("Edit and retry") {}
            val b3 = home.button("Remove · secret-photo.jpg · 42 KB") {}
            b1.performClick()
            b2.performClick()
            b3.performClick()

            // Search conversation -> zero results -> match -> open
            AttemptEmitter.onConversationSearchStart()
            AttemptEmitter.onConversationSearchResults(0)
            AttemptEmitter.onConversationSearchResults(2)
            AttemptEmitter.onConversationOpened()

            val recs = AttemptEmitter.snapshot()
            val clicks = recs.filter { it.name == AttemptEmitter.EVENT_WIDGET_CLICK }
            assertEq(3, clicks.size, "expected 3 widget click events")
            assertEq("phone.refresh_messages", clicks[0].attributes["app.widget.id"], "stable refresh id")
            assertEq("phone.edit_and_retry", clicks[1].attributes["app.widget.id"], "stable edit_and_retry id")
            assertEq("phone.remove_attachment", clicks[2].attributes["app.widget.id"], "sanitized attachment id")
            assertNoCanary(recs, "secret-photo.jpg", "A10")

            val searches = recs.filter { it.name == AttemptEmitter.EVENT_SEARCH }
            assertEq(2, searches.size, "expected 2 search events")
            assertEq("conversations", searches[0].attributes["moqui.search.scope"], "scope")
            assertEq("0", searches[0].attributes["moqui.search.results"], "zero bucket")
            assertEq("2-10", searches[1].attributes["moqui.search.results"], "2-10 bucket")

            val convSpan = recs.single { it.name == AttemptEmitter.SPAN_ATTEMPT }
            assertEq(AttemptEmitter.TASK_FIND_CONVERSATION, convSpan.attributes["moqui.attempt.task"], "task")
            assertEq(AttemptEmitter.OUTCOME_OK, convSpan.attributes["moqui.attempt.outcome"], "ok")
        }

        // 6. Level gating, bounded queue <= 512, off clears queue, privacy guard
        check("level_gating_bounded_queue_and_privacy_guard") {
            AttemptEmitter.setLevel(AttemptEmitter.Level.ERROR)
            AttemptEmitter.start(AttemptEmitter.TASK_PLACE_CALL)
            AttemptEmitter.end(AttemptEmitter.TASK_PLACE_CALL, AttemptEmitter.OUTCOME_FAILED, "telecom_refused")
            AttemptEmitter.start(AttemptEmitter.TASK_FIND_CONVERSATION)
            AttemptEmitter.end(AttemptEmitter.TASK_FIND_CONVERSATION, AttemptEmitter.OUTCOME_OK)
            AttemptEmitter.widgetClick("phone.settings", "phone.home")
            assertEq(1, AttemptEmitter.drain().size, "ERROR level admits only failed attempt")

            AttemptEmitter.setLevel(AttemptEmitter.Level.INTERACTION)
            for (i in 0 until 600) AttemptEmitter.widgetClick("phone.retry", "phone.home")
            assertEq(AttemptEmitter.MAX_QUEUE, AttemptEmitter.snapshot().size, "bounded at 512")

            AttemptEmitter.setLevel(AttemptEmitter.Level.OFF)
            assertEq(0, AttemptEmitter.snapshot().size, "OFF clears queue")

            assertEq(null, AttemptEmitter.safeCode("+15550198765"), "phone number rejected")
            assertEq(null, AttemptEmitter.safeCode("hello world"), "spaces rejected")
            assertEq(null, AttemptEmitter.safeCode("alice@example.com"), "email rejected")
            assertEq(null, AttemptEmitter.safeCode("a".repeat(65)), ">64 chars rejected")
            assertEq("telecom_refused", AttemptEmitter.safeCode("telecom_refused"), "valid code accepted")
        }

        // 7. Production source hooks check
        check("production_source_hooks_present") {
            val homeSrc = File(root, "android/native/PhoneHomeActivity.kt").readText()
            val chatsSrc = File(root, "android/native/LocalChats.kt").readText()
            val msgSrc = File(root, "android/native/MessageActions.kt").readText()
            val patchSrc = File(root, "source/telemetry.patch").readText()
            assertTrue(!homeSrc.contains("IssueReport.trace(\"A10\")"), "generic A10 replaced")
            assertTrue(homeSrc.contains("AttemptEmitter.widgetClick"), "stable widget click present")
            assertTrue(chatsSrc.contains("AttemptEmitter.onConversationSearchResults"), "chat search hook")
            assertTrue(chatsSrc.contains("AttemptEmitter.onMessageSendStart"), "send message hook")
            assertTrue(msgSrc.contains("AttemptEmitter.onMessageRetry"), "retry hook")
            assertTrue(patchSrc.contains("\"telecom_refused\""), "SimCalls telecom_refused hook")
            assertTrue(patchSrc.contains("\"not_placed\""), "SimCalls not_placed hook")
            assertTrue(patchSrc.contains("\"answered_elsewhere\""), "SimInCallService answered_elsewhere hook")
            assertTrue(patchSrc.contains("\"not_sent\""), "SimSentReceiver not_sent hook")
        }

        println("# telemetry: $passed passed, $failed failed")
        System.exit(if (failed > 0) 1 else 0)
    }
}
