package org.moqui.mobile

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import androidx.core.widget.doAfterTextChanged
import java.util.Date

/** Render active Google Messages notifications. Keep the composer intact when notifications change. */
class PhoneInbox(private val host: PhoneHomeActivity) {
    private val historyRole: androidx.activity.result.ActivityResultLauncher<Intent> = host.registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
        if (active && localOpen) local.resume()
        host.toast(if (org.moqui.simsms.SimRole.held(host)) "Reading available phone history" else "Default app unchanged")
    }
    private val desktop = LinkedMessages(host) { phone() }
    private val rcs = RcsFeature.create(host)
    private var localOpen = true
    private val local: LocalChats = LocalChats(host, { options(it) }, { chatSettings() }, rcs, { openRcs(it) },
        { key, name ->
            localPreview(key, name)
        }, { openRcs() })

    private fun localPreview(key: String, name: String) {
        local.leave()
        localOpen = false
        if (DeviceMessages.chats().any { it.key == key && it.identified }) conversation(key, name)
        resume()
    }
    private lateinit var panel: LinearLayout
    private var active = false
    private var linked = false
    private var rcsOpen = false
    private var current: String? = null
    private var redraw: (() -> Unit)? = null
    private var pendingKey: String? = null
    private var pendingTime = 0L

    fun show(container: LinearLayout) {
        active = true
        panel = container
        localOpen = true
        local.show(panel)
    }
    fun forward(text: String) = local.forward(text)
    fun compose(number: String) {
        if (!active) return
        local.pause()
        localOpen = true
        local.show(panel, number)
    }
    private fun previews() {
        local.leave()
        localOpen = false
        resume()
    }
    private fun returnToTexts() {
        DeviceMessages.observe(null)
        reset()
        linked = false
        rcsOpen = false
        localOpen = true
        local.show(panel)
    }
    fun resume() {
        if (active && localOpen) { local.resume(); return }
        if (!active) return
        if (rcsOpen && rcs != null) {
            rcs.resume()
            return
        }
        if (linked) {
            desktop.resume()
            return
        }
        DeviceMessages.observe { if (active && !linked && !rcsOpen) refresh() }
        refresh()
    }
    fun pause() {
        local.pause()
        DeviceMessages.observe(null)
        desktop.pause()
        rcs?.pause()
    }
    fun leave() {
        local.leave()
        pause()
        desktop.leave()
        rcs?.leave()
        active = false
        linked = false
        rcsOpen = false
        reset()
    }
    fun close() { leave(); local.close(); desktop.close(); rcs?.close() }
    private fun reset() {
        current = null
        redraw = null
    }
    fun back(): Boolean {
        if (localOpen) return local.back()
        if (rcsOpen && rcs != null) {
            if (rcs.back()) return true
            rcsOpen = false
            rcs.leave()
            returnToTexts()
            return true
        }
        if (linked) {
            if (desktop.back()) return true
            phone()
            return true
        }
        if (current == null) { returnToTexts(); return true }
        reset()
        refresh()
        return true
    }
    /** Return from the desktop companion to this phone's notifications. */
    private fun phone() {
        if (!linked) return
        linked = false
        desktop.leave()
        returnToTexts()
    }
    private fun linkDesktop() {
        local.leave()
        localOpen = false
        DeviceMessages.observe(null)
        reset()
        linked = true
        desktop.show(panel)
    }
    private fun refresh() {
        if (!active || linked || rcsOpen) return
        val ready = DeviceMessages.enabled(host) && DeviceMessages.granted(host)
        if (!ready) reset()
        val key = current
        if (key != null && DeviceMessages.chats().any { it.key == key && it.identified }) {
            redraw?.invoke()
            return
        }
        if (key != null) {
            host.toast("This notification was dismissed. Open Google Messages to continue the chat.")
            current = null
        }
        redraw = null
        inbox(ready)
    }
    private fun access() = with(host) {
        val general = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        if (Build.VERSION.SDK_INT >= 30) {
            val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(this, DeviceMessageListener::class.java).flattenToString())
            try { startActivity(detail); return@with } catch (_: RuntimeException) { }
        }
        open(general)
    }
    private fun optIn() = with(host) {
        dialog(AlertDialog.Builder(this)
            .setTitle("Allow notification access?")
            .setMessage("Android grants access to all notifications. MR Phone uses only Google Messages notifications and keeps their previews in memory on this phone.\n\nReplies go through Google Messages, which chooses RCS or SMS. No message history is imported.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Continue") { _, _ ->
                DeviceMessages.setEnabled(this, true)
                if (DeviceMessages.granted(this)) refresh() else access()
            })
    }
    private fun messagesApp() = with(host) {
        val intent = packageManager.getLaunchIntentForPackage("com.google.android.apps.messaging")
        if (intent != null) open(intent)
        else toast("Install or turn on Google Messages first.")
    }
    private fun openRcs(number: String? = null) {
        val client = rcs ?: return
        local.leave()
        localOpen = false
        DeviceMessages.observe(null)
        reset()
        linked = false
        rcsOpen = true
        client.show(panel)
        if (number != null) client.compose(number)
    }
    private fun options(anchor: View): Unit = with(host) {
        val menu = PopupMenu(this, anchor)
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            menu.menu.add("Show contact names").setOnMenuItemClickListener {
                requestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS), 72)
                true
            }
        }
        if (localOpen) menu.menu.add("Message history").setOnMenuItemClickListener {
            val held = org.moqui.simsms.SimRole.held(this)
            val builder = AlertDialog.Builder(this).setTitle("Message history")
                .setMessage("Chats reads Android’s SMS, MMS and shared RCS copies directly. Changes appear when you reopen Chats. Private messages kept only in another app cannot be imported." +
                    if (held) "\n\nMR Phone is your default texting app."
                    else "\n\nAndroid can hide recent conversations from other apps. Switching your default to MR Phone can turn off RCS in your previous app.")
                .setPositiveButton("Refresh") { _, _ -> local.resume() }
                .setNegativeButton("Cancel", null)
            if (!held) builder.setNeutralButton("Choose default") { _, _ ->
                val request = if (Build.VERSION.SDK_INT >= 29)
                    requireNotNull(getSystemService(android.app.role.RoleManager::class.java)).createRequestRoleIntent(android.app.role.RoleManager.ROLE_SMS)
                else Intent(android.provider.Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                    .putExtra(android.provider.Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)
                runCatching { historyRole.launch(request) }.onFailure { org.moqui.simsms.SimRole.settings(this) }
            }
            dialog(builder)
            true
        }
        if (rcs != null) menu.menu.add("RCS chats").setOnMenuItemClickListener { openRcs(); true }
        if (!localOpen) menu.menu.add("SMS inbox").setOnMenuItemClickListener { returnToTexts(); true }
        menu.menu.add("Settings").setOnMenuItemClickListener { chatSettings(); true }
        if (!localOpen && DeviceMessages.enabled(this)) menu.menu.add("Turn off phone previews").setOnMenuItemClickListener {
            DeviceMessages.setEnabled(this, false)
            refresh()
            if (DeviceMessages.granted(this)) access()
            true
        }
        IssueReport.add(host, menu)
        menu.show()
    }
    private fun syncSettings(): Unit = with(host) {
        val role = if (org.moqui.simsms.SimRole.held(host)) "" else
            "MR Phone must be the default texting app for sync. Switching can turn off Google Messages RCS.\n\n"
        dialog(AlertDialog.Builder(this).setTitle("Texts on the server")
            .setMessage(role + "Keep texts and pictures on this phone and save a copy on your server. " +
                "This covers SIM SMS and MMS only. The server can read them.\n\n" +
                "Sign in, open the account menu and choose Notifications on this device. " +
                "Check Default texting app, then turn on Texts on the server for your account.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open server app") { _, _ -> server() })
    }

    private fun chatSettings(): Unit = with(host) {
        val entries = mutableListOf<Pair<String, () -> Unit>>()
        if (rcs != null) entries.add("RCS chats" to { openRcs() })
        if (localOpen) entries.add("Google Messages previews" to { previews() })
        entries.add("Message notifications" to {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                !getPreferences(0).getBoolean("askedForAlerts", false)) {
                getPreferences(0).edit().putBoolean("askedForAlerts", true).apply()
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 29)
            } else open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        })
        entries.add("Texts on the server" to { syncSettings() })
        entries.add("App permissions" to { settings() })
        entries.add("Open Google Messages" to { messagesApp() })
        entries.add("Desktop companion" to { linkDesktop() })
        entries.add("MR chats" to { server() })
        dialog(AlertDialog.Builder(this).setTitle("Settings")
            .setItems(entries.map { it.first }.toTypedArray()) { _, i -> entries[i].second() })
    }
    private fun inbox(ready: Boolean): Unit = with(host) {
        panel.removeAllViews()
        val more = icon("More", "Chat options") {}.apply { setOnClickListener { options(it) } }
        chatsTop(panel, false, {}, { linkDesktop() }, more)
        if (!ready) {
            welcome(panel,"Chats","Reply from MR Phone",
                "See your Google Messages notifications here and reply when Google Messages allows it. No computer or server is needed.",
                primary("Connect Google Messages") { optIn() },
                button("Open Google Messages") { messagesApp() },
                "Previews stay in memory on this phone. Google Messages sends every reply.")
            return@with
        }
        val rows = DeviceMessages.chats().sortedByDescending { it.updated }
        if (rows.isEmpty()) {
            if (DeviceMessages.connected()) welcome(panel,"Chats","No new messages",
                "New Google Messages notifications appear here until you dismiss them. Open Google Messages for your history or to start a chat.",
                primary("Open Google Messages") { messagesApp() })
            else welcome(panel,"Chats","Waiting for Android",
                "Android has not connected MR Phone to notifications yet. Check notification access, then turn on alerts in Google Messages.",
                primary("Check notification access") { access() },
                button("Open Google Messages") { messagesApp() })
            return@with
        }
        val list = box().apply { gravity = Gravity.TOP }
        if (rows.any { !it.identified }) {
            list.addView(notice("Android hid sender details. Read and reply in Google Messages.", "Open") { messagesApp() }, size())
        }
        rows.filter { it.identified }.forEach { chat ->
            val last = chat.messages.lastOrNull()
            val preview = last?.let { (if (it.mine) "You: " else "") + ReactionText.preview(it.text) }.orEmpty()
            val time = if (DateUtils.isToday(chat.updated)) DateFormat.getTimeFormat(this) else DateFormat.getDateFormat(this)
            list.addView(chatRow(chat.title, preview, time.format(Date(chat.updated))) { conversation(chat.key, chat.title) }, size())
        }
        list.addView(caption("Active notifications from Google Messages. Dismissed ones leave this list."), size().apply { topMargin = dp(8) })
        panel.addView(ScrollView(this).apply { addView(list) }, size(0,1f))
    }
    private fun conversation(key: String, name: String): Unit = with(host) {
        current = key
        panel.removeAllViews()
        panel.addView(threadBar(name, { back() },
            icon("Open", "Open Google Messages for history") { messagesApp() }, reportMenu()), size())
        panel.addView(caption("Notification preview. Google Messages chooses RCS or SMS."), size())
        // A short conversation rests on the composer, as in a messaging app; a long one scrolls.
        val list = box().apply { gravity = Gravity.BOTTOM; setPadding(dp(4), 0, dp(4), dp(8)) }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(list); followLatest() }
        panel.addView(scroll, size(0,1f))
        val status = label("",13,muted).apply { gravity = Gravity.CENTER; setPadding(dp(12),dp(4),dp(12),dp(2)) }
        panel.addView(status,size())
        val closed = box(false).apply {
            background = pill(soft,16)
            setPadding(dp(14),dp(6),dp(6),dp(6))
            addView(label("Reply is not available here for this chat.",14,muted).apply { setPadding(0,dp(4),dp(8),dp(4)) }, flex())
            addView(button("Open Google Messages") { messagesApp() }.apply { background = ripple(pill(android.graphics.Color.TRANSPARENT)) })
            visibility = View.GONE
        }
        panel.addView(closed,size().apply { topMargin = dp(4); bottomMargin = dp(4) })
        val input = messageField("Reply")
        val send = sendButton {}
        send.setOnClickListener {
            val text = input.text.toString()
            val message = DeviceMessages.chats().find { it.key == key }
            if (text.isNotBlank() && message != null && message.title == name && message.canReply) {
                if (DeviceMessages.reply(key,text)) {
                    pendingKey = key
                    pendingTime = message.updated
                    input.text.clear()
                    status.text = PASSED
                    status.visibility = View.VISIBLE
                } else toast("Could not reply. Check Google Messages before you try again.")
            }
        }
        send.ready(false)
        input.doAfterTextChanged { send.ready(!it.isNullOrBlank()) }
        val composer = composer(input, send)
        panel.addView(composer,size())
        var lastUpdate: Long? = null
        redraw = update@{
            val chat = DeviceMessages.chats().find { it.key == key } ?: return@update
            if (chat.title != name) {
                reset()
                refresh()
                return@update
            }
            composer.visibility = if (chat.canReply) View.VISIBLE else View.GONE
            closed.visibility = if (chat.canReply) View.GONE else View.VISIBLE
            status.text = if (chat.canReply && pendingKey == key && pendingTime == chat.updated) PASSED else ""
            status.visibility = if (status.text.isBlank()) View.GONE else View.VISIBLE
            if (lastUpdate == chat.updated) return@update
            lastUpdate = chat.updated
            bubbles(list, chat.messages.map { Bubble(it.text, it.mine, it.sender, it.time) }, name, input.takeIf { chat.canReply })
        }
        redraw?.invoke()
    }
    private companion object {
        const val PASSED = "Passed to Google Messages. Delivery is not confirmed."
    }
}
