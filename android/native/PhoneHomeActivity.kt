package org.moqui.mobile

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.text.InputType
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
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
    private lateinit var messages: LinkedMessages
    private var tab = "Calls"
    private var digits = ""
    private var generation = 0
    private val dark by lazy { resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }
    val paper by lazy { Color.parseColor(if (dark) "#121317" else "#FCFAFD") }
    val ink by lazy { Color.parseColor(if (dark) "#F5F2F7" else "#211E24") }
    val muted by lazy { Color.parseColor(if (dark) "#C8C4CD" else "#655F69") }
    val soft by lazy { Color.parseColor(if (dark) "#25262E" else "#F0EEF4") }
    val accent by lazy { Color.parseColor(if (dark) "#FFB5C5" else "#8C224B") }
    val selected by lazy { Color.parseColor(if (dark) "#502138" else "#FFDAE4") }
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
        minWidth = 0
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        setTextColor(accent)
        background = pill(soft)
        setPadding(dp(10),dp(6),dp(10),dp(6))
        setOnClickListener { action() }
    }
    fun field(hintText: String) = EditText(this).apply {
        hint = hintText
        setSingleLine()
        textSize = 17f
        setTextColor(ink)
        setHintTextColor(muted)
        background = pill(soft)
        setPadding(dp(18),dp(13),dp(18),dp(13))
        minimumHeight = dp(50)
    }
    fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    fun open(intent: Intent) {
        try { startActivity(intent) } catch (_: RuntimeException) { toast("No app could open this action.") }
    }
    fun server() = open(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    fun settings() = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        tab = saved?.getString("tab") ?: "Calls"
        digits = saved?.getString("digits").orEmpty()
        messages = LinkedMessages(this)
        body = box()
        tabs = box(false)
        val root = box().apply {
            setBackgroundColor(paper)
            addView(body, size(0, 1f))
            addView(tabs, size())
        }
        setContentView(root)
        org.moqui.simdialer.ObscuredTouches.forCall(window.decorView, false)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(i.left + dp(12), i.top + dp(8), i.right + dp(12), i.bottom + dp(8))
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
        onBackPressedDispatcher.addCallback(this) {
            if (tab == "Chats" && messages.back()) return@addCallback
            if (tab != "Calls") show("Calls") else moveTaskToBack(true)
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
        tab = page
        generation++
        body.removeAllViews()
        tabs.removeAllViews()
        listOf("Calls", "Keypad", "Contacts", "Chats").forEach { name ->
            tabs.addView(button(name) { if (name != tab) show(name) }.apply {
                textSize = 14f
                setPadding(0, dp(8), 0, dp(8))
                background = pill(if (name == page) selected else paper)
                setTextColor(if (name == page) accent else muted)
                isSelected = name == page
            }, flex())
        }
        when (page) {
            "Keypad" -> keypad()
            "Chats" -> messages.show(body)
            else -> directory(page == "Contacts")
        }
    }

    private data class Entry(val name: String, val number: String, val detail: String, val missed: Boolean = false, val id: Long = -1)
    private fun deviceContacts(): List<Entry> {
        val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.LABEL)
        val rows = mutableListOf<Entry>()
        contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, ContactsContract.CommonDataKinds.Phone.SORT_KEY_PRIMARY + " ASC")?.use { cursor ->
            while (cursor.moveToNext()) {
                val number = cursor.getString(1)?.trim().orEmpty()
                if (number.isBlank()) continue
                val kind = ContactsContract.CommonDataKinds.Phone.getTypeLabel(resources, cursor.getInt(3), cursor.getString(4))
                rows.add(Entry(cursor.getString(0).orEmpty().ifBlank { number }, number, "$kind · $number", id = cursor.getLong(2)))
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
                else -> type.replaceFirstChar { it.uppercase() }
            }
            val time = DateUtils.getRelativeTimeSpanString(call.getLong("date"), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            Entry(name.ifBlank { number.ifBlank { "Unknown caller" } }, number, "$direction · $time", type == "missed")
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 28 || requestCode == 29) show(tab)
    }
    private fun directory(contacts: Boolean) {
        val header = box(false)
        header.addView(label(if (contacts) "Contacts" else "Recent calls", 26), flex())
        if (contacts) header.addView(button("+ Add") { open(Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)) })
        else header.addView(button("Dial") { show("Keypad") })
        body.addView(header, size())
        val allowed = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        if (contacts && !allowed) {
            body.addView(label("Use contacts from this phone", 21))
            body.addView(label("See names and numbers here. Changes in Android Contacts appear automatically. Your address book stays on this phone.", 16, muted))
            body.addView(button("Import phone contacts") {
                val permission = Manifest.permission.READ_CONTACTS
                if (getPreferences(0).getBoolean("askedContacts", false) && !shouldShowRequestPermissionRationale(permission)) settings()
                else {
                    getPreferences(0).edit().putBoolean("askedContacts", true).apply()
                    requestPermissions(arrayOf(permission), 28)
                }
            }, size())
            body.addView(button("Open MR chats") { server() }, size())
            return
        }
        val held = SimRole.held(this)
        if (!contacts && (!held || SimRole.missing(this).isNotEmpty())) {
            body.addView(label("Call with your SIM", 22))
            body.addView(label("Use MR Phone to answer calls and see recent calls. Keep your current carrier and messaging app.", 16, muted))
            body.addView(button(if (held) "Allow phone permissions" else "Set as default phone") {
                open(Intent(this, SimRoleActivity::class.java))
            }, size())
            if (held) body.addView(button("App settings") { settings() }, size())
            body.addView(button("Open keypad") { show("Keypad") }, size())
            return
        }
        if (!contacts && android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            body.addView(button("Allow incoming call alerts") {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 29)
            }, size())
        }
        if (!contacts && android.os.Build.VERSION.SDK_INT >= 34 && getSystemService(android.app.NotificationManager::class.java)?.canUseFullScreenIntent() == false) {
            body.addView(button("Show calls on the lock screen") {
                open(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
            }, size())
        }
        val search = field(if (contacts) "Search phone contacts" else "Search recent calls")
        body.addView(search, size())
        val status = label("Loading…", 14, muted)
        val filters = box(false)
        filters.addView(status, flex())
        body.addView(filters, size())
        val list = ListView(this).apply { divider = null; isFastScrollEnabled = contacts }
        body.addView(list, size(0, 1f))
        val at = generation
        worker.execute {
            val result = runCatching { if (contacts) deviceContacts() else recent() }
            runOnUiThread {
                if (generation != at) return@runOnUiThread
                val entries = result.getOrNull()
                if (entries == null) {
                    status.text = "Could not read this list. Check permissions."
                    filters.addView(button("Settings") { settings() })
                    return@runOnUiThread
                }
                var missed = false
                var items: List<Entry> = entries
                val adapter = object : BaseAdapter() {
                    override fun getCount() = items.size
                    override fun getItem(position: Int) = items[position]
                    override fun getItemId(position: Int) = position.toLong()
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                        val item = getItem(position)
                        val row = convertView as? LinearLayout ?: box(false).apply {
                            setPadding(0, dp(5), 0, dp(5))
                            addView(label("", 18, accent).apply { background = pill(selected); gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(44), dp(44)))
                            addView(box().apply {
                                addView(label("").apply { setSingleLine() })
                                addView(label("", 13, muted).apply { setSingleLine() })
                            }, flex())
                            addView(button("Call") {})
                        }
                        (row.getChildAt(0) as TextView).text = item.name.take(1).uppercase()
                        val copy = row.getChildAt(1) as LinearLayout
                        (copy.getChildAt(0) as TextView).apply { text = item.name; setTextColor(if (item.missed) accent else ink) }
                        (copy.getChildAt(1) as TextView).text = item.detail
                        row.getChildAt(2).apply {
                            visibility = if (item.number.isBlank()) View.GONE else View.VISIBLE
                            contentDescription = "Call " + item.name
                            setOnClickListener { call(item.number) }
                        }
                        row.setOnClickListener { if (item.number.isNotBlank()) actions(item) }
                        return row
                    }
                }
                list.adapter = adapter
                fun filter() {
                    val term = search.text.toString().trim()
                    val digitsOnly = term.filter(Char::isDigit)
                    items = entries.filter { (!missed || it.missed) && (it.name.contains(term, true) ||
                        (digitsOnly.isNotEmpty() && it.number.filter(Char::isDigit).contains(digitsOnly))) }
                    status.text = when {
                        items.isEmpty() -> if (term.isNotBlank()) "No matches" else if (contacts) "No phone numbers" else "No calls"
                        contacts -> "On device · " + items.size
                        else -> if (missed) "Missed calls" else "All calls"
                    }
                    adapter.notifyDataSetChanged()
                }
                if (!contacts) filters.addView(button("Missed") {
                    missed = !missed
                    (filters.getChildAt(1) as Button).text = if (missed) "All" else "Missed"
                    filter()
                })
                search.doAfterTextChanged { filter() }
                filter()
            }
        }
    }
    private fun actions(item: Entry) {
        val options = arrayOf("Call", "Text in messaging app", "Edit number before calling", if (item.id >= 0) "Open contact" else "Save contact")
        ObscuredTouches.show(AlertDialog.Builder(this).setTitle(item.name + "\n" + item.number).setItems(options) { _, index ->
            when (index) {
                0 -> call(item.number)
                1 -> textNumber(item.number)
                2 -> { digits = PhoneNumberUtils.stripSeparators(item.number); show("Keypad") }
                3 -> if (item.id >= 0) open(Intent(Intent.ACTION_VIEW, Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, item.id.toString())))
                     else open(Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).putExtra(ContactsContract.Intents.Insert.PHONE, item.number))
            }
        })
    }
    fun textNumber(number: String) {
        val target = Telephony.Sms.getDefaultSmsPackage(this)
        if (target == packageName) { server(); return }
        open(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).setPackage(target))
    }
    private fun call(raw: String) {
        val number = PhoneNumberUtils.stripSeparators(raw)
        if (number.isBlank() || !number.matches(Regex("[+0-9*#,;]+"))) { toast("Check the number."); return }
        if (SimCalls.isEmergency(this, number)) {
            if (JSONObject(SimCalls.place(this, number, -1)).optString("state") == "refused") toast("Call failed. Use the system emergency dialer.")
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
            val result = JSONObject(SimCalls.place(this, number, lines.getJSONObject(index).getLong("subId")))
            if (result.optString("state") != "placed") toast("Call could not start. Check your SIM and phone permissions.")
        }
        when (lines.length()) {
            0 -> toast("No SIM available. Check your SIM and phone permissions.")
            1 -> place(0)
            else -> {
                val names = Array(lines.length()) { i -> lines.getJSONObject(i).let { "SIM " + it.optInt("slot") + " · " + it.optString("carrier") } }
                ObscuredTouches.show(AlertDialog.Builder(this).setTitle("Call $number").setItems(names) { _, i -> place(i) })
            }
        }
    }
    private fun keypad() {
        val column = box()
        val number = field("Phone number").apply {
            gravity = Gravity.CENTER
            textSize = 27f
            inputType = InputType.TYPE_CLASS_PHONE
            showSoftInputOnFocus = false
            setText(digits)
            setSelection(length())
            doAfterTextChanged {
                digits = it.toString()
                org.moqui.simdialer.ObscuredTouches.forCall(window.decorView, SimCalls.isEmergency(this@PhoneHomeActivity, digits))
            }
        }
        column.addView(number, size())
        val letters = listOf("", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", "")
        fun insert(key: String) {
            val lo = minOf(number.selectionStart, number.selectionEnd).coerceAtLeast(0)
            val hi = maxOf(number.selectionStart, number.selectionEnd).coerceAtLeast(0)
            number.text.replace(lo, hi, key)
        }
        "123456789*0#".chunked(3).forEachIndexed { r, keys ->
            val row = box(false)
            keys.forEachIndexed { i, key ->
                val tile = box().apply {
                    gravity = Gravity.CENTER
                    background = pill(soft, 38)
                    addView(label(key.toString(), 26).apply { setPadding(0,0,0,0) })
                    val hint = letters[3*r+i]
                    if (hint.isNotEmpty()) addView(label(hint, 11, muted).apply { setPadding(0,0,0,0); letterSpacing = .14f })
                    contentDescription = "$key $hint"
                    setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); insert(key.toString()) }
                    if (key == '0') setOnLongClickListener { insert("+"); true }
                }
                row.addView(tile, LinearLayout.LayoutParams(0, dp(72), 1f).apply { setMargins(dp(4),dp(4),dp(4),dp(4)) })
            }
            column.addView(row, size())
        }
        column.addView(box(false).apply {
            addView(button("Text") { if (digits.isNotBlank()) textNumber(digits) else toast("Enter a number.") }, flex())
            addView(button("Call") { call(digits) }.apply {
                background = pill(Color.rgb(12,115,75)); setTextColor(Color.WHITE); textSize = 19f
            }, LinearLayout.LayoutParams(0,dp(56),1.4f).apply { setMargins(dp(6),0,dp(6),0) })
            addView(button("Delete") {
                if (number.selectionStart == number.selectionEnd && number.selectionStart > 0) number.text.delete(number.selectionStart-1, number.selectionStart)
                else insert("")
            }.apply { setOnLongClickListener { number.text.clear(); true } }, flex())
        }, size())
        body.addView(ScrollView(this).apply { isFillViewport = true; addView(column) }, size(0, 1f))
    }
}
