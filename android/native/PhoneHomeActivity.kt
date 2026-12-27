package org.moqui.mobile

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.provider.Telephony
import android.telecom.DisconnectCause
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.text.InputType
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import org.json.JSONArray
import org.json.JSONObject
import org.moqui.simdialer.SimCalls
import org.moqui.simdialer.SimRole
import org.moqui.simdialer.SimRoleActivity
import java.util.concurrent.Executors

/** Local Android phone. No web session is required for the keypad, contacts or call history. */
class PhoneHomeActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var body: LinearLayout
    private lateinit var tabs: LinearLayout
    private lateinit var messages: PhoneInbox
    private var tab = HOME
    private var digits = ""
    private var generation = 0
    // Keep searches and positions only in this activity. Never write phone numbers to preferences.
    private val searches = mutableMapOf<Boolean, String>()
    private val positions = mutableMapOf<Boolean, Pair<Int, Int>>()
    private var missedOnly = false
    private var rememberList: (() -> Unit)? = null
    private val dark by lazy { resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }
    // Burgundy and brass from the rotary phone icon. The paper is rose white by day and velvet by night.
    val paper by lazy { Color.parseColor(if (dark) "#181518" else "#FFFCFB") }
    val ink by lazy { Color.parseColor(if (dark) "#F3E9EC" else "#241B20") }
    val muted by lazy { Color.parseColor(if (dark) "#CDB9BE" else "#6B5A5F") }
    val soft by lazy { Color.parseColor(if (dark) "#2B2529" else "#F5EFF0") }
    val line by lazy { Color.parseColor(if (dark) "#4A3A3F" else "#E2D0D4") }
    val accent by lazy { Color.parseColor(if (dark) "#FFB1C1" else "#862A46") }
    val onAccent by lazy { Color.parseColor(if (dark) "#4B0C20" else "#FFFFFF") }
    val selected by lazy { Color.parseColor(if (dark) "#63263A" else "#FBD9E0") }
    val brass by lazy { Color.parseColor(if (dark) "#E6C27A" else "#805616") }
    private val bar by lazy { Color.parseColor(if (dark) "#1D191C" else "#FFFCFB") }
    private val go = Color.parseColor("#156A47")
    fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
    fun box(vertical: Boolean = true) = LinearLayout(this).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    fun size(height: Int = -2, weight: Float = 0f) = LinearLayout.LayoutParams(-1, if (height > 0) dp(height) else height, weight)
    fun flex() = LinearLayout.LayoutParams(0, -2, 1f)
    fun pill(color: Int, radius: Int = 28) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    fun label(value: String, sp: Int = 16, color: Int = ink) = TextView(this).apply {
        text = value
        textSize = sp.toFloat()
        setTextColor(color)
        setPadding(dp(6), dp(5), dp(6), dp(5))
        if (sp >= 20) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minWidth = 0
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        minHeight = dp(48)
        stateListAnimator = null
        elevation = 0f
        setTextColor(accent)
        background = RippleDrawable(ColorStateList.valueOf((accent and 0x00ffffff) or 0x26000000), pill(soft), null)
        setPadding(dp(16),dp(6),dp(16),dp(6))
        setOnClickListener { AttemptEmitter.widgetClick(AttemptEmitter.widgetIdForLabel(value), "phone.home"); action() }
    }
    fun field(hintText: String) = EditText(this).apply {
        hint = hintText
        setSingleLine()
        textSize = 16f
        setTextColor(ink)
        setHintTextColor(muted)
        highlightColor = selected
        background = pill(soft)
        setPadding(dp(18),dp(13),dp(18),dp(13))
        minimumHeight = dp(52)
    }
    fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    /** Show a dialog that refuses obscured touches, with its buttons in the app's color. */
    fun dialog(builder: AlertDialog.Builder): AlertDialog = ObscuredTouches.show(builder).also { shown ->
        shown.getButton(AlertDialog.BUTTON_NEUTRAL)?.takeIf { it.visibility != View.VISIBLE }?.apply {
            text = "Report an issue"
            visibility = View.VISIBLE
            setOnClickListener { IssueReport.show(this@PhoneHomeActivity) }
        }
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach {
            shown.getButton(it)?.setTextColor(accent)
        }
    }
    fun open(intent: Intent) {
        try { startActivity(intent) } catch (_: RuntimeException) { toast("No app could open this action.") }
    }
    fun server() = open(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    fun settings() = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    override fun onCreate(saved: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(saved)
        IssueReport.initialize(this)
        AttemptEmitter.attachPlugins()
        tab = if (intent.action == "org.moqui.phone.SHOW_CHATS") "Chats" else saved?.getString("tab")?.takeIf { it in PAGES } ?: HOME
        digits = saved?.getString("digits").orEmpty()
        messages = PhoneInbox(this)
        body = box().apply { gravity = Gravity.TOP }
        // A hairline above the tab bar separates it from the page without a shadow.
        tabs = box(false).apply {
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.ColorDrawable(line),
                android.graphics.drawable.InsetDrawable(android.graphics.drawable.ColorDrawable(bar), 0, 1, 0, 0)))
        }
        val root = box().apply {
            setBackgroundColor(paper)
            addView(body, size(0, 1f))
            addView(tabs, size())
        }
        setContentView(root)
        org.moqui.simdialer.ObscuredTouches.forCall(window.decorView, false)
        // The bottom bar gives way to the keyboard, as in Google Messages, so the composer and search stay in view.
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val typing = insets.isVisible(WindowInsetsCompat.Type.ime())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            body.setPadding(i.left + dp(8), i.top + dp(4), i.right + dp(8), if (typing) maxOf(keyboard, i.bottom) + dp(4) else dp(4))
            tabs.visibility = if (typing) View.GONE else View.VISIBLE
            tabs.setPadding(i.left, 0, i.right, i.bottom)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
        onBackPressedDispatcher.addCallback(this) {
            if (tab == "Chats" && messages.back()) return@addCallback
            if (tab != HOME) show(HOME) else moveTaskToBack(true)
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == "org.moqui.phone.SHOW_CHATS") {
            if (tab == "Chats") messages.leave()
            show("Chats")
        }
    }
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("tab", tab)
        out.putString("digits", digits)
        super.onSaveInstanceState(out)
    }
    override fun onResume() {
        super.onResume()
        if (tab != "Chats" || body.childCount == 0) show(tab) else messages.resume()
    }
    override fun onPause() { messages.pause(); super.onPause() }
    override fun onDestroy() { generation++; messages.close(); worker.shutdownNow(); super.onDestroy() }

    private fun show(page: String) {
        currentFocus?.let { getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0) }
        if (tab == "Chats" && page != tab) messages.leave()
        org.moqui.simdialer.ObscuredTouches.forCall(window.decorView, page == "Keypad" && SimCalls.isEmergency(this, digits))
        rememberList?.invoke()
        rememberList = null
        tab = page
        generation++
        body.removeAllViews()
        tabs.removeAllViews()
        PAGES.forEach { name ->
            tabs.addView(nav(name, name == page) { if (name != tab) show(name) }, flex())
        }
        when (page) {
            "Keypad" -> keypad()
            "Chats" -> messages.show(body)
            else -> directory(page == "Contacts")
        }
    }

    private data class Entry(val name: String, val number: String, val detail: String, val missed: Boolean = false, val id: Long = -1, val kind: String = "", val time: String = "")
    private fun deviceContacts(): List<Entry> {
        val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.LABEL)
        val rows = mutableListOf<Entry>()
        contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, ContactsContract.CommonDataKinds.Phone.SORT_KEY_PRIMARY + " ASC")?.use { cursor ->
            while (cursor.moveToNext()) {
                val number = cursor.getString(1)?.trim().orEmpty()
                if (number.isBlank()) continue
                val kind = ContactsContract.CommonDataKinds.Phone.getTypeLabel(resources, cursor.getInt(3), cursor.getString(4))
                rows.add(Entry(cursor.getString(0).orEmpty().ifBlank { number }, number, "$kind, $number", id = cursor.getLong(2)))
            }
        } ?: error("Contacts unavailable")
        return rows.distinctBy { it.id to PhoneNumberUtils.stripSeparators(it.number) }
    }
    private fun recent(): List<Entry> {
        val calls = JSONArray(SimCalls.log(this, -1, 100))
        return (0 until calls.length()).map { i ->
            val call = calls.getJSONObject(i)
            val number = call.optString("number")
            val name = if (call.isNull("name")) "" else call.optString("name")
            val type = call.optString("type")
            val direction = when (type) {
                "out" -> "Outgoing"
                "in" -> "Incoming"
                "elsewhere" -> "Answered on another device"
                else -> type.replaceFirstChar { it.uppercase() }
            }
            val date = call.getLong("date")
            val time = DateUtils.formatDateTime(this, date, if (DateUtils.isToday(date))
                DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
            val kind = when (type) { "out" -> "Out"; "in", "elsewhere" -> "In"; else -> "Missed" }
            Entry(name.ifBlank { number.ifBlank { "Unknown caller" } }, number, direction, type == "missed", kind = kind, time = time)
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode in 71..73 && tab == "Chats") messages.resume()
        if (requestCode == 28 || requestCode == 29) show(tab)
    }
    private fun callAlertNotice() {
        val manager = getSystemService(android.app.NotificationManager::class.java) ?: return
        val sdk = android.os.Build.VERSION.SDK_INT
        val row = when {
            sdk >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !getPreferences(0).getBoolean("askedAlerts", false) ->
                notice("Incoming calls need notification access.", "Allow") {
                    getPreferences(0).edit().putBoolean("askedAlerts", true).apply()
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 29)
                }
            !org.moqui.simdialer.SimCallNotifications.canNotify(this) ->
                notice("Call notifications are off.", "Settings") {
                    open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                }
            org.moqui.simdialer.SimCallNotifications.ringImportance(this) < android.app.NotificationManager.IMPORTANCE_HIGH ->
                notice("Incoming calls may not appear over other apps.", "Settings") {
                    open(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, "sim-calls-ring"))
                }
            sdk >= 34 && !manager.canUseFullScreenIntent() ->
                notice("Show incoming calls on the lock screen.", "Settings") {
                    open(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
                }
            else -> return
        }
        body.addView(row, size().apply { bottomMargin = dp(8) })
    }

    private fun lastCallDetails() {
        val data = getSharedPreferences("last-call-end", MODE_PRIVATE)
        val rows = runCatching { JSONArray(data.getString("history", null) ?: "[]") }.getOrElse { JSONArray() }
        if (data.contains("end")) rows.put(JSONObject().put("start", data.getLong("start", 0))
            .put("end", data.getLong("end", 0)).put("cause", data.getInt("cause", 0))
            .put("action", if (data.getBoolean("requested", false)) "End" else ""))
        val contents = label(if (rows.length() == 0) "No connected calls recorded. MR Phone must be the default phone app." else "Checking calls…", 15)
        contents.setTextIsSelectable(true)
        contents.setPadding(dp(22), dp(10), dp(22), dp(10))
        val window = dialog(AlertDialog.Builder(this).setTitle("Recent call details")
            .setView(ScrollView(this).apply { addView(contents) }).setPositiveButton("Close", null)
            .setNeutralButton("Clear") { _, _ -> data.edit().clear().apply() })
        if (rows.length() == 0) return
        worker.execute {
            val exits = if (android.os.Build.VERSION.SDK_INT >= 30) runCatching {
                getSystemService(android.app.ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(packageName, 0, 32).map { Triple(it.pid, it.timestamp, it.reason) }
            }.getOrDefault(emptyList()) else emptyList()
            val result = (0 until rows.length()).joinToString("\n\n") { index ->
                val row = rows.getJSONObject(index)
                val start = row.optLong("start")
                val end = row.optLong("end")
                val until = if (end > 0) end else (0 until rows.length()).map { rows.getJSONObject(it).optLong("start") }
                    .filter { it > start }.minOrNull() ?: System.currentTimeMillis()
                val exit = exits.firstOrNull { it.first == row.optInt("pid", -1) && it.second in start..until }
                val duration = org.moqui.simdialer.SimCallRules.duration(start, end)
                val code = row.optInt("cause")
                val reason = when (code) {
                    DisconnectCause.LOCAL -> "Local"
                    DisconnectCause.REMOTE -> "Remote"
                    DisconnectCause.ERROR -> "Call service error"
                    DisconnectCause.RESTRICTED -> "Restricted"
                    DisconnectCause.OTHER, DisconnectCause.UNKNOWN -> "Unspecified"
                    else -> "Other"
                }
                val date = java.text.SimpleDateFormat("MMM d, HH:mm:ss", java.util.Locale.getDefault())
                buildString {
                    append(date.format(java.util.Date(start)))
                    if (end > 0) {
                        append(" · $duration\nAndroid: $reason ($code)")
                        val detail = row.optString("causeReason").trim()
                        if (detail.isNotEmpty()) append(" · $detail")
                    } else append(" · No end recorded")
                    append("\nMR Phone End: " + row.optString("action").ifBlank { "No request recorded" })
                    val routes = row.optJSONArray("routes")
                    val audioParts = mutableListOf<String>()
                    if (routes != null && routes.length() > 0) {
                        audioParts.add((0 until routes.length()).joinToString(" → ") { routes.optString(it) })
                    }
                    if (row.has("hd")) audioParts.add(if (row.optBoolean("hd")) "HD Voice" else "Standard voice")
                    if (audioParts.isNotEmpty()) append("\nAudio: " + audioParts.joinToString(" · "))
                    if (row.has("mutes") || row.has("mutedEnd")) {
                        val mutes = row.optInt("mutes", 0)
                        val mutedEnd = row.optBoolean("mutedEnd", false)
                        append("\nMute: " + when {
                            mutes == 0 && !mutedEnd -> "None"
                            mutes == 1 -> "1 time" + if (mutedEnd) " (ended muted)" else ""
                            else -> "$mutes times" + if (mutedEnd) " (ended muted)" else ""
                        })
                    }
                    val holds = row.optInt("holds", 0)
                    if (holds > 0) append("\nHold: " + if (holds == 1) "1 time" else "$holds times")
                    if (row.has("wifi")) append(if (row.optBoolean("wifi")) "\nWi-Fi calling reported" else "\nWi-Fi calling not reported")
                    if (row.has("switch")) append(" · changed at " + date.format(java.util.Date(row.optLong("switch"))))
                    if (exit != null) {
                        val cause = when (exit.third) {
                            3 -> "low memory"
                            4, 5 -> "crash"
                            6 -> "unresponsive"
                            10 -> "user request"
                            else -> "Android code " + exit.third
                        }
                        append("\nApp exit: $cause at " + date.format(java.util.Date(exit.second)))
                    }
                }
            }
            runOnUiThread { if (window.isShowing) contents.text = result }
        }
    }

    private fun directory(contacts: Boolean) {
        if (contacts) body.addView(topBar("Contacts", icon("Add", "Add contact") {
            open(Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI))
        }, reportMenu()), size())
        else {
            body.addView(topBar("Calls", icon("Info", "Last call details") { lastCallDetails() }, reportMenu()), size())
            if (SimRole.held(this)) callAlertNotice()
        }
        val allowed = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        if (contacts && !allowed) {
            val permission = Manifest.permission.READ_CONTACTS
            val blocked = getPreferences(0).getBoolean("askedContacts", false) && !shouldShowRequestPermissionRationale(permission)
            welcome(body, "Contacts", "Your phone book",
                "Find people by name or number and call them in one tap.",
                primary(if (blocked) "Allow in Settings" else "Show my contacts") {
                    if (blocked) settings()
                    else {
                        getPreferences(0).edit().putBoolean("askedContacts", true).apply()
                        requestPermissions(arrayOf(permission), 28)
                    }
                }, note = "Contacts stay on this phone. MR Phone reads them and does not upload them.")
            return
        }
        val held = SimRole.held(this)
        if (!contacts && (!held || SimRole.missing(this).isNotEmpty())) {
            welcome(body, "Dial", if (held) "Finish phone setup" else "Call with your SIM",
                if (held) "Allow the phone permissions to place calls and see your recent calls."
                else "Make MR Phone your phone app to answer calls and see recent calls here.",
                primary(if (held) "Allow phone permissions" else "Set as default phone") {
                    open(Intent(this, SimRoleActivity::class.java))
                }, if (held) button("App settings") { settings() } else button("Use the keypad") { show("Keypad") },
                note = "Your carrier, number and messaging app stay the same.")
            return
        }
        val query = search(if (contacts) "Search contacts" else "Search calls")
        query.setText(searches[contacts].orEmpty())
        query.setSelection(query.length())
        body.addView(query, size())
        val status = label("Loading…", 13, muted).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(10), dp(12), dp(4)) }
        val filters = box(false).apply { gravity = Gravity.CENTER }
        body.addView(if (contacts) status else filters, size())
        val list = ListView(this).apply {
            divider = null
            selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            isFastScrollEnabled = contacts
            clipToPadding = false
            setPadding(0, 0, 0, dp(8))
        }
        val none = empty(if (contacts) "Loading contacts…" else "Loading calls…")
        body.addView(FrameLayout(this).apply {
            addView(list, FrameLayout.LayoutParams(-1, -1))
            addView(none, FrameLayout.LayoutParams(-1, -1))
        }, size(0, 1f))
        list.emptyView = none
        val at = generation
        worker.execute {
            val result = runCatching { if (contacts) deviceContacts() else recent() }
            runOnUiThread {
                if (generation != at) return@runOnUiThread
                val entries = result.getOrNull()
                if (entries == null) {
                    none.text = "Could not read this list. Check the permissions in Settings."
                    status.text = ""
                    body.addView(button("Open Settings") { settings() }, size())
                    return@runOnUiThread
                }
                var missed = !contacts && missedOnly
                rememberList = {
                    if (list.childCount > 0) positions[contacts] = list.firstVisiblePosition to list.getChildAt(0).top
                }
                var items: List<Entry> = entries
                val adapter = object : BaseAdapter() {
                    override fun getCount() = items.size
                    override fun getItem(position: Int) = items[position]
                    override fun getItemId(position: Int) = position.toLong()
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                        val item = getItem(position)
                        val row = convertView as? LinearLayout ?: entryRow()
                        paintAvatar(row.getChildAt(0) as TextView, item.name)
                        val copy = row.getChildAt(1) as LinearLayout
                        (copy.getChildAt(0) as TextView).apply { text = item.name; setTextColor(if (item.missed) accent else ink) }
                        (copy.getChildAt(1) as TextView).apply {
                            text = item.detail
                            val sign = if (item.kind.isEmpty()) null else glyphDrawable(item.kind, if (item.missed) accent else muted, 16)
                            setCompoundDrawablesRelativeWithIntrinsicBounds(sign, null, null, null)
                        }
                        (row.getChildAt(2) as TextView).apply {
                            text = item.time
                            visibility = if (contacts) View.GONE else View.VISIBLE
                        }
                        val identity = listOf(item.name, item.number).filter { it.isNotBlank() }.distinct().joinToString(", ")
                        row.getChildAt(3).apply {
                            visibility = if (item.number.isBlank()) View.INVISIBLE else View.VISIBLE
                            contentDescription = "Call $identity"
                            setOnClickListener { call(item.number) }
                        }
                        row.contentDescription = listOf(identity, item.detail, item.time).filter { it.isNotBlank() }.joinToString(", ")
                        row.setOnClickListener { if (item.number.isNotBlank()) actions(item) }
                        return row
                    }
                }
                list.adapter = adapter
                fun filter() {
                    searches[contacts] = query.text.toString()
                    if (!contacts) missedOnly = missed
                    val term = query.text.toString().trim()
                    val digitsOnly = term.filter(Char::isDigit)
                    items = entries.filter { (!missed || it.missed) && (it.name.contains(term, true) ||
                        (digitsOnly.isNotEmpty() && it.number.filter(Char::isDigit).contains(digitsOnly))) }
                    none.text = when {
                        term.isNotBlank() -> "No results for “$term”"
                        contacts -> "No contacts with a phone number yet."
                        missed -> "No missed calls."
                        else -> "No calls yet. Calls you make and receive appear here."
                    }
                    status.text = if (contacts && items.isNotEmpty()) (if (items.size == 1) "1 contact" else "${items.size} contacts") else ""
                    if (term.isNotBlank()) AttemptEmitter.search(if (contacts) "contacts" else "calls", items.size, false)
                    adapter.notifyDataSetChanged()
                }
                fun chips() {
                    filters.removeAllViews()
                    filters.addView(chipRow(
                        chip("All", !missed) { if (missed) { missed = false; chips(); filter() } },
                        chip("Missed", missed) { if (!missed) { missed = true; chips(); filter() } }
                    ).apply { setPadding(0, dp(12), 0, dp(4)) }, size())
                }
                if (!contacts) chips()
                query.doAfterTextChanged { positions.remove(contacts); filter(); list.setSelection(0) }
                filter()
                positions[contacts]?.let { (index, offset) ->
                    if (index in items.indices) list.setSelectionFromTop(index, offset)
                }
            }
        }
    }
    private fun entryRow() = box(false).apply {
        setPadding(dp(8), dp(6), dp(0), dp(6))
        minimumHeight = dp(74)
        background = ripple(pill(Color.TRANSPARENT, 16))
        addView(avatar(""), LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(14) })
        addView(box().apply {
            addView(label("", 17).apply {
                setPadding(0, 0, 0, 0)
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
            addView(label("", 14, muted).apply {
                setPadding(0, dp(2), 0, 0)
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                compoundDrawablePadding = dp(6)
            })
        }, flex())
        addView(label("", 12, muted).apply {
            maxWidth = dp(84)
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.END
        })
        addView(icon("Calls", "Call", accent) {}.apply {
            background = ripple(android.graphics.drawable.InsetDrawable(pill(soft), dp(5)))
        }, iconSize())
    }
    private fun actions(item: Entry) {
        val options = arrayOf("Call", "Send message", "Edit number before calling", if (item.id >= 0) "View contact" else "Add to contacts")
        val title = if (item.name == item.number) item.number else item.name + "\n" + item.number
        dialog(AlertDialog.Builder(this).setTitle(title).setItems(options) { _, index ->
            when (index) {
                0 -> call(item.number)
                1 -> textNumber(item.number)
                2 -> { digits = PhoneNumberUtils.stripSeparators(item.number); show("Keypad") }
                3 -> if (item.id >= 0) open(Intent(Intent.ACTION_VIEW, Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, item.id.toString())))
                     else open(Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).putExtra(ContactsContract.Intents.Insert.PHONE, item.number))
            }
        })
    }
    fun messagesForward(text: String) {
        messages.leave()
        show("Chats")
        messages.forward(text)
    }
    fun textNumber(number: String) {
        show("Chats")
        messages.compose(number)
    }
    /** A call that did not start keeps the keypad digits, so the person can try again. */
    private fun showCallOutcome(result: JSONObject) {
        val outcome = CallOutcome.of(result.optString("state"), if (result.isNull("reason")) null else result.optString("reason"),
            result.optBoolean("emergency"))
        outcome.code?.let { IssueReport.trace(it) }
        outcome.message?.let { toast(it) }
    }
    internal fun call(raw: String) {
        val number = PhoneNumberUtils.stripSeparators(raw)
        if (number.isBlank()) { toast("Enter a number."); return }
        if (!number.matches(Regex("[+0-9*#,;]+"))) { toast("Check the number."); return }
        if (SimCalls.isEmergency(this, number)) {
            showCallOutcome(JSONObject(SimCalls.place(this, number, -1)))
            return
        }
        if (!SimRole.held(this)) {
            val target = getSystemService(TelecomManager::class.java)?.defaultDialerPackage
            if (target == null || target == packageName) { toast("Choose a default phone app first."); return }
            open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).setPackage(target))
            return
        }
        if (SimRole.missing(this).contains(Manifest.permission.CALL_PHONE) || SimRole.missing(this).contains(Manifest.permission.READ_PHONE_STATE)) {
            open(Intent(this, SimRoleActivity::class.java)); return
        }
        val lines = JSONArray(SimCalls.lines(this))
        fun place(index: Int) {
            showCallOutcome(JSONObject(SimCalls.place(this, number, lines.getJSONObject(index).getLong("subId"))))
        }
        when (lines.length()) {
            0 -> {
                AttemptEmitter.onCallPlaceFailed("no_sim")
                toast("No SIM available. Check your SIM and phone permissions.")
            }
            1 -> place(0)
            else -> {
                val names = Array(lines.length()) { i -> lines.getJSONObject(i).let { o ->
                    "SIM " + o.optInt("slot") + o.optString("carrier").takeIf { it.isNotBlank() }?.let { ", $it" }.orEmpty()
                } }
                dialog(AlertDialog.Builder(this).setTitle("Call $number with").setItems(names) { _, i -> place(i) })
            }
        }
    }
    /**
     * The keypad: round keys like the finger holes of a rotary dial, with brass letters. The number sits centered
     * in the free space above the keys; the keys and the call button share one center line.
     */
    private fun keypad() {
        body.addView(topBar("Keypad", reportMenu()), size())
        if (SimRole.held(this)) callAlertNotice()
        val rowWidth = dp((resources.configuration.screenWidthDp - 32).coerceIn(192, 340))
        val keyRoom = (resources.configuration.screenHeightDp - 320) / 4 - 12
        val key = minOf(dp(keyRoom.coerceIn(60, 78)), rowWidth / 3 - dp(10))
        val keyHeight = maxOf(key, (dp(54) * resources.configuration.fontScale).toInt())
        val compact = resources.configuration.screenHeightDp < 700
        val column = box().apply { gravity = Gravity.CENTER_HORIZONTAL }
        val number = field("Enter number").apply {
            gravity = Gravity.CENTER
            background = null
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            setHintTextColor(muted)
            letterSpacing = .03f
            inputType = InputType.TYPE_CLASS_PHONE
            showSoftInputOnFocus = false
            isCursorVisible = digits.isNotEmpty()
            contentDescription = "Phone number"
            setText(digits)
            setSelection(length())
        }
        val save = button("Add to contacts") {
            open(Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).putExtra(ContactsContract.Intents.Insert.PHONE, digits))
        }.apply { background = ripple(pill(Color.TRANSPARENT)); textSize = 14f }
        val message = icon("Chats", "Send message", muted) { if (digits.isNotBlank()) textNumber(digits) }
        val erase = icon("Backspace", "Delete", muted) {}
        fun fit() {
            number.textSize = when { digits.isEmpty() -> 22f; digits.length > 16 -> 24f; digits.length > 12 -> 30f; else -> if (compact) 34f else 40f }
            val shown = if (digits.isEmpty()) View.INVISIBLE else View.VISIBLE
            save.visibility = shown
            message.visibility = shown
            erase.visibility = shown
            number.isCursorVisible = digits.isNotEmpty()
        }
        number.doAfterTextChanged {
            digits = it.toString()
            fit()
            org.moqui.simdialer.ObscuredTouches.forCall(window.decorView, SimCalls.isEmergency(this@PhoneHomeActivity, digits))
        }
        fit()
        // The display takes the free height, so the number stays centered above the keys on any screen.
        column.addView(box().apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(if (compact) 96 else 132)
            addView(number, size())
            addView(save, LinearLayout.LayoutParams(-2, -2))
        }, LinearLayout.LayoutParams(-1, -2, 1f))
        val letters = listOf("", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", "")
        fun insert(value: String) {
            val lo = minOf(number.selectionStart, number.selectionEnd).coerceAtLeast(0)
            val hi = maxOf(number.selectionStart, number.selectionEnd).coerceAtLeast(0)
            number.text.replace(lo, hi, value)
        }
        "123456789*0#".chunked(3).forEachIndexed { r, keys ->
            val row = box(false)
            keys.forEachIndexed { i, digit ->
                val hint = letters[3*r+i]
                val tile = box().apply {
                    gravity = Gravity.CENTER
                    background = RippleDrawable(ColorStateList.valueOf(selected),
                        GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(soft) }, null)
                    addView(label(digit.toString(), if (compact) 26 else 32).apply {
                        gravity = Gravity.CENTER
                        setPadding(0,0,0,0)
                        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                        includeFontPadding = false
                    }, LinearLayout.LayoutParams(-2, -2))
                    // Every key keeps a letter line, empty or not, so all digits share one height.
                    addView(label(hint.ifEmpty { " " }, 11, brass).apply {
                        gravity = Gravity.CENTER
                        setPadding(0,dp(2),0,0)
                        letterSpacing = .14f
                        includeFontPadding = false
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        visibility = if (hint.isEmpty()) View.INVISIBLE else View.VISIBLE
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(-2, -2))
                    contentDescription = if (digit == '0') "0, hold for plus" else "$digit $hint".trim()
                    isFocusable = true
                    isClickable = true
                    setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); insert(digit.toString()) }
                    if (digit == '0') setOnLongClickListener { insert("+"); true }
                }
                row.addView(box().apply {
                    gravity = Gravity.CENTER
                    addView(tile, LinearLayout.LayoutParams(key, keyHeight))
                }, LinearLayout.LayoutParams(0, keyHeight + dp(if (compact) 10 else 14), 1f))
            }
            column.addView(row, LinearLayout.LayoutParams(rowWidth, -2))
        }
        erase.setOnClickListener {
            if (number.selectionStart == number.selectionEnd && number.selectionStart > 0) number.text.delete(number.selectionStart-1, number.selectionStart)
            else insert("")
        }
        erase.setOnLongClickListener { number.text.clear(); true }
        val callKey = ImageButton(this).apply {
            setImageDrawable(glyphDrawable("Calls", Color.WHITE, 28))
            scaleType = ImageView.ScaleType.CENTER
            background = RippleDrawable(ColorStateList.valueOf(0x33ffffff),
                pill(go, 40), null)
            stateListAnimator = null
            contentDescription = "Call"
            setOnClickListener { call(digits) }
        }
        // The call row uses the key grid's three columns, so the call button sits under 0 and the side
        // actions under * and #. Hidden side actions stay INVISIBLE to hold that geometry.
        column.addView(box(false).apply {
            listOf(message to dp(56), callKey to minOf(dp(72), key + dp(4)), erase to dp(56)).forEach { (view, side) ->
                addView(box().apply {
                    gravity = Gravity.CENTER
                    addView(view, LinearLayout.LayoutParams(if (view === callKey) -1 else side, side))
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }, LinearLayout.LayoutParams(rowWidth, -2).apply { topMargin = dp(if (compact) 6 else 10); bottomMargin = dp(if (compact) 10 else 18) })
        body.addView(ScrollView(this).apply { isFillViewport = true; addView(column) }, size(0, 1f))
    }
    companion object {
        /** The tab order. MR Phone opens on Chats. */
        val PAGES = listOf("Chats", "Contacts", "Calls", "Keypad")
        const val HOME = "Chats"
    }
}
