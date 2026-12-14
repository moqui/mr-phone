package org.moqui.mobile

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import java.util.Date

/** Render active Google Messages notifications. Keep the composer intact when notifications change. */
class PhoneInbox(private val host: PhoneHomeActivity) {
    private val desktop = LinkedMessages(host)
    private val rcs: RcsInbox? = RcsFeature.create(host)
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
        if (rcs != null && rcs.linked && !linked) {
            rcsOpen = true
            rcs.show(panel)
            return
        }
        resume()
    }
    fun resume() {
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
        DeviceMessages.observe(null)
        desktop.pause()
        rcs?.pause()
    }
    fun leave() {
        pause()
        desktop.leave()
        rcs?.leave()
        active = false
        linked = false
        rcsOpen = false
        reset()
    }
    fun close() { leave(); desktop.close(); rcs?.close() }
    private fun reset() {
        current = null
        redraw = null
        host.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    fun back(): Boolean {
        if (rcsOpen && rcs != null) {
            if (rcs.back()) return true
            rcsOpen = false
            rcs.leave()
            resume()
            return true
        }
        if (linked) {
            if (desktop.back()) return true
            linked = false
            desktop.leave()
            resume()
            return true
        }
        if (current == null) return false
        reset()
        refresh()
        return true
    }
    private fun refresh() {
        if (!active || linked || rcsOpen) return
        val ready = DeviceMessages.enabled(host) && DeviceMessages.granted(host)
        if (!ready) reset()
        else host.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val key = current
        if (key != null && DeviceMessages.chats().any { it.key == key }) {
            redraw?.invoke()
            return
        }
        if (key != null) {
            host.toast("Notification closed. Open Google Messages for the conversation.")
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
        ObscuredTouches.show(AlertDialog.Builder(this)
            .setTitle("Allow notification access?")
            .setMessage("Android grants access to all notifications. MR Phone filters for Google Messages and keeps active previews in memory on this device. Replies go through Google Messages, which may use SMS. No message history is imported.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Continue") { _, _ ->
                DeviceMessages.setEnabled(this, true)
                if (DeviceMessages.granted(this)) refresh() else access()
            })
    }
    private fun messagesApp() = with(host) {
        val intent = packageManager.getLaunchIntentForPackage("com.google.android.apps.messaging")
        if (intent != null) open(intent)
        else toast("Install or enable Google Messages first.")
    }
    private fun openRcs() {
        val client = rcs ?: return
        DeviceMessages.observe(null)
        reset()
        linked = false
        rcsOpen = true
        client.show(panel)
    }
    private fun options(anchor: View) = with(host) {
        val menu = PopupMenu(this, anchor)
        if (rcs != null) menu.menu.add("RCS (on-device)").setOnMenuItemClickListener { openRcs(); true }
        menu.menu.add("Google Messages").setOnMenuItemClickListener { messagesApp(); true }
        menu.menu.add("Desktop companion").setOnMenuItemClickListener {
            DeviceMessages.observe(null)
            reset()
            linked = true
            host.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            desktop.show(panel)
            true
        }
        if (DeviceMessages.enabled(this)) menu.menu.add("Turn off phone previews").setOnMenuItemClickListener {
            DeviceMessages.setEnabled(this, false)
            refresh()
            if (DeviceMessages.granted(this)) access()
            true
        }
        menu.show()
    }
    private fun inbox(ready: Boolean): Unit = with(host) {
        panel.removeAllViews()
        val top = box(false)
        top.addView(label("Chats",28),flex())
        top.addView(button("MR chats") { server() })
        val more = button("•••") {}.apply {
            contentDescription = "Chat options"
            background = pill(paper)
            setOnClickListener { options(it) }
        }
        top.addView(more)
        panel.addView(top,size().apply { bottomMargin = dp(12) })
        if (!ready) {
            if (rcs != null) {
                welcome(panel,"Chats","RCS on this phone",
                    "Configure native GSMA RCS on this phone, or use active Google Messages notification previews.",
                    primary("Configure RCS") { openRcs() },
                    button("Notification previews") { optIn() })
            } else {
                welcome(panel,"Chats","Reply on this phone",
                    "See active Google Messages notifications here. Reply when Android offers it. No computer or server needed.",
                    primary("Connect Google Messages") { optIn() },
                    button("Open Google Messages") { messagesApp() })
            }
            return@with
        }
        val rows = DeviceMessages.chats().sortedByDescending { it.updated }
        if (rows.isEmpty()) {
            val connected = DeviceMessages.connected()
            welcome(panel,"Chats",if (connected) "No active messages" else "Waiting for Android",
                if (connected) "New Google Messages notifications appear here until dismissed. Open Google Messages to start a chat or see your history."
                else "Check notification access for MR Phone and enable alerts in Google Messages.",
                primary(if (connected) "Open Google Messages" else "Check access") { if (connected) messagesApp() else access() })
            return@with
        }
        panel.addView(label("Active notifications · Google Messages",13,muted),size())
        val list = box()
        rows.forEach { chat ->
            val row = box(false).apply {
                setPadding(dp(4),dp(12),dp(4),dp(12))
                isFocusable = true
                setOnClickListener { conversation(chat.key,chat.title) }
            }
            row.addView(avatar(chat.title),LinearLayout.LayoutParams(dp(48),dp(48)).apply { rightMargin = dp(6) })
            val copy = box()
            val titleRow = box(false)
            titleRow.addView(label(chat.title,17).apply { setSingleLine(); typeface = Typeface.DEFAULT_BOLD }, flex())
            val time = if (DateUtils.isToday(chat.updated)) DateFormat.getTimeFormat(this) else DateFormat.getDateFormat(this)
            titleRow.addView(label(time.format(Date(chat.updated)),12,muted))
            copy.addView(titleRow,size())
            copy.addView(label(chat.messages.lastOrNull()?.text.orEmpty(),15,muted).apply { maxLines = 2 }, size())
            row.addView(copy,flex())
            list.addView(row,size())
        }
        panel.addView(ScrollView(this).apply { addView(list) }, size(0,1f))
    }
    private fun conversation(key: String, name: String): Unit = with(host) {
        current = key
        panel.removeAllViews()
        val header = box(false)
        header.addView(button("Back") { back() })
        header.addView(label(name,20).apply { maxLines = 2 },flex())
        header.addView(button("History") { messagesApp() }.apply { contentDescription = "Open Google Messages for history" })
        panel.addView(header,size())
        panel.addView(label("Notification preview · Google Messages chooses RCS or SMS",13,muted),size())
        val list = box()
        val scroll = ScrollView(this).apply { addView(list) }
        panel.addView(scroll, size(0,1f))
        val status = label("",14,muted)
        panel.addView(status,size())
        val composer = box(false)
        val input = field("Reply").apply { setSingleLine(false); maxLines = 4 }
        val send = primary("Send") {
            val text = input.text.toString()
            val message = DeviceMessages.chats().find { it.key == key }
            if (text.isNotBlank() && message != null && message.title == name && message.canReply) {
                if (DeviceMessages.reply(key,text)) {
                    pendingKey = key
                    pendingTime = message.updated
                    input.text.clear()
                    status.text = "Passed to Google Messages · delivery unconfirmed"
                    status.visibility = View.VISIBLE
                } else toast("Could not reply. Check Google Messages before retrying.")
            }
        }
        send.isEnabled = false
        send.alpha = .45f
        input.doAfterTextChanged {
            send.isEnabled = !it.isNullOrBlank()
            send.alpha = if (send.isEnabled) 1f else .45f
        }
        composer.addView(input,flex().apply { rightMargin = dp(6) })
        composer.addView(send)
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
            status.text = when {
                !chat.canReply -> "No Reply action. Open Google Messages to continue."
                pendingKey == key && pendingTime == chat.updated -> "Passed to Google Messages · delivery unconfirmed"
                else -> ""
            }
            status.visibility = if (status.text.isBlank()) View.GONE else View.VISIBLE
            if (lastUpdate == chat.updated) return@update
            lastUpdate = chat.updated
            list.removeAllViews()
            for (msg in chat.messages) {
                val align = if (msg.mine) Gravity.END else Gravity.START
                val bubble = box().apply {
                    background = pill(if (msg.mine) selected else soft,20)
                    setPadding(dp(10),dp(5),dp(10),dp(5))
                    if (!msg.mine && msg.sender.isNotBlank() && msg.sender != name) addView(label(msg.sender,13,accent))
                    addView(label(msg.text,16).apply { maxWidth = (resources.displayMetrics.widthPixels * .72f).toInt() })
                    if (msg.time > 0) addView(label(DateFormat.getTimeFormat(host).format(Date(msg.time)),11,muted))
                }
                list.addView(bubble,LinearLayout.LayoutParams(-2,-2).apply { gravity = align; bottomMargin = dp(8) })
            }
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
        redraw?.invoke()
    }
}
