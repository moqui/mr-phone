package org.moqui.mobile

import android.telecom.Call
import android.telecom.DisconnectCause
import org.moqui.simdialer.SimCallStore
import org.moqui.simdialer.SimCalls
import org.moqui.simsms.SimSentReceiver
import java.util.ArrayDeque
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Off-by-default client telemetry emitter for MR Phone (Phase P10a).
 * Matches the framework client telemetry schema (moqui.attempt, moqui.search, moqui.undo, app.widget.click).
 * Records counts, timings, and coded identifiers only; never phone numbers, contact names, or message text.
 */
object AttemptEmitter {
    enum class Level {
        OFF, CRASH, ERROR, INTERACTION;

        companion object {
            fun of(text: String?): Level = when (text?.trim()?.lowercase()) {
                "crash" -> CRASH
                "error" -> ERROR
                "interaction" -> INTERACTION
                else -> OFF
            }
        }
    }

    const val MAX_QUEUE = 512
    const val MAX_STRING = 64

    const val SPAN_ATTEMPT = "moqui.attempt"
    const val EVENT_UNDO = "moqui.undo"
    const val EVENT_SEARCH = "moqui.search"
    const val EVENT_WIDGET_CLICK = "app.widget.click"

    const val OUTCOME_OK = "ok"
    const val OUTCOME_FAILED = "failed"
    const val OUTCOME_CANCELLED = "cancelled"
    const val OUTCOME_ABANDONED = "abandoned"
    const val OUTCOME_TIMEOUT = "timeout"
    const val OUTCOME_UNKNOWN = "unknown"

    // Story tasks (<product>:<StoryName>/<activityId>)
    const val TASK_PLACE_CALL = "mr-phone:PlaceCall/apdia"
    const val TASK_ANSWER_CALL = "mr-phone:AnswerCall/anans"
    const val TASK_SEND_MESSAGE = "mr-phone:SendText/assnd"
    const val TASK_FIND_CONVERSATION = "mr-phone:ReadChats/acopn"

    private val VALID_OUTCOMES = setOf(
        OUTCOME_OK, OUTCOME_FAILED, OUTCOME_CANCELLED, OUTCOME_ABANDONED, OUTCOME_TIMEOUT, OUTCOME_UNKNOWN,
    )

    private val WIDGET_IDS = mapOf(
        "Add to contacts" to "phone.add_to_contacts",
        "Refresh messages" to "phone.refresh_messages",
        "RCS chats" to "phone.rcs_chats",
        "Set up RCS" to "phone.setup_rcs",
        "Settings" to "phone.settings",
        "Older chats" to "phone.older_chats",
        "Retry" to "phone.retry",
        "Network settings" to "phone.network_settings",
        "Edit and retry" to "phone.edit_and_retry",
        "Reply" to "phone.reply",
        "Star message" to "phone.star_message",
        "Remove star" to "phone.remove_star",
        "Select more" to "phone.select_more",
        "Copy" to "phone.copy",
        "Forward" to "phone.forward",
        "Delete" to "phone.delete",
        "Report an issue" to "phone.report_issue",
        "Open settings" to "phone.open_settings",
        "Allow" to "phone.allow",
    )

    data class Record(
        val kind: String,
        val name: String,
        val startMs: Long,
        val endMs: Long,
        val attributes: Map<String, Any>,
    )

    private class ActiveAttempt(val task: String, val startMs: Long) {
        var steps = 0
        var backtracks = 0
        var inputs = 0
        var keys = 0
        var pointer = 0
        var waitMs = 0L
        var waitFrom = -1L

        @Synchronized
        fun waitStart(at: Long) {
            if (waitFrom < 0L) waitFrom = at
        }

        @Synchronized
        fun waitEnd(at: Long) {
            if (waitFrom >= 0L) {
                waitMs += maxOf(0L, at - waitFrom)
                waitFrom = -1L
            }
        }

        @Synchronized
        fun toAttributes(endMs: Long, outcome: String, reason: String?): Map<String, Any> {
            waitEnd(endMs)
            val elapsed = maxOf(0L, endMs - startMs)
            val out = LinkedHashMap<String, Any>()
            out["moqui.attempt.task"] = task
            out["moqui.attempt.outcome"] = outcome
            if (!reason.isNullOrEmpty()) out["moqui.attempt.reason"] = reason
            out["moqui.attempt.steps"] = steps.toLong()
            out["moqui.attempt.backtracks"] = backtracks.toLong()
            out["moqui.input.count"] = inputs.toLong()
            out["moqui.input.keys"] = keys.toLong()
            out["moqui.input.pointer"] = pointer.toLong()
            out["moqui.wait.ms"] = waitMs
            out["moqui.active.ms"] = maxOf(0L, elapsed - waitMs)
            return out
        }
    }

    @Volatile
    private var level: Level = Level.OFF

    @Volatile
    private var clock: () -> Long = { System.currentTimeMillis() }

    private val active = ConcurrentHashMap<String, ActiveAttempt>()
    private val queue = ArrayDeque<Record>()

    fun getLevel(): Level = level

    fun setLevel(next: Level) {
        level = next
        if (next == Level.OFF) clear()
    }

    fun setLevel(text: String?) = setLevel(Level.of(text))

    fun setClock(next: () -> Long) {
        clock = next
    }

    fun reset() {
        level = Level.OFF
        clock = { System.currentTimeMillis() }
        clear()
    }

    fun clear() {
        active.clear()
        synchronized(queue) { queue.clear() }
    }

    fun snapshot(): List<Record> = synchronized(queue) { ArrayList(queue) }

    fun drain(): List<Record> = synchronized(queue) {
        val out = ArrayList(queue)
        queue.clear()
        out
    }

    fun allowsAttempt(current: Level, outcome: String): Boolean {
        if (current == Level.OFF || current == Level.CRASH) return false
        return if (outcome == OUTCOME_FAILED || outcome == OUTCOME_TIMEOUT) {
            current >= Level.ERROR
        } else {
            current >= Level.INTERACTION
        }
    }

    fun resultsBucket(total: Int): String = when {
        total <= 0 -> "0"
        total == 1 -> "1"
        total <= 10 -> "2-10"
        total <= 100 -> "11-100"
        else -> ">100"
    }

    /** Validates a coded identifier; rejects whitespace, emails, phone numbers (>=7 digits), and >64 chars. */
    fun safeCode(value: String?): String? {
        if (value == null) return null
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_STRING) return null
        var digits = 0
        for (c in trimmed) {
            val ok = (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') ||
                c == '_' || c == '.' || c == ':' || c == '/' || c == '-'
            if (!ok) return null
            if (c in '0'..'9') {
                if (++digits >= 7) return null
            } else {
                digits = 0
            }
        }
        return trimmed
    }

    /** Maps a button label to a stable coded widget ID; never emits dynamic user text, names, or numbers. */
    fun widgetIdForLabel(label: String): String {
        WIDGET_IDS[label]?.let { return it }
        if (label.startsWith("Remove · ")) return "phone.remove_attachment"
        if (label.startsWith("Remove ")) return "phone.remove_reaction"
        return "phone.button"
    }

    private fun enqueue(record: Record) {
        synchronized(queue) {
            while (queue.size >= MAX_QUEUE) queue.pollFirst()
            queue.addLast(record)
        }
    }

    fun isActive(task: String): Boolean = safeCode(task)?.let { active.containsKey(it) } == true

    fun start(task: String) {
        if (level < Level.ERROR) return
        val code = safeCode(task) ?: return
        if (active.containsKey(code)) end(code, OUTCOME_CANCELLED, null)
        active[code] = ActiveAttempt(code, clock())
    }

    fun ensureStarted(task: String) {
        if (level < Level.ERROR) return
        val code = safeCode(task) ?: return
        active.computeIfAbsent(code) { ActiveAttempt(it, clock()) }
    }

    fun step(task: String) {
        if (level < Level.ERROR) return
        active[task]?.let { synchronized(it) { it.steps++ } }
    }

    fun backtrack(task: String) {
        if (level < Level.ERROR) return
        active[task]?.let { synchronized(it) { it.backtracks++ } }
    }

    fun input(task: String) {
        if (level < Level.ERROR) return
        active[task]?.let { synchronized(it) { it.inputs++ } }
    }

    fun key(task: String) {
        if (level < Level.ERROR) return
        active[task]?.let { synchronized(it) { it.keys++; it.inputs++ } }
    }

    fun pointer(task: String) {
        if (level < Level.ERROR) return
        active[task]?.let { synchronized(it) { it.pointer++; it.inputs++ } }
    }

    fun waitStart(task: String) {
        if (level < Level.ERROR) return
        active[task]?.waitStart(clock())
    }

    fun waitEnd(task: String) {
        if (level < Level.ERROR) return
        active[task]?.waitEnd(clock())
    }

    fun end(task: String, outcome: String, reason: String? = null) {
        val done = active.remove(task) ?: return
        val resolved = if (outcome in VALID_OUTCOMES) outcome else OUTCOME_UNKNOWN
        if (!allowsAttempt(level, resolved)) return
        var safeReason = safeCode(reason)
        if (resolved == OUTCOME_FAILED && safeReason == null) safeReason = "unknown"
        val endMs = clock()
        enqueue(Record("span", SPAN_ATTEMPT, done.startMs, endMs, done.toAttributes(endMs, resolved, safeReason)))
    }

    fun search(scope: String, resultCount: Int, partial: Boolean = false) {
        if (level < Level.INTERACTION) return
        val safeScope = safeCode(scope) ?: return
        val at = clock()
        val attrs = LinkedHashMap<String, Any>()
        attrs["moqui.search.scope"] = safeScope
        attrs["moqui.search.results"] = resultsBucket(resultCount)
        attrs["moqui.search.partial"] = partial
        attrs["otel.event.name"] = EVENT_SEARCH
        enqueue(Record("event", EVENT_SEARCH, at, at, attrs))
    }

    fun undo(actionOf: String) {
        if (level < Level.INTERACTION) return
        val code = safeCode(actionOf) ?: return
        val at = clock()
        val attrs = LinkedHashMap<String, Any>()
        attrs["moqui.undo.of"] = code
        attrs["otel.event.name"] = EVENT_UNDO
        enqueue(Record("event", EVENT_UNDO, at, at, attrs))
    }

    fun widgetClick(widgetId: String, screenName: String? = null) {
        if (level < Level.INTERACTION) return
        val safeWidget = safeCode(widgetId) ?: return
        val at = clock()
        val attrs = LinkedHashMap<String, Any>()
        attrs["app.widget.id"] = safeWidget
        safeCode(screenName)?.let { attrs["app.screen.name"] = it }
        attrs["otel.event.name"] = EVENT_WIDGET_CLICK
        enqueue(Record("event", EVENT_WIDGET_CLICK, at, at, attrs))
    }

    // ---- Phone domain hooks wired to SimCalls, SimCallStore, SimSentReceiver, LocalChats, PhoneHomeActivity ----

    fun attachPlugins() {
        SimCalls.onTelemetry = { event, reason ->
            when (event) {
                "place.start" -> {
                    start(TASK_PLACE_CALL)
                    pointer(TASK_PLACE_CALL)
                    waitStart(TASK_PLACE_CALL)
                }
                "place.placed" -> step(TASK_PLACE_CALL)
                "place.failed" -> end(TASK_PLACE_CALL, OUTCOME_FAILED, reason ?: "not_placed")
            }
        }
        SimCallStore.onTelemetry = { event, reason ->
            when (event) {
                "ring.added" -> {
                    start(TASK_ANSWER_CALL)
                    waitStart(TASK_ANSWER_CALL)
                }
                "call.outgoing.added" -> {
                    ensureStarted(TASK_PLACE_CALL)
                    waitStart(TASK_PLACE_CALL)
                }
                "call.answer.tapped" -> {
                    ensureStarted(TASK_ANSWER_CALL)
                    pointer(TASK_ANSWER_CALL)
                    step(TASK_ANSWER_CALL)
                }
                "call.outgoing.active" -> {
                    waitEnd(TASK_PLACE_CALL)
                    step(TASK_PLACE_CALL)
                    end(TASK_PLACE_CALL, OUTCOME_OK)
                }
                "call.incoming.active" -> {
                    waitEnd(TASK_ANSWER_CALL)
                    step(TASK_ANSWER_CALL)
                    end(TASK_ANSWER_CALL, OUTCOME_OK)
                }
                "call.outgoing.dropped" -> {
                    waitEnd(TASK_PLACE_CALL)
                    end(TASK_PLACE_CALL, OUTCOME_FAILED, reason ?: "carrier_drop")
                }
                "call.incoming.ended" -> {
                    waitEnd(TASK_ANSWER_CALL)
                    end(TASK_ANSWER_CALL, OUTCOME_FAILED, reason ?: "missed")
                }
            }
        }
        SimSentReceiver.onTelemetry = { event, reason ->
            when (event) {
                "message.sent.ok" -> {
                    ensureStarted(TASK_SEND_MESSAGE)
                    waitEnd(TASK_SEND_MESSAGE)
                    step(TASK_SEND_MESSAGE)
                    end(TASK_SEND_MESSAGE, OUTCOME_OK)
                }
                "message.sent.failed" -> {
                    ensureStarted(TASK_SEND_MESSAGE)
                    waitEnd(TASK_SEND_MESSAGE)
                    end(TASK_SEND_MESSAGE, OUTCOME_FAILED, reason ?: "not_sent")
                }
            }
        }
    }

    fun onCallPlaceFailed(reason: String) {
        ensureStarted(TASK_PLACE_CALL)
        end(TASK_PLACE_CALL, OUTCOME_FAILED, reason)
    }

    fun onMessageSendStart() {
        ensureStarted(TASK_SEND_MESSAGE)
        pointer(TASK_SEND_MESSAGE)
        waitStart(TASK_SEND_MESSAGE)
    }

    fun onMessageSendImmediateFailure(reason: String) {
        ensureStarted(TASK_SEND_MESSAGE)
        waitEnd(TASK_SEND_MESSAGE)
        end(TASK_SEND_MESSAGE, OUTCOME_FAILED, reason)
    }

    fun onMessageSendSubmitted() {
        step(TASK_SEND_MESSAGE)
    }

    fun onMessageRetry() {
        ensureStarted(TASK_SEND_MESSAGE)
        backtrack(TASK_SEND_MESSAGE)
        pointer(TASK_SEND_MESSAGE)
    }

    fun onConversationSearchStart() {
        ensureStarted(TASK_FIND_CONVERSATION)
        input(TASK_FIND_CONVERSATION)
    }

    fun onConversationSearchResults(count: Int) {
        ensureStarted(TASK_FIND_CONVERSATION)
        step(TASK_FIND_CONVERSATION)
        search("conversations", count, false)
    }

    fun onConversationOpened() {
        if (isActive(TASK_FIND_CONVERSATION)) {
            pointer(TASK_FIND_CONVERSATION)
            step(TASK_FIND_CONVERSATION)
            end(TASK_FIND_CONVERSATION, OUTCOME_OK)
        }
    }

    const val CAUSE_ANSWERED_ELSEWHERE = 11

    fun disconnectReasonForIncoming(causeCode: Int?): String = when (causeCode) {
        CAUSE_ANSWERED_ELSEWHERE -> "answered_elsewhere"
        DisconnectCause.REJECTED, DisconnectCause.LOCAL -> "declined"
        else -> "missed"
    }
}
