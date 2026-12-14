package org.moqui.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import android.telephony.SubscriptionManager
import android.text.format.DateUtils
import android.view.*
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import org.moqui.simsms.SimSms
import org.moqui.simsms.SimProvider
import org.moqui.simsms.SimRole
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

/** Local Android texts, carrier RCS and opt-in notification previews. SIM sync runs in the signed-in shell. */
class LocalChats(private val host: PhoneHomeActivity, private val options: (View) -> Unit,
                 private val chatSettings: () -> Unit, private val rcs: RcsInbox?,
                 private val carrier: (String) -> Unit, private val preview: (String, String) -> Unit,
                 private val setupRcs: () -> Unit) {
    private data class Person(val name: String, val number: String)
    private data class Row(val id: Long, val number: String, val text: String, val time: Long, val type: Int,
                           val members: List<String> = emptyList(), val sender: String = number, val parts: List<ChatPart> = emptyList())
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var panel: LinearLayout
    private var people = emptyList<Person>()
    private var names = emptyMap<String, String>()
    private var threads = emptyList<Row>()
    private var selectedRow: Row? = null
    private var peer: String? = null
    private var picking = false
    private var visible = false
    private var observing = false
    @Volatile private var generation = 0
    private val mediaWorker = Executors.newSingleThreadExecutor()
    private var useSim = false
    private var routeUpdate: (() -> Unit)? = null
    private fun carrierNumber(chat: ChatPreview): String? =
        chat.peer?.takeIf { it.startsWith("tel:") }?.removePrefix("tel:")?.let { number(it) }

    private var carrierChats = emptyList<ChatPreview>()
    private var shown = emptyList<Row>()
    private var loading = true
    private var problem = ""
    private fun redrawInbox() {
        if (visible && peer == null && !picking) renderRows?.invoke(shown)
    }
    private var limit = 100
    private var category = "All"
    private var query = ""
    private val searchUpdate = Runnable { if (visible && !picking && peer == null) load() }
    private val drafts = mutableMapOf<String, String>()
    private var renderRows: ((List<Row>) -> Unit)? = null
    private val update = Runnable { if (visible) load() }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            main.removeCallbacks(update)
            main.postDelayed(update, 180)
        }
    }
    private fun allowed(permission: String) = host.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    private fun number(raw: String): String? {
        if (!raw.matches(Regex("[+0-9 ().-]+"))) return null
        return PhoneNumberUtils.stripSeparators(raw).takeIf { it.matches(Regex("[+]?[0-9]{3,15}")) }
    }
    private val country by lazy { runCatching { SimSms.countryOf(host, null).uppercase() }.getOrDefault("") }
    private val normalized = mutableMapOf<String,String>()
    private fun key(raw: String): String {
        val clean = number(raw) ?: return raw
        return synchronized(normalized) {
            normalized.getOrPut(clean) { PhoneNumberUtils.formatNumberToE164(clean, country) ?: clean }
        }
    }
    private fun name(raw: String) = names[key(raw)] ?: raw
    private fun title(row: Row) = if (row.members.size > 1) row.members.joinToString(", ") { name(it) } else name(row.number)
    private fun readPeople(): List<Person> {
        if (!allowed(Manifest.permission.READ_CONTACTS)) return emptyList()
        val result = mutableListOf<Person>()
        host.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER),
            null, null, Phone.SORT_KEY_PRIMARY + " ASC")?.use { cursor ->
            while (cursor.moveToNext()) {
                val address = number(cursor.getString(1).orEmpty()) ?: continue
                result.add(Person(cursor.getString(0).orEmpty().ifBlank { address }, address))
            }
        }
        return result.distinctBy { it.number }
    }

    fun show(container: LinearLayout, number: String? = null) {
        panel = container
        selectedRow = null
        peer = number
        useSim = false
        shown = emptyList()
        picking = false
        query = ""
        category = "All"
        limit = 100
        renderRows = null
        resume()
    }
    fun pause() {
        if (visible) {
            DeviceMessages.observe(null)
            rcs?.watch(null, carrier)
        }
        visible = false
        generation++
        main.removeCallbacks(update)
        main.removeCallbacks(searchUpdate)
        if (observing) host.contentResolver.unregisterContentObserver(observer)
        observing = false
    }
    fun leave() {
        pause()
        renderRows = null
        routeUpdate = null
        selectedRow = null
        peer = null
        picking = false
        people = emptyList()
        names = emptyMap()
        threads = emptyList()
        shown = emptyList()
        carrierChats = emptyList()
        problem = ""
        loading = true
    }
    fun close() { leave(); worker.shutdownNow(); mediaWorker.shutdownNow(); drafts.clear() }
    fun back(): Boolean {
        if (peer == null && !picking && category == "All" && query.isEmpty()) return false
        selectedRow = null
        peer = null
        picking = false
        query = ""
        category = "All"
        limit = 100
        renderRows = null
        resume()
        return true
    }
    fun resume() {
        visible = true
        val canRead = allowed(Manifest.permission.READ_SMS)
        val connected = rcs?.linked == true || (DeviceMessages.enabled(host) && DeviceMessages.granted(host))
        if (!canRead && !connected) {
            renderRows = null
            panel.removeAllViews()
            with(host) {
                panel.addView(topBar("Chats", icon("More", "Chat options") {}.apply { setOnClickListener { options(it) } }), size())
                val asked = getPreferences(0).getBoolean("askedSms", false)
                val blocked = asked && !shouldShowRequestPermissionRationale(Manifest.permission.READ_SMS)
                fun ask() {
                    getPreferences(0).edit().putBoolean("askedSms", true).apply()
                    requestPermissions(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS), 71)
                }
                if (!asked) ask()
                welcome(panel, "Chats", "Your messages", "Read texts from this phone. Your default messaging app stays the same.",
                    primary(if (blocked) "Allow SMS in Settings" else "Show messages") {
                        if (blocked) settings() else ask()
                    }, if (rcs == null) null else button("Set up RCS") { setupRcs() })
            }
            return
        }
        if (!canRead) {
            generation++
            if (rcs?.linked != true) {
                peer = null
                picking = false
            }
            selectedRow = null
            threads = emptyList()
            shown = emptyList()
            problem = ""
            loading = false
            renderRows = null
        }
        if (rcs?.linked == true) rcs.watch({ chats ->
            carrierChats = chats
            if (visible && peer != null) {
                routeUpdate?.invoke()
                renderRows?.invoke(shown)
            } else redrawInbox()
        }, carrier)
        else carrierChats = emptyList()
        if (DeviceMessages.enabled(host)) DeviceMessages.observe { redrawInbox() }
        if (canRead && !observing) {
            host.contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
            host.contentResolver.registerContentObserver(Telephony.Mms.CONTENT_URI, true, observer)
            observing = true
        }
        if (renderRows == null) render()
        load()
    }
    private fun render() {
        routeUpdate = null
        panel.removeAllViews()
        val target = peer
        if (target == null) inbox() else thread(target)
    }
    private fun multimedia(thread: Long?, target: String?, count: Int, term: String, ticket: Int, filter: String): List<Row> {
        val out = mutableListOf<Row>()
        val seen = mutableSetOf<Long>()
        val where = "msg_box IN (1,2,4,5) AND m_type IN (128,132)" + if (thread == null) "" else " AND thread_id = ?"
        host.contentResolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id","thread_id"), where,
            thread?.let { arrayOf(it.toString()) }, "date DESC, _id DESC")?.use { c ->
            while (ticket == generation && out.size < count && c.moveToNext()) {
                val id = c.getLong(1)
                if (target == null && filter == "All" && term.isBlank() && id > 0 && id in seen) continue
                val item = runCatching { SimProvider.rowJson(host, "mms", c.getLong(0)) }.getOrNull() ?: continue
                val recipients = item.optJSONArray("recipients") ?: continue
                val members = (0 until recipients.length()).mapNotNull { number(recipients.getJSONObject(it).optString("raw")) }.distinct()
                if (members.isEmpty() || members.size != recipients.length()) continue
                val raw = members.singleOrNull() ?: "mms:$id"
                if (target != null && key(raw) != key(target)) continue
                val data = item.optJSONArray("parts")
                val parts = (0 until (data?.length() ?: 0)).mapNotNull { pos ->
                    val part = data?.optJSONObject(pos) ?: return@mapNotNull null
                    val type = part.optString("contentType").substringBefore(';').lowercase()
                    val partId = part.optLong("partId")
                    if (partId <= 0 || type in listOf("application/smil", "text/plain")) return@mapNotNull null
                    ChatPart(partId, type, part.optString("name"))
                }
                val body = item.optString("text").ifBlank { parts.firstOrNull()?.description ?: "Attachment" }
                if (!matchesMedia(filter, term, body + " " + raw, parts)) continue
                val sender = item.optJSONObject("sender")?.optString("raw").orEmpty()
                val kind = when (item.optString("status")) { "failed" -> 5; "sending" -> 4; else -> if (item.optBoolean("outgoing")) 2 else 1 }
                out.add(Row(id, raw, body, item.optLong("date"), kind, members, sender.ifBlank { members.singleOrNull() ?: "Unknown sender" }, parts))
                seen.add(id)
            }
        }
        return out
    }

    private fun load() {
        if (!visible || !allowed(Manifest.permission.READ_SMS)) return
        val ticket = ++generation
        val target = peer
        val count = limit
        loading = true
        val term = if (!picking && target == null) query.trim() else ""
        val filterKind = if (target == null && !picking) category else "All"
        val searching = filterKind != "All" || term.isNotEmpty()
        val known = threads
        val selected = selectedRow
        val thread = (selected?.id ?: target?.let { t -> known.find { key(it.number) == key(t) }?.id })?.takeIf { it > 0 }
        var sms: List<Row>? = null
        var media: List<Row>? = null
        val failures = mutableListOf<String>()
        fun display() {
            if (!visible || generation != ticket) return
            loading = sms == null || media == null
            problem = failures.joinToString(" and ")
            val merged = (sms.orEmpty() + media.orEmpty()).sortedByDescending { it.time }
            val rows = (if (target == null && !searching) merged.distinctBy { if (it.id > 0) "t:${it.id}" else key(it.number) } else merged).take(count)
            if (loading && rows.isEmpty() && failures.isEmpty()) return
            if (target == null && !searching) threads = rows
            shown = rows
            renderRows?.invoke(shown)
        }
        mediaWorker.execute {
            if (ticket != generation) return@execute
            val result = runCatching { multimedia(thread, target, count, term, ticket, filterKind) }
            main.post {
                media = result.getOrElse { failures.add("MMS"); emptyList() }
                display()
            }
        }
        worker.execute {
            if (ticket != generation) return@execute
            val result = runCatching {
                val rows = mutableListOf<Row>()
                if (filterKind != "Links" && filterKind != "All") return@runCatching rows
                val seen = mutableSetOf<String>()
                val filter = when {
                    term.isNotEmpty() -> " AND (instr(lower(body),lower(?)) > 0 OR instr(address,?) > 0)"
                    target == null -> ""
                    thread != null -> " AND thread_id = ?"
                    else -> " AND (address = ? OR PHONE_NUMBERS_EQUAL(address, ?))"
                }
                val args = if (term.isNotEmpty()) arrayOf(term, term) else target?.let { if (thread == null) arrayOf(it, it) else arrayOf(thread.toString()) }
                host.contentResolver.query(Telephony.Sms.CONTENT_URI,
                    arrayOf("thread_id", "address", "body", "date", "type"),
                    "type IN (1,2,4,5,6)$filter", args, "date DESC, _id DESC")?.use { c ->
                    while (ticket == generation && rows.size < count && c.moveToNext()) {
                        val raw = c.getString(1)?.trim().orEmpty()
                        if (filterKind == "Links" && !matchesMedia("Links", "", c.getString(2).orEmpty(), emptyList())) continue
                        if (raw.isEmpty() || (target == null && !searching && !seen.add(if (c.getLong(0) > 0) "t:${c.getLong(0)}" else key(raw)))) continue
                        if (target != null && key(raw) != key(target)) continue
                        rows.add(Row(c.getLong(0), raw, c.getString(2).orEmpty(), c.getLong(3), c.getInt(4)))
                    }
                } ?: error("SMS provider unavailable")
                rows
            }
            main.post {
                sms = result.getOrElse { failures.add("SMS"); emptyList() }
                display()
            }
            if (ticket != generation) return@execute
            val contacts = runCatching { readPeople() }.getOrDefault(emptyList())
            val index = contacts.associate { key(it.number) to it.name }
            main.post {
                if (!visible || generation != ticket) return@post
                val oldTitle = selected?.let { title(it) } ?: target?.let { name(it) }
                val changed = names != index || people != contacts
                people = contacts
                names = index
                if (target != null && oldTitle != (selected?.let { title(it) } ?: name(target))) render()
                if (changed) {
                    if (picking) renderRows?.invoke(emptyList()) else display()
                }
            }
        }
    }
    private fun inbox(): Unit = with(host) {
        val search = search(if (picking) "Name or phone number" else "Search messages")
        if (picking) panel.addView(topBar("New chat", lead = icon("Back", "Back to chats") { back() }), size())
        else panel.addView(topBar("Chats", icon("More", "Chat options") {}.apply { setOnClickListener { options(it) } }), size())
        panel.addView(search, size())
        if (!picking) {
            val chips = box(false)
            val filters = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                visibility = View.GONE
                addView(chips)
            }
            fun select(kind: String) {
                category = kind
                limit = 100
                chips.removeAllViews()
                for (choice in searchKinds) chips.addView(chip(choice, choice == category) {
                    select(choice)
                    loading = true
                    renderRows?.invoke(emptyList())
                    load()
                })
            }
            select(category)
            search.setOnFocusChangeListener { _, focused ->
                filters.visibility = if (focused || category != "All" || query.isNotEmpty()) View.VISIBLE else View.GONE
            }
            panel.addView(filters, size())
        }
        val list = box()
        val viewport = FrameLayout(this)
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            addView(list)
        }
        viewport.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        panel.addView(viewport, size(0, 1f))
        fun openThread(raw: String, row: Row? = null) {
            selectedRow = row ?: threads.firstOrNull { key(it.number) == key(raw) }
            peer = raw
            useSim = false
            shown = emptyList()
            picking = false
            limit = 100
            query = ""
            category = "All"
            render()
            renderRows?.invoke(shown)
            load()
        }
        if (!picking && (allowed(Manifest.permission.READ_SMS) || rcs?.linked == true)) {
            val start = primary("Start chat") {
                picking = true
                query = ""
                render()
                load()
            }.apply {
                elevation = dp(5).toFloat()
                minimumHeight = dp(56)
                setPaddingRelative(dp(18), dp(8), dp(20), dp(8))
                setCompoundDrawablesRelativeWithIntrinsicBounds(glyphDrawable("Chats", onAccent, 22), null, null, null)
                compoundDrawablePadding = dp(10)
                // Let the last conversation scroll clear of the button, including at large font sizes.
                addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
                    scroll.setPadding(0, 0, 0, bottom - top + dp(28))
                }
            }
            viewport.addView(start, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(12)
                bottomMargin = dp(12)
            })
        }
        renderRows = { rows ->
            list.removeAllViews()
            val q = query.trim()
            val typed = number(q)
            if (typed != null && picking) list.addView(chatRow(typed, "Send a text", "") { openThread(typed) }, size())
            if (picking && !allowed(Manifest.permission.READ_CONTACTS)) {
                list.addView(button("Show contacts") { requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 72) }, size())
            }
            val chats = mutableListOf<ChatPreview>()
            if (!picking) {
                for (chat in carrierChats) {
                    val match = chat.history.lastOrNull { matchesMedia(category, q, it, emptyList()) }
                    if (match != null || (category == "All" && chat.title.contains(q, true)))
                        chats.add(chat.copy(text = if (match != null) "RCS · " + ReactionText.preview(match) else chat.text,
                            open = { carrierNumber(chat)?.let { openThread(it) } ?: chat.open() }))
                }
                if (DeviceMessages.enabled(host) && DeviceMessages.granted(host)) {
                    DeviceMessages.chats().filter { it.identified }.forEach { chat ->
                        val match = chat.messages.lastOrNull { matchesMedia(category, q, it.text, emptyList()) }
                        val text = (match ?: chat.messages.lastOrNull())?.text.orEmpty()
                        if ((category == "All" && chat.title.contains(q, true)) || match != null)
                            chats.add(ChatPreview(chat.title, "Google Messages · " + ReactionText.preview(text),
                            chat.updated) { preview(chat.key, chat.title) })
                    }
                }
                if (problem.isNotEmpty()) list.addView(notice("Could not read $problem.", "Retry") { load() }, size())
            }
            if (!picking) for (row in rows) {
                val title = title(row)
                if (!matchesMedia(category, q, row.text + " " + row.number, row.parts) &&
                    !(category == "All" && title.contains(q, true))) continue
                val prefix = when (row.type) { 1 -> ""; 5 -> "Failed · "; else -> "You: " }
                val route = if (row.members.isEmpty()) "SMS" else "MMS"
                chats.add(ChatPreview(title, "$route · " + prefix + ReactionText.preview(row.text), row.time, parts = row.parts, peer = if (number(row.number) != null) "tel:" + row.number else null) { openThread(row.number, row) })
            }
            val displayed = mutableSetOf<String>()
            for (chat in chats.sortedByDescending { it.time }) {
                val phone = carrierNumber(chat)
                if (phone != null && q.isEmpty() && category == "All" && !displayed.add(key(phone))) continue
                val time = DateUtils.formatDateTime(this, chat.time, if (DateUtils.isToday(chat.time))
                    DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
                list.addView(chatRow(chat.title, chat.text, time, chat.open), size())
                if (q.isNotEmpty() || category != "All") chat.parts.filter {
                    category == "All" || it.category == category
                }.forEach { attachment(it, list, Gravity.START) }
            }
            if (picking || (category == "All" && q.isNotEmpty())) {
                people.asSequence().filter { it.name.contains(q, true) || it.number.contains(q) }.take(80).forEach { p ->
                    list.addView(chatRow(p.name, p.number, "") { openThread(p.number) }, size())
                }
            }
            if (!allowed(Manifest.permission.READ_SMS)) {
                list.addView(notice("Allow SMS access to see texts on this phone.", "Settings") { settings() }, size())
            }
            if (list.childCount == 0) {
                list.addView(caption(when {
                    picking -> "Enter a phone number"
                    loading -> "Loading messages…"
                    q.isNotEmpty() || category != "All" -> "No matches"
                    else -> "No messages on this phone yet."
                }), size())
                if (!picking && !loading && q.isEmpty() && category == "All") {
                    list.addView(button("Refresh messages") { load() }, size())
                    if (rcs != null) list.addView(button(if (rcs.linked) "RCS chats" else "Set up RCS") { setupRcs() }, size())
                    list.addView(button("Settings") { chatSettings() }, size())
                }
            }
            if (!picking && rows.size == limit) list.addView(button("Older chats") { limit += 100; load() }, size())
        }
        search.doAfterTextChanged {
            query = it.toString()
            limit = 100
            loading = allowed(Manifest.permission.READ_SMS)
            main.removeCallbacks(searchUpdate)
            renderRows?.invoke(threads)
            if (!picking) main.postDelayed(searchUpdate, 200)
        }
        search.setText(query)
        renderRows?.invoke(threads)
    }

    private fun thread(raw: String): Unit = with(host) {
        val address = number(raw)
        val selected = selectedRow
        val title = selected?.let { title(it) } ?: name(raw)
        val mms = selected?.takeIf { it.members.isNotEmpty() }
        val direct = rcs?.linked == true && address != null && address.count { it.isDigit() } >= 7
        val useRcs = direct && !useSim
        val simRoute = if (mms == null) "SMS" else "MMS"
        val route = if (useRcs) "RCS" else simRoute
        val input = messageField(if (useRcs) "RCS message" else "Text message · $route")
        val actions = when {
            address == null -> emptyArray<View>()
            direct -> arrayOf<View>(icon("More", "Conversation options") {}.apply {
                setOnClickListener { anchor ->
                    val menu = PopupMenu(host, anchor)
                    menu.menu.add("Conversation details").setOnMenuItemClickListener {
                        dialog(android.app.AlertDialog.Builder(host).setTitle(title)
                            .setMessage("$address\n$route").setPositiveButton("Done", null))
                        true
                    }
                    if (allowed(Manifest.permission.READ_SMS)) {
                        menu.menu.add(if (useRcs) "Use $simRoute" else "Use RCS").setOnMenuItemClickListener {
                            if (input.isEnabled) {
                                useSim = !useSim
                                render()
                                renderRows?.invoke(shown)
                            }
                            true
                        }
                    }
                    menu.menu.add("RCS connection").setOnMenuItemClickListener { setupRcs(); true }
                    menu.show()
                }
            })
            else -> arrayOf<View>(icon("More", "Conversation options") {}.apply {
                setOnClickListener { anchor ->
                    val menu = PopupMenu(host, anchor)
                    menu.menu.add("Conversation details").setOnMenuItemClickListener {
                        dialog(android.app.AlertDialog.Builder(host).setTitle(title)
                            .setMessage("$address\n$route").setPositiveButton("Done", null))
                        true
                    }
                    if (rcs != null) menu.menu.add("Set up carrier RCS").setOnMenuItemClickListener {
                        carrier(address)
                        true
                    }
                    menu.menu.add("Settings").setOnMenuItemClickListener { chatSettings(); true }
                    menu.show()
                }
            })
        }
        val header = if (address == null) actions else arrayOf(icon("Calls", "Call $title") { call(address) }, *actions)
        panel.addView(threadBar(title, { back() }, *header), size())
        if (mms != null && mms.members.size > 1)
            panel.addView(caption(mms.members.joinToString(", ") + " · MMS"), size())
        val list = box()
        val scroll = ScrollView(this).apply { isFillViewport = true; list.gravity = Gravity.BOTTOM; addView(list); followLatest() }
        panel.addView(scroll, size(0,1f))
        val status = caption("").apply { visibility = View.GONE }
        panel.addView(status, size())
        var first = true
        var newest = 0L
        renderRows = { rows ->
            val bottom = scroll.scrollY + scroll.height >= list.height - dp(64)
            val old = list.height
            val y = scroll.scrollY
            list.removeAllViews()
            val carrierRows = if (!direct) emptyList() else carrierChats.filter {
                carrierNumber(it)?.let { n -> key(n) == key(raw) } == true
            }.flatMap { it.messages }
            val simRows = rows.asReversed().map {
                Bubble(it.text, it.type != 1, name(it.sender), it.time, when (it.type) { 5 -> "Failed"; 4,6 -> "Sending…"; else -> "" }, parts = it.parts)
            }
            val timeline = (simRows + carrierRows).sortedBy { it.time }
            bubbles(list, timeline.takeLast(limit), title, input, route)
            if (timeline.isEmpty()) list.addView(caption(when {
                problem.isNotEmpty() -> "Could not read $problem. Check app permissions."
                loading -> "Loading messages…"
                else -> "Start the conversation."
            }), size())
            if (rows.size == limit || timeline.size > limit) list.addView(button("Earlier messages") { limit += 100; renderRows?.invoke(shown); load() }, 0, size())
            val last = timeline.lastOrNull()?.time ?: 0L
            if (first || bottom || last > newest) scroll.toEnd()
            else if (rows.size >= limit) scroll.post { scroll.scrollTo(0, y + list.height - old) }
            newest = last
            first = false
        }
        if (address == null && mms == null) {
            status.visibility = View.VISIBLE
            status.text = "This sender cannot receive replies."
            return@with
        }
        input.setOnFocusChangeListener { _, focused -> if (focused) scroll.toEnd() }
        val send = sendButton {}
        send.contentDescription = "Send $route"
        val draftKey = "$route/$raw"
        fun updateSend() {
            send.ready(input.isEnabled && input.text.isNotBlank() && (!useRcs || rcs?.registered == true))
        }
        input.doAfterTextChanged { drafts[draftKey] = it.toString(); updateSend() }
        input.setText(drafts[draftKey].orEmpty())
        if (useRcs) {
            routeUpdate = {
                updateSend()
                if (input.isEnabled) {
                    status.visibility = if (rcs?.registered == true) View.GONE else View.VISIBLE
                    status.text = "RCS offline · Check connection"
                    status.setOnClickListener { setupRcs() }
                }
            }
            routeUpdate?.invoke()
        }
        send.setOnClickListener {
            if (useRcs) {
                val body = input.text.toString()
                if (rcs?.registered != true || address == null || body.isBlank() || !input.isEnabled) return@setOnClickListener
                input.isEnabled = false
                updateSend()
                rcs.sendText(address, body) { accepted ->
                    input.isEnabled = true
                    if (accepted && drafts[draftKey] == body) input.text.clear()
                    if (!accepted) toast("RCS send failed. Your draft is saved.")
                    updateSend()
                }
                return@setOnClickListener
            }
            if (!allowed(Manifest.permission.SEND_SMS)) {
                requestPermissions(arrayOf(Manifest.permission.SEND_SMS), 73)
                toast("After granting permission, tap Send again.")
                return@setOnClickListener
            }
            val text = input.text.toString()
            if (text.isBlank()) return@setOnClickListener
            val sub = SubscriptionManager.getDefaultSmsSubscriptionId()
            if (!SubscriptionManager.isValidSubscriptionId(sub)) {
                dialog(android.app.AlertDialog.Builder(host).setTitle("Choose a SIM for texts")
                    .setMessage("Select a SIM in Android settings, then come back to send your message.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Settings") { _, _ -> open(android.content.Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)) })
                return@setOnClickListener
            }
            send.ready(false)
            input.isEnabled = false
            status.visibility = View.VISIBLE
            status.text = "Sending $route…"
            worker.execute {
                val sent = runCatching {
                    if (mms != null) {
                        MmsText.send(host, mms.id, mms.members, text, sub)
                    } else if (SimRole.held(host)) {
                        val args = JSONObject().put("tag", UUID.randomUUID().toString()).put("subId", sub)
                            .put("number", address).put("text", text)
                        check(!JSONObject(SimSms.call(host, "sendText", args.toString())).has("error"))
                    } else {
                        val manager = SimSms.smsManager(host, sub)
                        val parts = manager.divideMessage(text)
                        manager.sendMultipartTextMessage(address, null, parts, null, null)
                    }
                }.isSuccess
                runOnUiThread {
                    input.isEnabled = true
                    if (sent) {
                        if (drafts[draftKey] == text) drafts.remove(draftKey)
                        input.text.clear()
                        status.visibility = View.GONE
                        if (visible) load()
                    } else {
                        status.text = "Could not send $route"
                        send.ready(true)
                    }
                }
            }
        }
        panel.addView(composer(input,send), size())
    }
}
