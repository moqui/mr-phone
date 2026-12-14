package org.moqui.mobile

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.text.InputType
import android.text.format.DateFormat
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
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
    private var currentContact: String? = null
    private var initialized = false

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var foreground = false
    private var lastMessages: String? = null
    private val update = Runnable { if (active && foreground) refreshState() }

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
        host.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        render()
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

    override fun resume() {
        foreground = true
        if (active) refreshState()
    }

    override fun pause() { foreground = false; main.removeCallbacks(update) }

    override fun leave() {
        pause()
        active = false
        currentContact = null
        host.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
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
        val op = tm?.simOperator.orEmpty()
        if (op.length >= 5) op.substring(0, 3) to op.substring(3) else "" to ""
    } catch (_: Throwable) {
        "" to ""
    }

    private fun render(): Unit = with(host) {
        panel.removeAllViews()
        listView = null
        lastMessages = null
        scrollView = null
        val top = box(false)
        val contact = currentContact
        if (contact != null) {
            top.addView(button("Back") { back() })
            top.addView(label(contact, 20).apply { maxLines = 1 }, flex())
            top.addView(button("Refresh") { refreshState() })
        } else {
            top.addView(icon("Back", "Back to chats") { host.onBackPressedDispatcher.onBackPressed() })
            top.addView(label("RCS", 22), flex())
            if (store.configured) {
                top.addView(button("New") { newChatDialog() })
                top.addView(button("Refresh") { refreshState() })
                top.addView(button("Reset") { resetDialog() })
            }
        }
        panel.addView(top, size().apply { bottomMargin = dp(8) })

        if (!store.configured) {
            statusView = label("Carrier setup is experimental", 14, muted)
            panel.addView(statusView, size())
            welcome(
                panel,
                "Chats",
                "Connect your carrier",
                "Only use this if your carrier supports independent RCS clients. Registration may affect your current RCS app. No SMS fallback or verified end-to-end encryption.",
                primary("Configure RCS") { autoConfigDialog() },
                button("Enter verification code") { otpDialog() }
            )
            return@with
        }

        val sv = label("Checking RCS status…", 13, muted)
        statusView = sv
        panel.addView(sv, size())

        val lv = box()
        listView = lv
        val sc = ScrollView(this).apply { addView(lv) }
        scrollView = sc
        panel.addView(sc, size(0, 1f))

        if (contact != null) {
            val composer = box(false)
            val input = field("RCS message").apply {
                setSingleLine(false)
                maxLines = 4
            }
            var isSending = false
            val send = primary("Send") {
                val text = input.text.toString().trim()
                if (isSending || text.isEmpty()) return@primary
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
            composer.addView(input, flex().apply { rightMargin = dp(6) })
            composer.addView(send)
            panel.addView(composer, size().apply { topMargin = dp(6) })
        }
    }

    private fun refreshState() {
        if (worker.isShutdown) return
        worker.execute {
            try {
                updateNetwork()
                val st = JSONObject(RcsNative.nativeStatus())
                val msgs = JSONArray(RcsNative.nativeMessagesJson())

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
                    if (!active || !foreground) return@runOnUiThread
                    main.removeCallbacks(update)
                    if (store.configured || st.optString("config_status") !in listOf("", "error")) main.postDelayed(update, 2500)
                    if (store.configured && listView == null) {
                        render()
                    }
                    val state = st.optString("state", "idle")
                    val cfg = st.optString("config_status", "")
                    val err = st.optString("last_error", "")
                    statusView?.text = buildString {
                        append("GSMA RCS · ")
                        append(state)
                        if (cfg.isNotBlank()) append(" ($cfg)")
                        if (err.isNotBlank()) append(" · $err")
                    }
                    if (cfg == "otp_required") statusView?.text = "Enter the code from your carrier."
                    if (cfg == "error") statusView?.text = "Carrier setup failed. Check SIM details or contact your carrier."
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
                lv.addView(label("No RCS messages yet. Tap New to start a chat.", 15, muted), size())
                return@with
            }
            for ((peer, last) in grouped.entries.reversed()) {
                val row = box(false).apply {
                    setPadding(dp(4), dp(12), dp(4), dp(12))
                    isFocusable = true
                    setOnClickListener {
                        currentContact = peer
                        render()
                        refreshState()
                    }
                }
                row.addView(avatar(peer), LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(6) })
                val copy = box()
                copy.addView(label(peer, 17).apply { setSingleLine(); typeface = Typeface.DEFAULT_BOLD }, size())
                copy.addView(label(last.optString("text"), 15, muted).apply { maxLines = 2 }, size())
                row.addView(copy, flex())
                lv.addView(row, size())
            }
        } else {
            for (i in 0 until msgs.length()) {
                val m = msgs.getJSONObject(i)
                if (m.optString("contact") != contact) continue
                val mine = m.optBoolean("mine")
                val align = if (mine) Gravity.END else Gravity.START
                val bubble = box().apply {
                    background = pill(if (mine) selected else soft, 20)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    addView(label(m.optString("text"), 16).apply { maxWidth = (resources.displayMetrics.widthPixels * .72f).toInt() })
                    val meta = buildString {
                        val t = m.optLong("time", 0L)
                        if (t > 0) append(DateFormat.getTimeFormat(host).format(Date(t)))
                        val s = m.optString("status")
                        if (mine && s.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(s)
                        }
                    }
                    if (meta.isNotBlank()) addView(label(meta, 11, muted))
                }
                lv.addView(bubble, LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = align
                    bottomMargin = dp(8)
                })
            }
            scrollView?.post { scrollView?.fullScroll(View.FOCUS_DOWN) }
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
            addView(mcc, size().apply { bottomMargin = dp(6) })
            addView(mnc, size().apply { bottomMargin = dp(6) })
            addView(msisdn, size().apply { bottomMargin = dp(6) })
            addView(imsi, size().apply { bottomMargin = dp(6) })
            addView(imei, size())
        }
        dialog(
            AlertDialog.Builder(this)
                .setTitle("Carrier RCS setup")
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
                    worker.execute {
                        updateNetwork()
                        RcsNative.nativeInit(rcsDir)
                        RcsNative.nativeStartAutoConfig(
                            defaultSubId(),
                            mccVal,
                            mncVal,
                            subscriber, equipment, number,
                            rcsDir
                        )
                        runOnUiThread {
                            toast("Auto-configuration started")
                            refreshState()
                        }
                    }
                }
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
                }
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
