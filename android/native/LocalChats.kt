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
                           val members: List<String> = emptyList(), val sender: String = number, val parts: List<ChatPart> = emptyList(), val verified: Boolean = true, val record: String = "", val unread: Boolean = false)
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
    private var forwardText: String? = null
    fun forward(text: String) {
        if (!allowed(Manifest.permission.READ_SMS) && rcs?.linked != true) return
        forwardText = text
        peer = null
        picking = true
        render()
        load()
    }
    private val voice = VoiceNote(host)
    private val microphone = host.registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        host.toast(if (granted) "Tap the voice button to record" else "Allow microphone access to record a voice message")
    }
    private var pickingFor: String? = null
    private var attached: Pair<String, MmsFile>? = null
    private val pickFile = host.registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        val target = pickingFor
        pickingFor = null
        if (uri != null && target != null) mediaWorker.execute {
            val result = runCatching { MmsFile.read(host, uri) }
            main.post {
                if (peer == target && !host.isDestroyed) {
                    result.onSuccess {
                        attached = target to it
                        render()
                        renderRows?.invoke(shown)
                    }.onFailure { host.toast("Cannot attach this file. Choose a readable file under 2 MB.") }
                }
            }
        }
    }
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
        if (!raw.matches(phoneCharacters)) return null
        return PhoneNumberUtils.stripSeparators(raw).takeIf { it.matches(Regex("[+]?[0-9]{3,15}")) }
    }
    private val country by lazy { runCatching { SimSms.countryOf(host, null).uppercase() }.getOrDefault("") }
    private val normalized = mutableMapOf<String,String>()
    private val phoneCharacters = Regex("[+0-9 ().-]+")
    private fun key(raw: String): String {
        val clean = number(raw) ?: return raw
        return synchronized(normalized) {
            normalized.getOrPut(clean) { PhoneNumberUtils.formatNumberToE164(clean, country) ?: clean }
        }
    }
    private fun name(raw: String) = if (hiddenAddress(raw)) "Unknown sender" else names[key(raw)] ?: raw
    private fun recipient(raw: String) = names[key(raw)]?.let { "$it · $raw" } ?: raw
    private fun groupPreference(id: String) = "group-" + java.util.UUID.nameUUIDFromBytes(id.toByteArray())
    private fun groupName(id: String) = host.getPreferences(0).getString(groupPreference(id), null)?.takeIf { it.isNotBlank() }

    private fun groupPicker(initial: List<String> = emptyList()): Unit = with(host) {
        val chosen = initial.associateByTo(linkedMapOf<String, String>(), ::key)
        val input = search("Name or phone number")
        val participants = box()
        val results = box()
        val form = box().apply {
            setPadding(dp(14), 0, dp(14), 0)
            addView(ScrollView(host).apply { addView(participants) }, size(108))
            addView(input, size())
            addView(ScrollView(host).apply { addView(results) }, size(190))
        }
        val dialog = dialog(android.app.AlertDialog.Builder(host)
            .setTitle("New group MMS")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Next", null))
        val next = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
        fun refresh() {
            participants.removeAllViews()
            if (chosen.isEmpty()) participants.addView(caption("Choose at least two people. Everyone can see the recipients."), size())
            chosen.forEach { (id, value) ->
                participants.addView(button("Remove " + recipient(value)) { chosen.remove(id); refresh() }, size())
            }
            next.isEnabled = chosen.size >= 2
            next.text = "Next (${chosen.size})"
            results.removeAllViews()
            val q = input.text.toString().trim()
            val typed = number(q)?.let { listOf(Person("Add number", it)) }.orEmpty()
            val matches = people.filter { it.name.contains(q, true) || it.number.contains(q) }
            (typed + matches).distinctBy { key(it.number) }.asSequence()
                .filter { key(it.number) !in chosen }.take(60).forEach { person ->
                    results.addView(chatRow(person.name, person.number, "+") {
                        chosen[key(person.number)] = person.number
                        input.text.clear()
                        refresh()
                    }, size())
                }
            if (results.childCount == 0) results.addView(caption("Enter a full phone number"), size())
        }
        input.doAfterTextChanged { refresh() }
        refresh()
        next.setOnClickListener {
            if (chosen.size < 2) return@setOnClickListener
            dialog.dismiss()
            val raw = conversationKey(chosen.keys.toList())
            val members = chosen.values.toList()
            val nickname = field("Group name (optional)").apply {
                setSingleLine()
                filters = arrayOf(android.text.InputFilter.LengthFilter(100))
                setText(groupName(raw))
            }
            host.dialog(android.app.AlertDialog.Builder(host).setTitle("Name this group")
                .setMessage("Only you will see this name.")
                .setView(nickname).setNegativeButton("Back") { _, _ -> groupPicker(members) }
                .setPositiveButton("Done") { _, _ ->
                    getPreferences(0).edit().putString(groupPreference(raw), nickname.text.toString().trim()).apply()
                    selectedRow = Row(0, raw, "", 0, 1, members)
                    peer = raw
                    shown = emptyList()
                    picking = false
                    category = "All"
                    query = ""
                    limit = 100
                    render()
                    load()
                })
        }
    }

    private fun groupDetails(group: Row): Unit = with(host) {
        val field = field("Group name on this phone").apply { setText(groupName(group.number)); setSingleLine() }
        val content = box().apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(field, size())
            addView(caption("Changing recipients starts a separate group. Everyone can see all recipients."), size())
            group.members.forEach { value -> addView(label(recipient(value), 15), size()) }
        }
        dialog(android.app.AlertDialog.Builder(host).setTitle("Group details")
            .setView(ScrollView(host).apply { addView(content) })
            .setNeutralButton("Change people") { _, _ -> groupPicker(group.members.filter(::eligibleNumber)) }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                getPreferences(0).edit().putString(groupPreference(group.number), field.text.toString().trim()).apply()
                render()
                renderRows?.invoke(shown)
            })
    }

    private fun title(row: Row) = when {
        hiddenAddress(row.number) -> groupName(row.number) ?: row.sender.takeIf { !hiddenAddress(it) && row.type == 1 }
            ?.let { "Chat with " + name(it) } ?: "Saved conversation"
        row.members.size > 1 -> groupName(row.number) ?: row.members.joinToString(", ") { name(it) }
        else -> name(row.number)
    }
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
        attached = null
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
        voice.cancel()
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
        attached = null
        picking = false
        forwardText = null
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
        forwardText = null
        if (peer == null && !picking && category == "All" && query.isEmpty()) return false
        selectedRow = null
        peer = null
        attached = null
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
        val connected = rcs?.setupNotice != null || rcs?.linked == true || (DeviceMessages.enabled(host) && DeviceMessages.granted(host))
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
                // Ask after the user chooses to display texts.
                welcome(panel, "Chats", "Your conversations", "Read texts from this phone without changing your default messaging app.",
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
        if (rcs != null && (rcs.linked || rcs.setupNotice != null)) rcs.watch({ chats ->
            carrierChats = chats
            if (visible) refreshSetupNotice()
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
            host.contentResolver.registerContentObserver(Telephony.MmsSms.CONTENT_URI, true, observer)
            observing = true
        }
        if (renderRows == null) render()
        load()
    }
    private var rcsStatus: TextView? = null
    private fun chatHeading() = with(host) {
        val actions = mutableListOf<View>()
        if (rcs != null && (rcs.linked || rcs.setupNotice != null)) {
            rcsStatus = button("") { setupRcs() }.apply {
                textSize = 13f
                setPaddingRelative(dp(12), 0, dp(12), 0)
                maxWidth = dp(132)
                maxLines = 2
            }
            actions.add(requireNotNull(rcsStatus))
        } else rcsStatus = null
        actions.add(icon("More", "Chat options") {}.apply { setOnClickListener { options(it) } })
        topBar("Chats", *actions.toTypedArray())
    }
    private var setupBanner: View? = null
    private fun refreshSetupNotice() {
        rcsStatus?.apply {
            text = if (rcs?.registered == true) "RCS online" else "RCS offline"
            contentDescription = "$text. Open RCS settings"
            setTextColor(if (rcs?.registered == true) host.accent else host.muted)
        }
        setupBanner?.let { panel.removeView(it) }
        setupBanner = null
        val notice = rcs?.setupNotice ?: return
        if (picking || panel.childCount == 0) return
        setupBanner = host.notice(notice, "Open") { setupRcs() }
        panel.addView(setupBanner, 1, host.size())
    }
    private fun render() {
        routeUpdate = null
        panel.removeAllViews()
        val target = peer
        rcsStatus = null
        if (target == null) inbox() else thread(target)
        refreshSetupNotice()
    }
    private fun multimedia(target: String?, count: Int, term: String, ticket: Int, filter: String): List<Row> {
        val out = mutableListOf<Row>()
        val history = PhoneHistory(host, ::key)
        val seen = mutableSetOf<String>()
        val stars = host.getSharedPreferences("stars", 0)
        val wanted = target?.let { key(it) }
        val exact = target?.removePrefix("unknown:thread:")?.takeIf { target.startsWith("unknown:thread:") }?.toLongOrNull()
        host.contentResolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id","thread_id","msg_box","date","m_type","read"),
            "msg_box IN (1,2,4,5,6)" + if (exact == null) "" else " AND thread_id = ?",
            exact?.let { arrayOf(it.toString()) }, "date DESC, _id DESC")?.use { c ->
            while (ticket == generation && out.size < count && c.moveToNext()) {
                val message = c.getLong(0)
                val id = c.getLong(1)
                val box = c.getInt(2)
                val kind = c.getInt(4)
                if (kind in listOf(129,131,133,134,135,136)) continue
                val record = "m:$message:${c.getLong(3)}"
                if (filter == "Starred" && !stars.contains(record)) continue
                val info = history.people(id, message, box == 1, wanted?.startsWith("group:") == true)
                val raw = if (info.members.size == 1 && !hiddenAddress(info.members.single())) info.members.single()
                    else historyKey(id, record, info.members.map(::key))
                val identity = key(raw)
                if (wanted != null && identity != wanted && id != exact) continue
                if (target == null && filter == "All" && term.isBlank() && !seen.add(identity)) continue
                val data = runCatching { history.parts(message) }.getOrNull()
                val parts = data?.files.orEmpty()
                val body = data?.text.orEmpty().ifBlank { parts.firstOrNull()?.description ?:
                    if (kind == 130) "MMS awaiting download" else "Message content unavailable" }
                if (!matchesMedia(if (filter == "Starred") "All" else filter, term, body + " " + raw, parts) &&
                    !(filter == "All" && raw.startsWith("group:") && groupName(raw)?.contains(term, true) == true)) continue
                val sender = info.sender.ifBlank { info.members.singleOrNull() ?: "Unknown sender" }
                val date = c.getLong(3)
                out.add(Row(id, raw, body, if (date < 100000000000L) date * 1000 else date,
                    box, info.members.filterNot(::hiddenAddress), sender, parts, info.verified && !hiddenAddress(raw), record, box == 1 && c.getInt(5) == 0))
            }
        } ?: error("MMS provider unavailable")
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
        val firstPage = target == null && !searching && threads.isEmpty() && !picking
        var sms: List<Row>? = null
        var media: List<Row>? = null
        var smsComplete = false
        val failures = mutableListOf<String>()
        fun display() {
            if (!visible || generation != ticket) return
            loading = !smsComplete || media == null
            problem = failures.joinToString(" and ")
            // Keep the slower source visible during a refresh of the same conversation.
            val texts = sms ?: if (target != null) shown.filter { it.record.startsWith("s:") } else emptyList()
            val files = media ?: if (target != null) shown.filter { it.record.startsWith("m:") } else emptyList()
            val merged = (texts + files).sortedByDescending { it.time }
            val rows = (if (target == null && !searching) merged.distinctBy { key(it.number) } else merged).take(count)
            if (loading && failures.isEmpty() && (rows.isEmpty() || (target == null && shown.isNotEmpty()))) return
            if (target == null && !searching) threads = rows
            shown = rows
            renderRows?.invoke(shown)
        }
        mediaWorker.execute {
            if (ticket != generation) return@execute
            val result = runCatching { multimedia(target, count, term, ticket, filterKind) }
            main.post {
                media = result.getOrElse { failures.add("MMS"); emptyList() }
                display()
            }
        }
        worker.execute {
            if (ticket != generation) return@execute
            val result = runCatching {
                val rows = mutableListOf<Row>()
                if (filterKind !in listOf("Links", "All", "Starred")) return@runCatching rows
                val stars = host.getSharedPreferences("stars", 0)
                val seen = mutableSetOf<String>()
                if (target?.startsWith("group:") == true) return@runCatching rows
                val exact = target?.takeIf { it.startsWith("unknown:thread:") }?.substringAfterLast(':')?.toLongOrNull()
                val wanted = target?.let { key(it) }
                host.contentResolver.query(Telephony.Sms.CONTENT_URI,
                    arrayOf("thread_id", "address", "body", "date", "type", "_id", "read"),
                    "type IN (1,2,4,5,6)" + if (exact == null) "" else " AND thread_id = ?",
                    exact?.let { arrayOf(it.toString()) }, "date DESC, _id DESC")?.use { c ->
                    while (ticket == generation && rows.size < count && c.moveToNext()) {
                        val record = "s:${c.getLong(5)}:${c.getLong(3)}"
                        if (filterKind == "Starred" && !stars.contains(record)) continue
                        val raw = historyKey(c.getLong(0), record, listOf(providerAddress(c.getString(1).orEmpty())))
                        if (wanted != null && key(raw) != wanted && c.getLong(0) != exact) continue
                        if (term.isNotEmpty() && !raw.contains(term) && !c.getString(2).orEmpty().contains(term, true)) continue
                        if (filterKind == "Links" && !matchesMedia("Links", "", c.getString(2).orEmpty(), emptyList())) continue
                        if (target == null && !searching && !seen.add(key(raw))) continue
                        rows.add(Row(c.getLong(0), raw, c.getString(2).orEmpty(), c.getLong(3), c.getInt(4), verified = !hiddenAddress(raw), record = record, unread = c.getInt(4) == 1 && c.getInt(6) == 0))
                        if (firstPage && rows.size == 12) {
                            val first = rows.toList()
                            main.post { sms = first; display() }
                        }
                    }
                } ?: error("SMS provider unavailable")
                rows
            }
            main.post {
                smsComplete = true
                sms = result.getOrElse { failures.add("SMS"); emptyList() }
                display()
            }
            if (ticket != generation) return@execute
            val contacts = runCatching { readPeople() }.getOrDefault(emptyList())
            val index = contacts.associate { key(it.number) to it.name }
            main.post {
                if (!visible || generation != ticket) return@post
                val selected = selectedRow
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
        if (picking) panel.addView(topBar(if (forwardText == null) "New chat" else "Forward to", reportMenu(), lead = icon("Back", "Back to chats") { back() }), size())
        else panel.addView(chatHeading(), size())
        panel.addView(search, size())
        if (picking && allowed(Manifest.permission.READ_SMS)) panel.addView(button("Create group") { groupPicker() }, size())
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
                for (choice in searchKinds + "Starred") chips.addView(chip(choice, choice == category) {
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
            AttemptEmitter.onConversationOpened()
            selectedRow = row ?: threads.firstOrNull { it.verified && key(it.number) == key(raw) }
            peer = raw
            useSim = false
            loading = allowed(Manifest.permission.READ_SMS)
            problem = ""
            shown = listOfNotNull(row)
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
                if (problem.isNotEmpty()) list.addView(notice("Could not read $problem.", "Retry") { AttemptEmitter.onMessageRetry(); load() }, size())
            }
            if (!picking) for (row in rows) {
                val title = title(row)
                if (!matchesMedia(if (category == "Starred") "All" else category, q, row.text + " " + row.number, row.parts) &&
                    !(category == "All" && title.contains(q, true))) continue
                val prefix = when (row.type) { 1 -> ""; 5 -> "Failed · "; else -> "You: " }
                val route = if (row.record.startsWith("s:")) "SMS" else "MMS"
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
            if (!picking && (q.isNotEmpty() || category != "All")) {
                AttemptEmitter.onConversationSearchResults(chats.size)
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
            if (!picking && query.isNotBlank()) AttemptEmitter.onConversationSearchStart()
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
        val mms = selected?.takeIf { it.members.size > 1 && !hiddenAddress(raw) }
        val direct = rcs?.linked == true && address != null && address.count { it.isDigit() } >= 7
        val useRcs = direct && !useSim
        val file = attached?.takeIf { it.first == raw && !useRcs }?.second
        val simRoute = if (mms == null && file == null) "SMS" else "MMS"
        val route = if (useRcs) "RCS" else simRoute
        val input = messageField(if (useRcs) "RCS message" else "Text message · $route")
        val searchBar = box(false).apply { visibility = View.GONE }
        val find = search("Find in conversation")
        var starredOnly = false
        fun filterConversation(stars: Boolean) {
            starredOnly = stars
            find.hint = if (stars) "Search starred messages" else "Find in conversation"
            find.text.clear()
            searchBar.visibility = View.VISIBLE
            renderRows?.invoke(shown)
            if (!stars) find.requestFocus()
        }
        fun searchActions(menu: PopupMenu) {
            menu.menu.add("Search").setOnMenuItemClickListener { filterConversation(false); true }
            menu.menu.add("Starred").setOnMenuItemClickListener { filterConversation(true); true }
        }
        val actions = when {
            mms != null -> arrayOf<View>(icon("More", "Conversation options") {}.apply {
                setOnClickListener { anchor ->
                    val menu = PopupMenu(host, anchor)
                    menu.menu.add("Group details").setOnMenuItemClickListener { groupDetails(mms); true }
                    searchActions(menu)
                    IssueReport.add(host, menu)
                    menu.show()
                }
            })
            address == null -> arrayOf<View>(reportMenu())
            direct -> arrayOf<View>(icon("More", "Conversation options") {}.apply {
                setOnClickListener { anchor ->
                    val menu = PopupMenu(host, anchor)
                    searchActions(menu)
                    menu.menu.add("Add people").setOnMenuItemClickListener { groupPicker(listOf(address)); true }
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
                    IssueReport.add(host, menu)
                    menu.show()
                }
            })
            else -> arrayOf<View>(icon("More", "Conversation options") {}.apply {
                setOnClickListener { anchor ->
                    val menu = PopupMenu(host, anchor)
                    searchActions(menu)
                    menu.menu.add("Add people").setOnMenuItemClickListener { groupPicker(listOf(address)); true }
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
                    IssueReport.add(host, menu)
                    menu.show()
                }
            })
        }
        val header = if (address == null) actions else arrayOf(icon("Calls", "Call $title") { call(address) }, *actions)
        panel.addView(threadBar(title, { back() }, *header), size())
        searchBar.addView(find, flex())
        searchBar.addView(icon("Back", "Close search") {
            searchBar.visibility = View.GONE
            starredOnly = false
            find.text.clear()
            renderRows?.invoke(shown)
        }, iconSize())
        panel.addView(searchBar, size())
        find.doAfterTextChanged { renderRows?.invoke(shown) }
        if (mms != null && mms.members.size > 1)
            panel.addView(button("${mms.members.size} recipients · Group MMS") { groupDetails(mms) }, size())
        val list = box()
        val scroll = ScrollView(this).apply { isFillViewport = true; list.gravity = Gravity.BOTTOM; addView(list); followLatest() }
        panel.addView(scroll, size(0,1f))
        val status = caption("").apply { visibility = View.GONE }
        panel.addView(status, size())
        val suggestions = box(false).apply { gravity = Gravity.END }
        val strip = HorizontalScrollView(host).apply {
            isFillViewport = true
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(suggestions)
        }
        panel.addView(strip, size())
        val canReply = (address != null || mms != null) && selected?.verified != false
        fun showSuggestions() {
            strip.visibility = if (canReply && input.isEnabled && input.text.isEmpty() && file == null &&
                suggestions.childCount > 0) View.VISIBLE else View.GONE
        }
        val seenKey = "seen-" + UUID.nameUUIDFromBytes(key(raw).toByteArray())
        val seen = getPreferences(0).getLong(seenKey, 0)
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
                Bubble(it.text, it.type != 1, name(it.sender), it.time, when (it.type) { 5 -> "Failed"; 4,6 -> "Sending…"; else -> "" }, parts = it.parts, record = it.record, unread = it.unread && it.time > seen)
            }
            val timeline = (simRows + carrierRows).sortedBy { it.time }
            val filtering = searchBar.visibility == View.VISIBLE
            val matches = if (!filtering) timeline.takeLast(limit) else {
                val stars = getSharedPreferences("stars", 0)
                val term = find.text.toString().trim()
                withReactions(timeline).filter {
                    (!starredOnly || it.record.isNotBlank() && stars.contains(it.record)) &&
                        matchesMedia("All", term, it.text, it.parts)
                }
            }
            bubbles(list, matches, title, if (canReply) input else null, route)
            if (filtering && matches.isEmpty() && timeline.isNotEmpty())
                list.addView(caption("No matches in loaded messages"), size())
            val newestUnread = simRows.lastOrNull { it.unread }?.time
            if (newestUnread != null && newestUnread > getPreferences(0).getLong(seenKey, 0)) {
                getPreferences(0).edit().putLong(seenKey, newestUnread).apply()
            }
            suggestions.removeAllViews()
            for (reply in quickReplies(if (filtering) null else timeline.lastOrNull())) {
                suggestions.addView(chip(reply, false) {
                    if (input.isEnabled && input.text.isEmpty()) {
                        input.setText(reply)
                        input.setSelection(input.length())
                        input.requestFocus()
                    }
                }.apply {
                    minWidth = dp(54)
                    setPadding(dp(12), 0, dp(12), 0)
                    background = ripple(pill(paper).apply { setStroke(dp(1), muted) })
                },
                    LinearLayout.LayoutParams(-2, dp(48)).apply { marginStart = dp(6) })
            }
            showSuggestions()
            if (timeline.isEmpty()) list.addView(caption(when {
                problem.isNotEmpty() -> "Could not read $problem. Check app permissions."
                loading -> "Loading messages…"
                !canReply || selected?.record?.isNotEmpty() == true -> "No message history is available from Android."
                Telephony.Sms.getDefaultSmsPackage(host) != host.packageName -> "No shared messages here. Android can hide failed messages when another app is the default."
                else -> "Start the conversation."
            }), size())
            if (rows.size == limit || timeline.size > limit) list.addView(button("Earlier messages") { limit += 100; renderRows?.invoke(shown); load() }, 0, size())
            val last = timeline.lastOrNull()?.time ?: 0L
            if (first || bottom || last > newest) scroll.toEnd()
            else if (rows.size >= limit) scroll.post { scroll.scrollTo(0, y + list.height - old) }
            newest = last
            first = false
        }
        if ((address == null && mms == null) || selected?.verified == false) {
            status.visibility = View.VISIBLE
            status.text = if (selected?.verified == false) "Choose who to text in a new chat. This history stays separate." else "This sender cannot receive replies."
            if (selected?.verified == false) panel.addView(primary("Choose recipient") {
                peer = null
                selectedRow = null
                shown = emptyList()
                picking = true
                query = ""
                render()
                load()
            }, size())
            return@with
        }
        input.setOnFocusChangeListener { _, focused -> if (focused) scroll.toEnd() }
        val send = sendButton {}
        send.contentDescription = "Send $route"
        val draftKey = if (useRcs) "RCS/$raw" else "SIM/$raw"
        if (file != null && file.mime.startsWith("image/")) {
            val preview = ImageView(host).apply {
                contentDescription = "Preview ${file.name}"
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                visibility = View.GONE
            }
            panel.addView(preview, size(90))
            mediaWorker.execute {
                val bytes = file.data
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                opts.inSampleSize = 1
                while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 420) opts.inSampleSize *= 2
                opts.inJustDecodeBounds = false
                val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                main.post {
                    if (bitmap != null && preview.isAttachedToWindow) {
                        preview.setImageBitmap(bitmap)
                        preview.visibility = View.VISIBLE
                    }
                }
            }
        }
        if (file != null) panel.addView(button("Remove · ${file.name} · ${(file.data.size + 1023) / 1024} KB") {
            if (input.isEnabled) {
                attached = null
                render()
                renderRows?.invoke(shown)
            }
        }, size())
        fun pick(vararg types: String) {
            if (!input.isEnabled) return
            pickingFor = raw
            runCatching { pickFile.launch(arrayOf(*types)) }.onFailure { toast("No file picker available") }
        }
        val photo = icon("Photo", "Attach photo or video by MMS") { pick("image/*", "video/*") }
        val smile = icon("Emoji", "Insert emoji") {
            val choices = listOf("😀", "😂", "🥰", "😍", "😊", "😢", "😮", "😎", "❤️", "👍", "🙏", "🎉", "🔥", "👋", "👏", "💯")
            val grid = android.widget.GridLayout(host).apply { columnCount = 4 }
            val chooser = dialog(android.app.AlertDialog.Builder(host).setView(grid).setNegativeButton("Close", null))
            for (emoji in choices) grid.addView(label(emoji, 24).apply {
                gravity = Gravity.CENTER
                setOnClickListener {
                    if (input.isEnabled) {
                        val a = input.selectionStart.coerceAtLeast(0)
                        val b = input.selectionEnd.coerceAtLeast(0)
                        input.text.replace(minOf(a,b), maxOf(a,b), emoji)
                        input.requestFocus()
                    }
                    chooser.dismiss()
                }
            }, dp(60), dp(54))
        }
        fun voiceMode() = !useRcs && file == null && input.text.isEmpty()
        fun updateSend() {
            val recording = voiceMode()
            photo.visibility = if (recording) View.VISIBLE else View.GONE
            smile.visibility = if (input.length() == 0 || resources.configuration.screenWidthDp >= 360) View.VISIBLE else View.GONE
            send.setImageDrawable(glyphDrawable(if (recording) "Voice" else "Send", onAccent, 22))
            send.contentDescription = if (recording) "Record voice message" else "Send $route"
            send.ready(input.isEnabled && (recording || input.text.isNotBlank() || file != null) && (!useRcs || rcs?.registered == true))
            showSuggestions()
        }
        input.doAfterTextChanged { drafts[draftKey] = it.toString(); updateSend() }
        forwardText?.let { text ->
            drafts[draftKey] = listOfNotNull(drafts[draftKey]?.takeIf { it.isNotBlank() }, text).joinToString("\n")
            forwardText = null
        }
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
        var approved = false
        send.setOnClickListener {
            if (!input.isEnabled) return@setOnClickListener
            if (voiceMode()) {
                if (!allowed(Manifest.permission.RECORD_AUDIO)) microphone.launch(Manifest.permission.RECORD_AUDIO)
                else voice.start { note ->
                    if (peer == raw && visible) {
                        attached = raw to note
                        render()
                        renderRows?.invoke(shown)
                    }
                }
                return@setOnClickListener
            }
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
                AttemptEmitter.onMessageSendImmediateFailure("permission_denied")
                requestPermissions(arrayOf(Manifest.permission.SEND_SMS), 73)
                toast("After granting permission, tap Send again.")
                return@setOnClickListener
            }
            val text = input.text.toString()
            if (text.isBlank() && file == null) return@setOnClickListener
            if (file != null && !approved && mms == null) {
                dialog(android.app.AlertDialog.Builder(host).setTitle("Send MMS?")
                    .setMessage("${file.name} to ${recipient(requireNotNull(address))}\nCarrier charges may apply.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Send") { _, _ -> approved = true; send.performClick() })
                return@setOnClickListener
            }
            if (mms != null && !approved) {
                dialog(android.app.AlertDialog.Builder(host).setTitle("Send group MMS?")
                    .setMessage(mms.members.joinToString("\n") { recipient(it) } +
                        "\n\nAll participants can see each other’s numbers. Carrier charges may apply.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Send") { _, _ -> approved = true; send.performClick() })
                return@setOnClickListener
            }
            approved = false
            val sub = SubscriptionManager.getDefaultSmsSubscriptionId()
            if (!SubscriptionManager.isValidSubscriptionId(sub)) {
                AttemptEmitter.onMessageSendImmediateFailure("no_sim")
                dialog(android.app.AlertDialog.Builder(host).setTitle("Choose a SIM for texts")
                    .setMessage("Select a SIM in Android settings, then come back to send your message.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Settings") { _, _ -> open(android.content.Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)) })
                return@setOnClickListener
            }
            AttemptEmitter.onMessageSendStart()
            send.ready(false)
            input.isEnabled = false
            status.visibility = View.VISIBLE
            status.text = "Sending $route…"
            fun finishSend(failure: Throwable?) {
                if (host.isDestroyed) return
                input.isEnabled = true
                if (failure == null) {
                    AttemptEmitter.onMessageSendSubmitted()
                    if (drafts[draftKey] == text) {
                        drafts.remove(draftKey)
                        input.text.clear()
                    }
                    status.visibility = View.GONE
                    if (file != null && attached?.second === file) {
                        attached = null
                        if (visible && peer == raw) { render(); renderRows?.invoke(shown) }
                    }
                    if (visible) load()
                } else {
                    AttemptEmitter.onMessageSendImmediateFailure("not_sent")
                    val reason = when (failure) {
                        is MmsText.TooLarge -> "MMS too large. Carrier limit: ${failure.limit / 1024} KB."
                        is MmsText.UnknownResult -> "MMS status unknown. Check before sending again."
                        else -> "Could not send $route. Draft kept."
                    }
                    status.text = reason
                    if (!status.isShown) toast(reason)
                    send.ready(true)
                }
            }
            worker.execute {
                val failure = runCatching {
                    if (mms != null || file != null) {
                        MmsText.send(host, mms?.id ?: 0L, mms?.members ?: listOf(requireNotNull(address)), text, sub, file, ::finishSend)
                        return@execute
                    } else if (SimRole.held(host)) {
                        val args = JSONObject().put("tag", UUID.randomUUID().toString()).put("subId", sub)
                            .put("number", address).put("text", text)
                        check(!JSONObject(SimSms.call(host, "sendText", args.toString())).has("error"))
                    } else {
                        val manager = SimSms.smsManager(host, sub)
                        val parts = manager.divideMessage(text)
                        manager.sendMultipartTextMessage(address, null, parts, null, null)
                    }
                }.exceptionOrNull()
                runOnUiThread { finishSend(failure) }
            }
        }
        input.background = null
        input.setPadding(dp(if (useRcs) 16 else 0), dp(12), dp(2), dp(12))
        input.hint = if (useRcs) "RCS message" else if (route == "MMS") "MMS" else "Text message"
        input.contentDescription = "Write a $route message"
        val bar = box(false).apply {
            gravity = Gravity.BOTTOM
            background = pill(soft, 26)
            if (!useRcs) addView(icon("Plus", "Add attachment") {
                if (input.isEnabled) dialog(android.app.AlertDialog.Builder(host)
                    .setTitle("Attach by MMS")
                    .setItems(arrayOf("Photos and videos", "GIFs on this phone", "Audio", "Files")) { _, choice ->
                        when (choice) {
                            0 -> pick("image/*", "video/*")
                            1 -> pick("image/gif")
                            2 -> pick("audio/*")
                            else -> pick("*/*")
                        }
                    })
            }, iconSize())
            addView(input, flex())
            addView(smile, iconSize())
            addView(photo, iconSize())
        }
        panel.addView(box(false).apply {
            gravity = Gravity.BOTTOM
            setPadding(0, dp(6), 0, dp(4))
            addView(bar, flex().apply { marginEnd = dp(8) })
            addView(send, iconSize())
        }, size())
        updateSend()
    }
}
