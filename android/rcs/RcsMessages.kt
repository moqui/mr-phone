package org.moqui.mobile

import android.app.AlertDialog
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.text.InputType
import android.text.format.DateFormat
import android.util.Base64
import android.view.Gravity
import android.view.View
import androidx.core.widget.doAfterTextChanged
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.Date
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypted local store for GSMA carrier RCS provisioning documents (IMS + RCS XML). */
private class RcsConfigStore(private val host: PhoneHomeActivity) {
    private val prefs = host.getSharedPreferences("rcs-rust-config", 0)
    private val alias = "mr-phone-rcs-rust"

    val configured: Boolean get() = prefs.contains("ciphertext")

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val saved = store.getKey(alias, null) as? SecretKey
        if (saved != null) return saved
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
        }.generateKey()
    }

    fun save(config: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.doFinal(config.toString().toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString("ciphertext", Base64.encodeToString(bytes, Base64.NO_WRAP))
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    fun load(): JSONObject? {
        if (!configured) return null
        val ct = Base64.decode(prefs.getString("ciphertext", ""), Base64.NO_WRAP)
        val iv = Base64.decode(prefs.getString("iv", ""), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return JSONObject(String(cipher.doFinal(ct), Charsets.UTF_8))
    }

    fun clear() {
        prefs.edit().clear().apply()
        try {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        } catch (_: Throwable) {
        }
    }
}

/**
 * Native GSMA RCS client backed by Apache-2.0 `rust-rcs-client` via JNI (`libmr_phone_rcs.so`).
 * Compiled into MR Phone only when built with the `rcs` framework flag (`--rcs`).
 */
@androidx.annotation.Keep
class RcsMessages(private val host: PhoneHomeActivity) : RcsInbox {
    private val store = RcsConfigStore(host)
    private val worker = Executors.newSingleThreadExecutor()
    private val rcsDir: String by lazy {
        File(host.noBackupFilesDir, "rcs-client").apply { mkdirs() }.absolutePath
    }

    private lateinit var panel: LinearLayout
    private var statusView: TextView? = null
    private var listView: LinearLayout? = null
    private var scrollView: ScrollView? = null

    private var active = false
    private var replyField: android.widget.EditText? = null
    private var contactNames = emptyMap<String, String>()
    private fun displayName(peer: String) = contactNames[peer] ?: peer.removePrefix("tel:")
    private fun lookup(peer: String): String {
        val number = peer.removePrefix("tel:").removePrefix("sip:").substringBefore('@').substringBefore(';')
        if (!number.matches(Regex("[+]?[0-9]{3,15}"))) return peer
        return runCatching {
            val phone = android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI
            host.contentResolver.query(android.net.Uri.withAppendedPath(phone, android.net.Uri.encode(number)),
                arrayOf(android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: number
    }
    private var currentContact: String? = null
    private var initialized = false

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var foreground = false
    private var lastMessages: String? = null
    private var publish: ((List<ChatPreview>) -> Unit)? = null
    private val update = Runnable { if ((active || publish != null) && foreground) refreshState() }

    private fun updateNetwork() {
        val cm = host.getSystemService(android.net.ConnectivityManager::class.java)
        val net = cm?.activeNetwork
        val caps = cm?.getNetworkCapabilities(net)
        val cellular = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val dns = cm?.getLinkProperties(net)?.dnsServers.orEmpty().mapNotNull { it.hostAddress }.joinToString(" ")
        RcsNative.nativeNetwork(cellular, dns)
    }

    // The portable Rust TLS client reads PEM roots from its private certs directory.
    private fun prepareRoots() {
        val ca = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val dir = File(rcsDir, "certs").apply { mkdirs() }
        val tmp = File(dir, "roots.tmp")
        tmp.bufferedWriter().use { out ->
            for (alias in ca.aliases()) {
                if (!alias.startsWith("system:")) continue
                val cert = ca.getCertificate(alias) ?: continue
                out.write("-----BEGIN CERTIFICATE-----\n")
                out.write(Base64.encodeToString(cert.encoded, Base64.NO_WRAP).chunked(64).joinToString("\n"))
                out.write("\n-----END CERTIFICATE-----\n")
            }
        }
        check(tmp.length() > 0 && tmp.renameTo(File(dir, "roots.pem")))
    }

    override val linked: Boolean get() = store.configured

    override fun show(container: LinearLayout) {
        active = true
        foreground = true
        panel = container
        render()
        connect()
    }

    override fun watch(listener: ((List<ChatPreview>) -> Unit)?, open: (String) -> Unit) {
        publish = listener
        if (listener == null) {
            if (!active) pause()
            return
        }
        foreground = true
        lastMessages = null
        openPeer = open
        connect()
    }

    private var openPeer: (String) -> Unit = {}
    private fun connect() {
        if (!initialized) {
            initialized = true
            worker.execute {
                try {
                    prepareRoots()
                    updateNetwork()
                    RcsNative.nativeInit(rcsDir)
                    val saved = store.load()
                    if (saved != null) {
                        val ims = saved.optString("ims_config")
                        val rcs = saved.optString("rcs_config")
                        if (ims.isNotBlank() && rcs.isNotBlank()) {
                            RcsNative.nativeConfigureAndConnect(
                                saved.optInt("sub_id", defaultSubId()),
                                rcsDir,
                                ims,
                                rcs
                            )
                        }
                    }
                    refreshState()
                } catch (e: Throwable) {
                    host.runOnUiThread { statusView?.text = e.message ?: "RCS native init failed" }
                }
            }
        } else {
            refreshState()
        }
    }

    override fun compose(number: String) {
        if (!linked || !active) return
        val normalized = android.telephony.PhoneNumberUtils.formatNumberToE164(number, org.moqui.simsms.SimSms.countryOf(host, null).uppercase()) ?: number
        currentContact = if (number.startsWith("tel:") || number.startsWith("sip:")) number else "tel:$normalized"
        render()
        refreshState()
    }

    override fun resume() {
        foreground = true
        if (active) refreshState()
    }

    override fun pause() { foreground = false; main.removeCallbacks(update) }

    override fun leave() {
        pause()
        active = false
        currentContact = null
    }

    override fun close() {
        leave()
        if (initialized) worker.execute {
            try {
                RcsNative.nativeDisconnect()
            } catch (_: Throwable) {
            }
        }
        worker.shutdown()
    }

    override fun back(): Boolean {
        if (currentContact == null) return false
        currentContact = null
        render()
        refreshState()
        return true
    }

    private fun defaultSubId(): Int = try {
        SubscriptionManager.getDefaultDataSubscriptionId()
    } catch (_: Throwable) {
        -1
    }

    private fun detectMccMnc(): Pair<String, String> = try {
        val tm = host.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val op = tm?.createForSubscriptionId(defaultSubId())?.simOperator.orEmpty()
        if (op.length >= 5) op.substring(0, 3) to op.substring(3) else "" to ""
    } catch (_: Throwable) {
        "" to ""
    }

    private fun options(anchor: View) = with(host) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add("Refresh").setOnMenuItemClickListener { refreshState(); true }
        menu.menu.add("Reset carrier RCS").setOnMenuItemClickListener { resetDialog(); true }
        menu.show()
    }

    private fun render(): Unit = with(host) {
        panel.removeAllViews()
        listView = null
        lastMessages = null
        scrollView = null
        val contact = currentContact
        if (contact != null) {
            panel.addView(threadBar(displayName(contact), { back() }, icon("Refresh", "Refresh") { refreshState() }), size())
        } else {
            val lead = icon("Back", "Back to chats") { host.onBackPressedDispatcher.onBackPressed() }
            if (store.configured) {
                val more = icon("More", "RCS options") {}.apply { setOnClickListener { options(it) } }
                panel.addView(topBar("Carrier RCS", icon("Plus", "New RCS chat") { newChatDialog() }, more, lead = lead), size())
            } else panel.addView(topBar("Carrier RCS", lead = lead), size())
        }

        if (!store.configured) {
            statusView = caption("").apply { visibility = View.GONE }
            panel.addView(statusView, size())
            welcome(panel, "Chats", "RCS chats",
                "Try connecting with your SIM. Your carrier receives your SIM ID. This may affect RCS in your other app.",
                primary("Connect automatically") { connectSim() },
                button("Advanced settings") { autoConfigDialog() },
                "You can keep texting by SMS without setting up RCS.")
            return@with
        }

        val sv = caption("Checking RCS status…")
        statusView = sv
        panel.addView(sv, size())

        val lv = box().apply {
            gravity = if (contact == null) Gravity.TOP else Gravity.BOTTOM
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        listView = lv
        val sc = ScrollView(this).apply { isFillViewport = true; addView(lv) }
        scrollView = sc
        panel.addView(sc, size(0, 1f))

        if (contact != null) {
            val input = messageField("RCS message")
            replyField = input
            val send = sendButton {}
            send.ready(false)
            input.doAfterTextChanged { send.ready(!it.isNullOrBlank()) }
            var isSending = false
            send.setOnClickListener {
                val text = input.text.toString().trim()
                if (isSending || text.isEmpty()) return@setOnClickListener
                isSending = true
                worker.execute {
                    val res = JSONObject(RcsNative.nativeSendMessage(contact, text))
                    runOnUiThread {
                        isSending = false
                        if (res.optBoolean("ok")) {
                            if (input.text.toString().trim() == text) input.text.clear()
                        } else {
                            toast(res.optString("error", "Send failed"))
                        }
                        refreshState()
                    }
                }
            }
            panel.addView(composer(input, send), size())
        }
    }

    private fun refreshState() {
        if (worker.isShutdown) return
        worker.execute {
            try {
                updateNetwork()
                val st = JSONObject(RcsNative.nativeStatus())
                val msgs = JSONArray(RcsNative.nativeMessagesJson())
                val peers = (0 until msgs.length()).map { msgs.getJSONObject(it).optString("contact") }.distinct()
                val index = peers.associateWith { contactNames[it] ?: lookup(it) }

                val ims = st.optString("ims_config")
                val rcs = st.optString("rcs_config")
                if (st.optString("config_status") == "configured" && ims.isNotBlank() && rcs.isNotBlank() && !store.configured) {
                    val saved = JSONObject()
                        .put("sub_id", defaultSubId())
                        .put("ims_config", ims)
                        .put("rcs_config", rcs)
                    store.save(saved)
                    RcsNative.nativeConfigureAndConnect(defaultSubId(), rcsDir, ims, rcs)
                }

                host.runOnUiThread {
                    if ((!active && publish == null) || !foreground) return@runOnUiThread
                    contactNames = index
                    main.removeCallbacks(update)
                    if (store.configured || st.optString("config_status") !in listOf("", "error")) main.postDelayed(update, 2500)
                    if (!active) {
                        val snapshot = msgs.toString()
                        if (snapshot != lastMessages) {
                            lastMessages = snapshot
                            val latest = (0 until msgs.length()).map { msgs.getJSONObject(it) }.groupBy { it.optString("contact") }
                            publish?.invoke(latest.map { (peer, history) ->
                                val row = history.maxBy { it.optLong("time") }
                                ChatPreview(displayName(peer), "RCS · " + row.optString("text"), row.optLong("time"), history.map { it.optString("text") }) { openPeer(peer) }
                            })
                        }
                        return@runOnUiThread
                    }
                    if (store.configured && listView == null) {
                        render()
                    }
                    val state = st.optString("state", "idle")
                    val cfg = st.optString("config_status", "")
                    val message = when {
                        cfg == "otp_required" -> "Tap here to enter the code from your carrier."
                        cfg == "error" -> "Unable to connect. You can still text by SMS."
                        !store.configured && cfg.isBlank() -> ""
                        !store.configured -> "Checking with your carrier…"
                        state == "connected" -> "Connected"
                        state == "disconnected" -> "RCS disconnected"
                        else -> "Connecting…"
                    }
                    statusView?.apply {
                        visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
                        text = message
                        setOnClickListener(if (cfg == "otp_required") View.OnClickListener { otpDialog() } else null)
                    }
                    val snapshot = msgs.toString()
                    if (snapshot != lastMessages) {
                        lastMessages = snapshot
                        renderList(msgs)
                    }
                }
            } catch (e: Throwable) {
                host.runOnUiThread {
                    if (active) statusView?.text = e.message ?: "RCS error"
                }
            }
        }
    }

    private fun renderList(msgs: JSONArray): Unit = with(host) {
        val lv = listView ?: return@with
        lv.removeAllViews()
        val contact = currentContact
        if (contact == null) {
            val grouped = LinkedHashMap<String, JSONObject>()
            for (i in 0 until msgs.length()) {
                val m = msgs.getJSONObject(i)
                grouped[m.optString("contact")] = m
            }
            if (grouped.isEmpty()) {
                lv.gravity = Gravity.CENTER
                lv.addView(empty("No RCS chats yet. Use New RCS chat at the top to start one."), size())
                return@with
            }
            lv.gravity = Gravity.TOP
            for ((peer, last) in grouped.entries.reversed()) {
                val t = last.optLong("time", 0L)
                val time = when {
                    t <= 0 -> ""
                    android.text.format.DateUtils.isToday(t) -> DateFormat.getTimeFormat(host).format(Date(t))
                    else -> DateFormat.getDateFormat(host).format(Date(t))
                }
                val preview = last.optString("text").let { if (last.optBoolean("mine")) "You: $it" else it }
                lv.addView(chatRow(displayName(peer), preview, time) {
                    currentContact = peer
                    render()
                    refreshState()
                }, size())
            }
        } else {
            val items = (0 until msgs.length()).map { msgs.getJSONObject(it) }
                .filter { it.optString("contact") == contact }
                .map { Bubble(it.optString("text"), it.optBoolean("mine"), time = it.optLong("time", 0L), status = it.optString("status")) }
            bubbles(lv, items, displayName(contact), replyField, "RCS text")
            scrollView?.toEnd()
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun connectSim() {
        val sub = defaultSubId()
        val sim = runCatching {
            require(SubscriptionManager.isValidSubscriptionId(sub))
            val tm = host.getSystemService(TelephonyManager::class.java)!!.createForSubscriptionId(sub)
            val operator = tm.simOperator
            require(operator.matches(Regex("[0-9]{5,6}")))
            val subscriber = tm.subscriberId.orEmpty()
            require(subscriber.matches(Regex("[0-9]{6,15}")))
            operator to subscriber
        }.getOrNull()
        if (sim == null) {
            host.dialog(AlertDialog.Builder(host).setTitle("RCS isn’t available here")
                .setMessage("This phone couldn’t share the SIM details needed for RCS. You can keep texting by SMS or use your existing messaging app.")
                .setPositiveButton("Back to chats") { _, _ -> host.onBackPressedDispatcher.onBackPressed() }
                .setNegativeButton("Stay here", null))
            return
        }
        provision(sub, sim.first.take(3).toInt(), sim.first.drop(3).toInt(), sim.second, "", "")
    }

    private fun provision(sub: Int, mcc: Int, mnc: Int, subscriber: String, equipment: String, number: String) {
        worker.execute {
            try {
                check(sub == defaultSubId())
                updateNetwork()
                RcsNative.nativeInit(rcsDir)
                RcsNative.nativeStartAutoConfig(sub, mcc, mnc, subscriber, equipment, number, rcsDir)
                refreshState()
            } catch (_: Exception) {
                host.runOnUiThread { if (active) host.toast("Could not connect to RCS. SMS is still available.") }
            }
        }
    }

    private fun autoConfigDialog(): Unit = with(host) {
        val (defMcc, defMnc) = detectMccMnc()
        val mcc = field("MCC (e.g. 310)").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(defMcc)
        }
        val mnc = field("MNC (e.g. 260)").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(defMnc)
        }
        val msisdn = field("Phone number (MSISDN, optional)").apply {
            inputType = InputType.TYPE_CLASS_PHONE
        }
        val imsi = field("IMSI (from your carrier)").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val imei = field("IMEI (optional)").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val form = box().apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(label("Country code (MCC)", 14), size())
            addView(mcc, size().apply { bottomMargin = dp(6) })
            addView(label("Network code (MNC)", 14), size())
            addView(mnc, size().apply { bottomMargin = dp(6) })
            addView(msisdn, size().apply { bottomMargin = dp(6) })
            addView(imsi, size().apply { bottomMargin = dp(6) })
            addView(imei, size())
        }
        dialog(
            AlertDialog.Builder(this)
                .setTitle("Advanced RCS settings")
                .setView(ScrollView(this).apply { addView(form) })
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Start") { _, _ ->
                    val mccVal = mcc.text.toString().trim().toIntOrNull() ?: 0
                    val mncVal = mnc.text.toString().trim().toIntOrNull() ?: 0
                    val subscriber = imsi.text.toString().trim()
                    val equipment = imei.text.toString().trim()
                    val number = msisdn.text.toString().trim()
                    if (defaultSubId() < 0 || mccVal !in 100..999 || mncVal !in 0..999 ||
                        !mnc.text.toString().trim().matches(Regex("[0-9]{2,3}")) ||
                        !subscriber.matches(Regex("[0-9]{6,15}")) ||
                        (equipment.isNotEmpty() && !equipment.matches(Regex("[0-9]{15}"))) ||
                        (number.isNotEmpty() && !number.matches(Regex("[+]?[0-9]{5,15}")))) {
                        toast("Check your active SIM and carrier details.")
                        return@setPositiveButton
                    }
                    provision(defaultSubId(), mccVal, mncVal, subscriber, equipment, number)
                }, sensitive = true
        )
    }

    private fun otpDialog(): Unit = with(host) {
        val input = field("SMS OTP code").apply { inputType = InputType.TYPE_CLASS_NUMBER }
        dialog(
            AlertDialog.Builder(this)
                .setTitle("Enter carrier OTP")
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Submit") { _, _ ->
                    val code = input.text.toString().trim()
                    if (code.isNotEmpty()) {
                        worker.execute {
                            RcsNative.nativeInputOtp(code)
                            refreshState()
                        }
                    }
                }, sensitive = true
        )
    }

    private fun newChatDialog(): Unit = with(host) {
        val input = field("tel:+15551234567").apply { inputType = InputType.TYPE_CLASS_TEXT }
        dialog(
            AlertDialog.Builder(this)
                .setTitle("New RCS chat")
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open") { _, _ ->
                    val peer = input.text.toString().trim()
                    if (peer.isNotEmpty()) {
                        currentContact = if (peer.startsWith("tel:") || peer.startsWith("sip:")) peer else "tel:$peer"
                        render()
                        refreshState()
                    }
                }
        )
    }

    private fun resetDialog(): Unit = with(host) {
        dialog(
            AlertDialog.Builder(this)
                .setTitle("Disconnect RCS?")
                .setMessage("Clears saved carrier RCS provisioning XML from MR Phone.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset") { _, _ ->
                    currentContact = null
                    pause()
                    worker.execute {
                        RcsNative.nativeDisconnect()
                        store.clear()
                        File(rcsDir).listFiles()?.filter { it.isFile }?.forEach { it.delete() }
                        runOnUiThread { if (active) { render(); resume() } }
                    }
                }
        )
    }
}
