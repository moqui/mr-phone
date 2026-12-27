package org.moqui.mobile

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.Person

/**
 * Opt-in, in-memory Android companion for active Google Messages notifications.
 *
 * Reads only [MessagingStyle][NotificationCompat.MessagingStyle] conversation notifications from
 * Google Messages (`com.google.android.apps.messaging`) for the current Android user and invokes
 * an existing direct-reply [RemoteInput] action only when [reply] is called after explicit user
 * send. Google Messages decides the transport (RCS or SMS); this class does not persist or log
 * message data, never auto-replies, and drops all cached state when opted out or disconnected.
 */
object DeviceMessages {
    const val GOOGLE_MESSAGES_PACKAGE = "com.google.android.apps.messaging"

    private const val PREFS_NAME = "device-messages"
    private const val KEY_ENABLED = "enabled"
    private const val MAX_MESSAGES_PER_THREAD = 100

    data class Message(
        val text: String,
        val mine: Boolean,
        val sender: String,
        val time: Long,
    ) {
        override fun toString(): String = "Message(mine=$mine, time=$time)"
    }

    data class Thread(
        val key: String,
        val title: String,
        val messages: List<Message>,
        val identified: Boolean,
        val canReply: Boolean,
        val updated: Long,
    ) {
        override fun toString(): String =
            "Thread(messages=${messages.size}, canReply=$canReply, updated=$updated)"
    }

    private data class ReplyAction(
        val pendingIntent: PendingIntent,
        val remoteInput: RemoteInput,
    )

    private data class Entry(
        val thread: Thread,
        val reply: ReplyAction?,
        val generation: Long,
        val postTime: Long,
        val seenAt: Long,
    )

    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())
    private val entries = LinkedHashMap<String, Entry>()

    private var appContext: Context? = null
    private var optedInLoaded = false
    private var optedIn = false
    private var listener: DeviceMessageListener? = null
    private var unbindRequested = false
    private var rebindAfterUnbind = false
    private var observer: (() -> Unit)? = null
    private var notifyQueued = false
    private var nextGeneration = 0L

    fun enabled(context: Context): Boolean {
        val app = context.applicationContext
        synchronized(lock) {
            appContext = app
            if (optedInLoaded) return optedIn
        }
        val stored = readEnabledPreference(app)
        synchronized(lock) {
            appContext = app
            if (!optedInLoaded) {
                optedIn = stored
                optedInLoaded = true
            }
            return optedIn
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()

        val activeListener: DeviceMessageListener?
        val shouldUnbind: Boolean
        val shouldRebind: Boolean
        synchronized(lock) {
            appContext = app
            val wasLoaded = optedInLoaded
            val changed = !wasLoaded || optedIn != enabled
            optedInLoaded = true
            optedIn = enabled
            activeListener = listener
            if (!enabled) {
                rebindAfterUnbind = false
                entries.clear()
                shouldUnbind = activeListener != null && !unbindRequested
                if (shouldUnbind) unbindRequested = true
                shouldRebind = false
                if (!changed && !shouldUnbind) return
            } else {
                shouldUnbind = false
                if (activeListener != null && unbindRequested) {
                    rebindAfterUnbind = true
                }
                shouldRebind = activeListener == null || rebindAfterUnbind
            }
        }

        if (!enabled) {
            if (shouldUnbind && activeListener != null) {
                val unbound = runCatching { activeListener.requestUnbind() }.isSuccess
                if (!unbound) {
                    synchronized(lock) {
                        if (listener === activeListener) unbindRequested = false
                    }
                }
            }
            notifyObserver()
            return
        }

        if (activeListener != null && synchronized(lock) { !unbindRequested }) {
            syncFromListener(activeListener)
        }
        if (shouldRebind && granted(app)) {
            requestRebindSafe(app)
        }
        notifyObserver()
    }

    fun granted(context: Context): Boolean {
        val app = context.applicationContext
        val target = listenerComponent(app)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val manager = app.getSystemService(NotificationManager::class.java) ?: return false
            return runCatching { manager.isNotificationListenerAccessGranted(target) }
                .getOrDefault(false)
        }
        return runCatching {
            val raw = Settings.Secure.getString(
                app.contentResolver,
                "enabled_notification_listeners",
            )
            if (raw.isNullOrBlank()) {
                false
            } else {
                raw.split(':').any { token ->
                    val trimmed = token.trim()
                    trimmed.isNotEmpty() && ComponentName.unflattenFromString(trimmed) == target
                }
            }
        }.getOrDefault(false)
    }

    fun connected(): Boolean = synchronized(lock) {
        optedIn && listener != null && !unbindRequested
    }

    fun chats(): List<Thread> = synchronized(lock) {
        if (!optedIn || listener == null || unbindRequested) return emptyList()
        entries.values
            .map { it.thread }
            .sortedWith(compareByDescending<Thread> { it.updated }.thenBy { it.key })
    }

    fun reply(key: String, text: String): Boolean {
        val body = text.trim()
        if (key.isBlank() || body.isEmpty()) return false

        val activeListener: DeviceMessageListener
        val app: Context
        val cachedEntry: Entry
        synchronized(lock) {
            if (!optedIn || unbindRequested) return false
            activeListener = listener ?: return false
            app = appContext ?: activeListener.applicationContext
            cachedEntry = entries[key] ?: return false
            if (cachedEntry.reply == null) return false
        }

        // Verify the notification is still active right now so dismissed or replaced
        // notifications cannot invoke a stale PendingIntent.
        val liveSbn = try {
            activeListener.getActiveNotifications(arrayOf(key))
                ?.firstOrNull { it != null && it.key == key }
        } catch (_: RuntimeException) {
            null
        }

        if (liveSbn == null || !isGoogleMessagesForCurrentUser(liveSbn)) {
            val removed = synchronized(lock) { entries.remove(key) != null }
            if (removed) notifyObserver()
            return false
        }

        val liveEntry = parseNotification(liveSbn, System.nanoTime())
        val liveReply = liveEntry?.reply
        if (liveEntry == null) {
            val removed = synchronized(lock) { entries.remove(key) != null }
            if (removed) notifyObserver()
            return false
        }
        if (liveReply == null) {
            markCannotReply(key, cachedEntry.generation)
            return false
        }

        // A notification key can be reused. Never deliver a draft to a replacement action.
        if (liveEntry.thread.title != cachedEntry.thread.title ||
            liveReply.pendingIntent != cachedEntry.reply?.pendingIntent ||
            liveReply.remoteInput.resultKey != cachedEntry.reply?.remoteInput?.resultKey ||
            synchronized(lock) { entries[key]?.generation != cachedEntry.generation }) return false
        if (!connected()) return false

        val fillIn = Intent()
        val results = Bundle().apply {
            putCharSequence(liveReply.remoteInput.resultKey, body)
        }
        RemoteInput.addResultsToIntent(arrayOf(liveReply.remoteInput), fillIn, results)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            RemoteInput.setResultsSource(fillIn, RemoteInput.SOURCE_FREE_FORM_INPUT)
        }

        return try {
            liveReply.pendingIntent.send(app, 0, fillIn)
            true
        } catch (_: PendingIntent.CanceledException) {
            markCannotReply(key, cachedEntry.generation)
            false
        } catch (_: SecurityException) {
            markCannotReply(key, cachedEntry.generation)
            false
        } catch (_: RuntimeException) {
            markCannotReply(key, cachedEntry.generation)
            false
        }
    }

    fun observe(callback: (() -> Unit)?) {
        val app = synchronized(lock) {
            observer = callback
            appContext
        }
        // The first observer can register before enabled() has supplied a context.
        if (callback != null && app != null) refreshActive(app)
    }

    /** Reconcile active previews after Android paused or disconnected the listener. */
    fun refreshActive(context: Context) {
        if (!enabled(context) || !granted(context)) return
        val current = synchronized(lock) { listener?.takeUnless { unbindRequested } }
        if (current == null) requestRebindSafe(context.applicationContext)
        else syncFromListener(current)
    }

    internal fun onListenerConnected(service: DeviceMessageListener) {
        val app = service.applicationContext
        val isOptedIn = enabled(app)
        if (!isOptedIn) {
            synchronized(lock) {
                appContext = app
                listener = service
                unbindRequested = true
                rebindAfterUnbind = false
                entries.clear()
            }
            runCatching { service.requestUnbind() }
            notifyObserver()
            return
        }

        synchronized(lock) {
            appContext = app
            listener = service
            unbindRequested = false
            rebindAfterUnbind = false
        }
        syncFromListener(service)
        notifyObserver()
    }

    internal fun onListenerDisconnected(service: DeviceMessageListener) {
        val app = service.applicationContext
        val shouldRebind: Boolean
        synchronized(lock) {
            if (listener === service) {
                listener = null
                unbindRequested = false
                entries.clear()
            }
            shouldRebind = optedIn && rebindAfterUnbind
            rebindAfterUnbind = false
        }
        notifyObserver()
        if (shouldRebind && granted(app)) {
            requestRebindSafe(app)
        }
    }

    internal fun onListenerDestroyed(service: DeviceMessageListener) {
        val cleared = synchronized(lock) {
            if (listener === service) {
                listener = null
                unbindRequested = false
                entries.clear()
                true
            } else {
                false
            }
        }
        if (cleared) notifyObserver()
    }

    internal fun onNotificationPosted(service: DeviceMessageListener, sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!isOptedInForService(service)) return
        if (!isGoogleMessagesForCurrentUser(sbn)) return

        val key = sbn.key?.takeIf { it.isNotBlank() } ?: return
        val seenAt = System.nanoTime()
        val parsed = parseNotification(sbn, seenAt)

        val changed = synchronized(lock) {
            if (!optedIn || listener !== service || unbindRequested) {
                entries.clear()
                return
            }
            if (parsed != null) {
                entries[key] = parsed
                true
            } else {
                entries.remove(key) != null
            }
        }
        if (changed) notifyObserver()
    }

    internal fun onNotificationRemoved(service: DeviceMessageListener, sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!isGoogleMessagesForCurrentUser(sbn)) return
        val key = sbn.key?.takeIf { it.isNotBlank() } ?: return
        val removed = synchronized(lock) {
            if (listener !== service && entries.isEmpty()) false
            else entries.remove(key) != null
        }
        if (removed) notifyObserver()
    }

    private fun isOptedInForService(service: DeviceMessageListener): Boolean {
        synchronized(lock) {
            if (!optedInLoaded) {
                // Lazy-load below outside lock.
            } else {
                return optedIn && listener === service && !unbindRequested
            }
        }
        return enabled(service.applicationContext) && synchronized(lock) {
            optedIn && listener === service && !unbindRequested
        }
    }

    private fun readEnabledPreference(app: Context): Boolean =
        runCatching {
            app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false)
        }.getOrDefault(false)

    private fun listenerComponent(app: Context): ComponentName =
        ComponentName(app, DeviceMessageListener::class.java)

    private fun requestRebindSafe(app: Context) {
        runCatching {
            NotificationListenerService.requestRebind(listenerComponent(app))
        }
    }

    private fun syncFromListener(service: DeviceMessageListener) {
        val syncStartedAt = System.nanoTime()
        val active = try {
            service.activeNotifications
        } catch (_: RuntimeException) {
            null
        } ?: return

        val fresh = LinkedHashMap<String, Entry>()
        for (sbn in active) {
            if (sbn == null || !isGoogleMessagesForCurrentUser(sbn)) continue
            val parsed = parseNotification(sbn, syncStartedAt) ?: continue
            fresh[parsed.thread.key] = parsed
        }

        synchronized(lock) {
            if (!optedIn || listener !== service || unbindRequested) {
                entries.clear()
                return
            }
            val iterator = entries.entries.iterator()
            while (iterator.hasNext()) {
                val existing = iterator.next()
                if (!fresh.containsKey(existing.key) && existing.value.seenAt <= syncStartedAt) {
                    iterator.remove()
                }
            }
            for ((key, entry) in fresh) {
                val existing = entries[key]
                if (existing == null || existing.seenAt <= syncStartedAt) {
                    entries[key] = entry
                }
            }
        }
    }

    private fun markCannotReply(key: String, expectedGeneration: Long) {
        val changed = synchronized(lock) {
            val current = entries[key] ?: return
            if (current.generation != expectedGeneration) return
            if (current.reply == null && !current.thread.canReply) return
            entries[key] = current.copy(
                thread = current.thread.copy(canReply = false),
                reply = null,
            )
            true
        }
        if (changed) notifyObserver()
    }

    private fun notifyObserver() {
        val shouldPost = synchronized(lock) {
            if (observer == null || notifyQueued) false
            else {
                notifyQueued = true
                true
            }
        }
        if (shouldPost) {
            main.post {
                val current = synchronized(lock) {
                    notifyQueued = false
                    observer
                }
                current?.invoke()
            }
        }
    }

    private fun isGoogleMessagesForCurrentUser(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName != GOOGLE_MESSAGES_PACKAGE) return false
        return sbn.user == Process.myUserHandle()
    }

    private fun parseNotification(sbn: StatusBarNotification, seenAt: Long): Entry? {
        val key = sbn.key?.takeIf { it.isNotBlank() } ?: return null
        val notification = sbn.notification ?: return null
        if (!isEligibleNotification(notification)) return null

        val style = runCatching {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        }.getOrNull() ?: return null

        val self: Person? = style.user
        val selfDisplay = self?.name?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: "You"
        val extras = notification.extras
        val rawTitle = style.conversationTitle?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
            ?: extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
                ?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
            ?: extras?.getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()?.trim().takeUnless { it.isNullOrEmpty() }

        val fallbackTime = notification.`when`.takeIf { it > 0L }
            ?: sbn.postTime.takeIf { it > 0L }
            ?: 0L

        val currentMessages = extractMessages(style.messages, self, selfDisplay, rawTitle, fallbackTime)
        val currentSet = currentMessages.toHashSet()
        val historicMessages = extractMessages(style.historicMessages, self, selfDisplay, rawTitle, fallbackTime)
            .filterNot { it in currentSet }

        val combined = (historicMessages + currentMessages).takeLast(MAX_MESSAGES_PER_THREAD)
        if (combined.isEmpty()) return null

        // Android can redact the recipient while leaving the Reply action intact.
        val recipient = rawTitle
            ?: currentMessages.firstOrNull { !it.mine && it.sender.isNotBlank() }?.sender
        val title = recipient ?: "Hidden sender"

        val normalizedMessages = if (rawTitle != null) {
            combined
        } else {
            combined.map { msg ->
                if (!msg.mine && msg.sender.isBlank()) msg.copy(sender = title) else msg
            }
        }

        val updated = normalizedMessages.maxOfOrNull { it.time }?.takeIf { it > 0L } ?: fallbackTime
        val replyAction = if (recipient != null) findReplyAction(notification) else null
        val generation = synchronized(lock) { ++nextGeneration }

        val thread = Thread(
            key = key,
            title = title,
            messages = normalizedMessages,
            identified = recipient != null,
            canReply = replyAction != null,
            updated = updated,
        )
        return Entry(
            thread = thread,
            reply = replyAction,
            generation = generation,
            postTime = sbn.postTime,
            seenAt = seenAt,
        )
    }

    private fun isEligibleNotification(notification: Notification): Boolean {
        val flags = notification.flags
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return false
        if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) return false
        if ((flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) return false
        if (notification.visibility == Notification.VISIBILITY_SECRET) return false

        val category = notification.category
        if (category != null && category != Notification.CATEGORY_MESSAGE) return false

        val extras = notification.extras
        if (extras != null) {
            if (extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)) return false
            if (extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0) return false
        }
        return true
    }

    private fun extractMessages(
        source: List<NotificationCompat.MessagingStyle.Message>,
        self: Person?,
        selfDisplay: String,
        fallbackOtherSender: String?,
        fallbackTime: Long,
    ): List<Message> {
        if (source.isEmpty()) return emptyList()
        val out = ArrayList<Message>(source.size)
        for (raw in source) {
            val text = formatMessageText(raw.text, raw.dataMimeType, raw.dataUri != null) ?: continue
            val person = raw.person
            val mine = isSelfPerson(
                senderName = person?.name?.toString(),
                senderKey = person?.key,
                senderUri = person?.uri,
                selfName = self?.name?.toString(),
                selfKey = self?.key,
                selfUri = self?.uri,
                personPresent = person != null,
            )
            val sender = if (mine) {
                person?.name?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: selfDisplay
            } else {
                person?.name?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
                    ?: fallbackOtherSender.orEmpty()
            }
            val time = raw.timestamp.takeIf { it > 0L } ?: fallbackTime
            out.add(Message(text = text, mine = mine, sender = sender, time = time))
        }
        return out
    }

    private fun formatMessageText(text: CharSequence?, mimeType: String?, hasDataUri: Boolean): String? {
        val clean = text?.toString()?.trim().orEmpty()
        if (clean.isNotEmpty()) return clean
        val mime = mimeType?.trim()?.lowercase().orEmpty()
        if (mime.isEmpty() && !hasDataUri) return null
        return when {
            mime.startsWith("image/") -> "Image attachment"
            mime.startsWith("video/") -> "Video attachment"
            mime.startsWith("audio/") -> "Audio attachment"
            else -> "Attachment"
        }
    }

    private fun isSelfPerson(
        senderName: String?,
        senderKey: String?,
        senderUri: String?,
        selfName: String?,
        selfKey: String?,
        selfUri: String?,
        personPresent: Boolean,
    ): Boolean {
        if (!personPresent) return true
        val sName = senderName?.trim().orEmpty()
        val sKey = senderKey?.trim().orEmpty()
        val sUri = senderUri?.trim().orEmpty()
        if (sName.isEmpty() && sKey.isEmpty() && sUri.isEmpty()) return true

        val uName = selfName?.trim().orEmpty()
        val uKey = selfKey?.trim().orEmpty()
        val uUri = selfUri?.trim().orEmpty()

        if (sKey.isNotEmpty() && uKey.isNotEmpty()) return sKey == uKey
        if (sUri.isNotEmpty() && uUri.isNotEmpty()) return sUri == uUri
        if (sKey.isEmpty() && uKey.isEmpty() && sUri.isEmpty() && uUri.isEmpty()) {
            if (sName.isNotEmpty() && uName.isNotEmpty()) return sName == uName
        }
        return false
    }

    private fun findReplyAction(notification: Notification): ReplyAction? {
        val primary = notification.actions?.toList().orEmpty()
        findReplyInActions(primary)?.let { return it }
        val wearable = runCatching { Notification.WearableExtender(notification).actions }
            .getOrNull().orEmpty()
        return findReplyInActions(wearable)
    }

    private fun findReplyInActions(actions: List<Notification.Action?>): ReplyAction? {
        var fallback: ReplyAction? = null
        for (action in actions) {
            if (action == null) continue
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && action.isContextual) continue
            val pendingIntent = action.actionIntent ?: continue
            if (pendingIntent.creatorPackage != GOOGLE_MESSAGES_PACKAGE) continue
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (pendingIntent.isImmutable || pendingIntent.isActivity) continue
            }
            val remoteInput = action.remoteInputs?.firstOrNull { input ->
                input != null && input.allowFreeFormInput && !input.resultKey.isNullOrBlank()
            } ?: continue
            val candidate = ReplyAction(pendingIntent, remoteInput)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                action.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY
            ) {
                return candidate
            }
            if (fallback == null) fallback = candidate
        }
        return fallback
    }
}

class DeviceMessageListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        DeviceMessages.onListenerConnected(this)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        DeviceMessages.onListenerDisconnected(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        DeviceMessages.onNotificationPosted(this, sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        DeviceMessages.onNotificationRemoved(this, sbn)
    }

    override fun onDestroy() {
        DeviceMessages.onListenerDestroyed(this)
        super.onDestroy()
    }
}
