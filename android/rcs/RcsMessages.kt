package org.moqui.mobile

import android.app.AlertDialog
import android.content.Context
import android.app.role.RoleManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import org.moqui.simsms.SimRole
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
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal fun carrierKey(alias: String): SecretKey {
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

/** Encrypted local store for GSMA carrier RCS provisioning documents (IMS + RCS XML). */
internal class RcsConfigStore(host: Context) {
    private val prefs = host.getSharedPreferences("rcs-rust-config", 0)
    private val alias = "mr-phone-rcs-rust"

    val configured: Boolean get() = prefs.contains("ciphertext")

    private fun key() = carrierKey(alias)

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

internal fun notifyIncoming(host: Context) {
    if (Build.VERSION.SDK_INT >= 33 && host.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
        != android.content.pm.PackageManager.PERMISSION_GRANTED) return
    val manager = host.getSystemService(android.app.NotificationManager::class.java) ?: return
    if (!manager.areNotificationsEnabled()) return
    val channel = "carrier_rcs"
    manager.createNotificationChannel(android.app.NotificationChannel(channel, "RCS messages",
        android.app.NotificationManager.IMPORTANCE_HIGH))
    val intent = android.content.Intent(host, PhoneHomeActivity::class.java)
        .setAction("org.moqui.phone.SHOW_CHATS")
        .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val pending = android.app.PendingIntent.getActivity(host, 2701, intent,
        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
    val alert = android.app.Notification.Builder(host, channel)
        .setSmallIcon(android.R.drawable.sym_action_chat)
        .setContentTitle("New RCS message")
        .setContentText("Open Chats to read it")
        .setContentIntent(pending)
        .setAutoCancel(true)
        .setVisibility(android.app.Notification.VISIBILITY_PRIVATE)
        .setCategory(android.app.Notification.CATEGORY_MESSAGE)
        .build()
    runCatching { manager.notify(channel, 2701, alert) }
}


internal fun updateCarrierNetwork(host: Context) {
    val cm = host.getSystemService(android.net.ConnectivityManager::class.java)
    val net = cm?.activeNetwork
    val caps = cm?.getNetworkCapabilities(net)
    val cellular = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true
    val dns = cm?.getLinkProperties(net)?.dnsServers.orEmpty().mapNotNull { it.hostAddress }.joinToString(" ")
    RcsNative.nativeNetwork(cellular, dns)
}


/**
 * Native GSMA RCS client backed by Apache-2.0 `rust-rcs-client` via JNI (`libmr_phone_rcs.so`).
 * Compiled into MR Phone only when built with the `rcs` framework flag (`--rcs`).
 */
@androidx.annotation.Keep
class RcsMessages(private val host: PhoneHomeActivity) : RcsInbox {
    private val events: (Boolean) -> Unit = { incoming ->
        if (!closed) {
            if (incoming) {
                worker.execute {
                    val alert = runCatching {
                        history.merge(RcsNative.nativeMessagesJson())
                        history.claimIncoming()
                    }.getOrDefault(true)
                    if (alert) main.post { if (!foreground) notifyIncoming(host) }
                }
            }
            refreshState()
        }
    }

    private val store = RcsConfigStore(host)
    private val history = RcsHistory(host)
    private var storageWarning = false
    override var registered = false
        private set
    private fun snapshot(): JSONArray {
        val live = RcsNative.nativeMessagesJson()
        return try {
            history.merge(live)
        } catch (_: Exception) {
            if (!storageWarning) host.runOnUiThread { host.toast("Could not save RCS history on this phone.") }
            storageWarning = true
            JSONArray(live)
        }
    }
    private val worker get() = RcsNative.io
    @Volatile private var closed = false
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
    @Volatile private var initialized = false
    private var pendingSub = -1
    private var pendingNumber = ""
    private var provisioningSub = -1
    private var setupFailure: SetupIssue? = null
    private var phase = SetupPhase.IDLE
    private var codeDialog: AlertDialog? = null
    private var reviewedFailure = false
    private var busy = false
    override val setupNotice: String?
        get() = when {
            linked -> null
            phase == SetupPhase.CODE -> "Enter the code from your carrier"
            phase == SetupPhase.VERIFYING -> "Checking your RCS code…"
            busy -> "Setting up RCS…"
            setupFailure != null && !reviewedFailure -> "RCS setup needs attention"
            else -> null
        }
    private var usedNumber = false
    private var requestedPeer: String? = null
    private var refreshSend: ((Boolean) -> Unit)? = null
    private val role = host.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val requested = pendingSub
        val number = pendingNumber
        pendingNumber = ""
        pendingSub = -1
        if (active && requested >= 0) {
            if (requested != defaultSubId()) host.toast("Your data SIM changed. Start setup again.")
            else if (SimRole.held(host)) connectSim(number)
            else host.toast("Default app unchanged. Carrier setup stopped.")
        }
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var foreground = false
    private var lastMessages: String? = null
    private var publish: ((List<ChatPreview>) -> Unit)? = null
    private val recovery = RegistrationRecovery()
    private val retryRegistration = Runnable {
        val timeout = recovery.expired()
        if (!closed && foreground && store.configured && RcsNative.background == null) {
            initialized = false
            connect(timeout)
        }
    }
    private fun cancelRecovery() {
        main.removeCallbacks(retryRegistration)
        recovery.reset()
    }
    private val connectivity by lazy { host.getSystemService(android.net.ConnectivityManager::class.java) }
    private var observingNetwork = false
    private var currentNetwork: android.net.Network? = null
    private var lostNetwork = false
    private val networkEvents = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onLost(network: android.net.Network) {
            if (!foreground || network != currentNetwork) return
            lostNetwork = true
            currentNetwork = null
            registered = false
            refreshSend?.invoke(false)
            refreshState()
        }
        override fun onAvailable(network: android.net.Network) {
            if (!foreground || network == currentNetwork) return
            val switched = lostNetwork || currentNetwork != null
            currentNetwork = network
            lostNetwork = false
            if (switched && store.configured && RcsNative.background == null) reconnect()
            else refreshState()
        }
    }

    // The portable Rust TLS client reads PEM roots from its private certs directory.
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
    private fun connect(force: Boolean = false) {
        if (!runCatching { RcsNative.nativeAvailable() }.getOrDefault(false)) {
            registered = false
            statusView?.text = "RCS is unavailable on this device."
            refreshSend?.invoke(false)
            return
        }
        if (RcsConnectionService.enabled(host) && RcsNative.background == null) RcsConnectionService.restore(host)
        if (!observingNetwork && connectivity != null) {
            observingNetwork = runCatching {
                requireNotNull(connectivity).registerDefaultNetworkCallback(networkEvents, main)
                true
            }.getOrDefault(false)
        }
        RcsNative.listener = events
        host.getSystemService(android.app.NotificationManager::class.java)?.cancel("carrier_rcs", 2701)
        if (!initialized) {
            initialized = true
            worker.execute {
                try {
                    prepareCarrierRoots(rcsDir)
                    updateCarrierNetwork(host)
                    RcsNative.nativeInit(rcsDir)
                    val saved = store.load()
                    if (saved != null) {
                        val sub = defaultSubId()
                        if (sub < 0 || sub != saved.optInt("sub_id", -1)) {
                            initialized = false
                            host.runOnUiThread {
                                registered = false
                                refreshSend?.invoke(false)
                                if (active) statusView?.apply {
                                    visibility = View.VISIBLE
                                    text = "Select the original data SIM or reset RCS in RCS options."
                                }
                            }
                            return@execute
                        }
                        val ims = saved.optString("ims_config")
                        val rcs = saved.optString("rcs_config")
                        val state = JSONObject(RcsNative.nativeStatus()).optString("state")
                        if (ims.isNotBlank() && rcs.isNotBlank() && (force || state !in listOf("connecting", "authenticated", "connected"))) {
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
                    initialized = false
                    host.runOnUiThread {
                        if (active) statusView?.apply {
                            visibility = View.VISIBLE
                            text = "RCS could not start. Tap to retry."
                            setOnClickListener { connect() }
                        }
                    }
                }
            }
        } else {
            refreshState()
        }
    }

    override fun compose(number: String) {
        if (!active) return
        if (!linked) { requestedPeer = number; render(); return }
        requestedPeer = null
        val normalized = android.telephony.PhoneNumberUtils.formatNumberToE164(number, org.moqui.simsms.SimSms.countryOf(host, null).uppercase()) ?: number
        currentContact = if (number.startsWith("tel:") || number.startsWith("sip:")) number else "tel:$normalized"
        render()
        refreshState()
    }

    override fun resume() {
        foreground = true
        if (active) connect()
    }

    private val expireSend = Runnable { if (!closed && foreground) refreshState() }

    override fun pause() {
        main.removeCallbacks(expireSend)
        foreground = false
        cancelRecovery()
        if (observingNetwork) runCatching { connectivity?.unregisterNetworkCallback(networkEvents) }
        observingNetwork = false
    }

    override fun leave() {
        if (active && setupFailure != null) reviewedFailure = true
        codeDialog?.dismiss()
        pause()
        active = false
        requestedPeer = null
        currentContact = null
    }

    override fun close() {
        leave()
        if (runCatching { RcsNative.listener === events }.getOrDefault(false)) {
            RcsNative.listener = null
            worker.execute {
                runCatching { snapshot() }
                if (RcsNative.listener == null && RcsNative.background == null && !RcsConnectionService.enabled(host)) runCatching { RcsNative.nativeDisconnect() }
            }
        }
        // The host can close before the optional carrier library loads.
        try {
            worker.execute { history.close() }
        } catch (_: LinkageError) {
            history.close()
        }
        closed = true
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

    private var listenerButton: android.widget.Button? = null
    private fun listenerLabel() = if (RcsConnectionService.enabled(host)) "Stop background connection" else "Receive in background"

    private fun toggleListener() = with(host) {
        if (RcsConnectionService.enabled(this)) RcsConnectionService.disable(this)
        else if (!registered) toast("Connect to your carrier first.")
        else if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) alertPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else startListener()
        listenerButton?.text = listenerLabel()
        refreshState()
    }

    private fun options(anchor: View) = with(host) {
        val menu = PopupMenu(this, anchor)
        if (packageManager.resolveService(android.content.Intent(this, RcsConnectionService::class.java), 0) != null) {
            menu.menu.add(listenerLabel()).setOnMenuItemClickListener {
                toggleListener()
                true
            }
        }
        menu.menu.add("Reconnect").setOnMenuItemClickListener { reconnect(); true }
        menu.menu.add("Refresh").setOnMenuItemClickListener { refreshState(); true }
        menu.menu.add("Reset carrier RCS").setOnMenuItemClickListener { resetDialog(); true }
        menu.menu.add("IMS Single-Reg Probe").setOnMenuItemClickListener {
            SipDelegateProbe.showDialog(host) { store.load()?.optString("rcs_config") }
            true
        }
        IssueReport.add(host, menu)
        menu.show()
    }

    private val alertPermission = host.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && registered) startListener() else host.toast("Allow notifications to receive RCS alerts.")
    }

    private fun startListener() {
        if (!RcsConnectionService.notificationsAllowed(host)) {
            host.toast("Enable RCS message notifications in Android settings.")
            host.open(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, host.packageName))
        } else if (RcsConnectionService.enable(host)) {
            host.toast("Background messages enabled. Reconnects after unlock.")
        } else host.toast("Android could not start the RCS connection.")
    }

    private fun reconnect() {
        refreshSend?.invoke(false)
        statusView?.text = "Reconnecting…"
        cancelRecovery()
        initialized = false
        connect(true)
    }

    private fun backToChats() {
        val number = requestedPeer
        host.onBackPressedDispatcher.onBackPressed()
        if (number != null && number.matches(Regex("[+]?[0-9]{3,15}"))) host.textNumber(number)
    }

    private fun networkHint(): String = runCatching {
        val cm = requireNotNull(host.getSystemService(android.net.ConnectivityManager::class.java))
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> "Android reports no active network."
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) ->
                "A VPN is active. The setup service may not recognize your mobile connection."
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ->
                "Wi-Fi is active. Try again on your SIM’s mobile data."
            else -> ""
        }
    }.getOrDefault("")

    private fun setupOptions(anchor: View): Unit = with(host) {
        val menu = PopupMenu(host, anchor)
        menu.menu.add("Mobile network settings").setOnMenuItemClickListener {
            open(android.content.Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS))
            true
        }
        menu.menu.add("Default messaging app").setOnMenuItemClickListener {
            SimRole.settings(host)
            true
        }
        if (!busy) {
            menu.menu.add("Try automatic setup").setOnMenuItemClickListener { connectSim(); true }
            menu.menu.add("Advanced settings").setOnMenuItemClickListener { autoConfigDialog(); true }
        }
        IssueReport.add(host, menu)
        menu.show()
    }

    private fun numberDialog(): Unit = with(host) {
        val sub = defaultSubId()
        val input = field("Your mobile number").apply { inputType = InputType.TYPE_CLASS_PHONE }
        val sheet = dialog(AlertDialog.Builder(host).setTitle("Confirm your number")
            .setMessage("Use the number for your mobile data SIM. MR Phone sends it with the SIM ID to your carrier for RCS setup.")
            .setView(input).setNegativeButton("Cancel", null).setPositiveButton("Try again", null))
        sheet.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (sub != defaultSubId()) {
                sheet.dismiss()
                toast("Data SIM changed. Start again.")
                return@setOnClickListener
            }
            val typed = input.text.toString().trim()
            val number = runCatching {
                val country = host.getSystemService(TelephonyManager::class.java)?.createForSubscriptionId(sub)?.simCountryIso.orEmpty()
                android.telephony.PhoneNumberUtils.formatNumberToE164(typed, country.uppercase())
            }.getOrNull() ?: typed
            if (!number.matches(Regex("[+][1-9][0-9]{6,14}"))) {
                input.error = "Include + and your country code"
                return@setOnClickListener
            }
            sheet.dismiss()
            connectSim(number)
        }
    }

    private fun render(): Unit = with(host) {
        refreshSend = null
        panel.removeAllViews()
        listView = null
        lastMessages = null
        scrollView = null
        val contact = currentContact
        if (contact != null) {
            panel.addView(threadBar(displayName(contact), { back() }, icon("Refresh", "Refresh") { refreshState() }, reportMenu()), size())
        } else {
            val lead = icon("Back", "Back to chats") { host.onBackPressedDispatcher.onBackPressed() }
            if (store.configured) {
                val more = icon("More", "RCS options") {}.apply { setOnClickListener { options(it) } }
                panel.addView(topBar("Carrier RCS", icon("Plus", "New RCS chat") { newChatDialog() }, more, lead = lead), size())
            } else panel.addView(topBar("RCS", icon("More", "RCS settings") {}.apply {
                setOnClickListener { setupOptions(it) }
            }, lead = lead), size())
        }

        if (!store.configured) {
            statusView = caption("").apply { visibility = View.GONE }
            panel.addView(statusView, size())
            val issue = setupFailure
            val note = "SMS and MMS still work without RCS. Nothing will be sent automatically."
            when {
                phase == SetupPhase.CODE -> welcome(panel, "Chats", "Check your texts",
                    "Your carrier requested a verification code for this SIM. Enter only the code for this setup.",
                    primary("Enter code") { otpDialog() }, button("Back to chats") { backToChats() })
                busy -> welcome(panel, "Chats", if (phase == SetupPhase.VERIFYING) "Checking your code…" else "Connecting…", "Checking the mobile data SIM with your carrier.",
                    primary("Back to chats") { backToChats() }, note = "Setup can continue while you use Chats.")
                issue != null -> {
                    val offer = issue.offerNumber && !usedNumber
                    val detail = if (issue == SetupIssue.REFUSED && usedNumber)
                        "The setup server refused registration even with your phone number (HTTPS 403). Ask your carrier whether this line supports independent RCS apps."
                        else if (issue == SetupIssue.NUMBER && usedNumber)
                            "The server couldn’t confirm your number. Check the mobile data SIM."
                        else issue.description
                    val hint = if (issue in setOf(SetupIssue.PROFILE, SetupIssue.DISABLED, SetupIssue.NO_INDEPENDENT_IMS, SetupIssue.NO_IMS_APP, SetupIssue.NO_IMS_ACCOUNT, SetupIssue.NO_IMS_REF, SetupIssue.NO_IMS)) "" else networkHint()
                    welcome(panel, "Chats", "RCS isn’t connected", listOf(detail, hint).filter { it.isNotEmpty() }.joinToString("\n\n"),
                        primary(if (requestedPeer != null) "Return to conversation" else "Back to chats") { backToChats() },
                        if (offer) button("Try with my number") { numberDialog() }
                        else if (issue in setOf(SetupIssue.EXPIRED, SetupIssue.TIMEOUT, SetupIssue.NO_DOCUMENT, SetupIssue.NO_IMS, SetupIssue.NO_INDEPENDENT_IMS, SetupIssue.NO_IMS_APP, SetupIssue.NO_IMS_ACCOUNT, SetupIssue.NO_IMS_REF, SetupIssue.NO_RCS))
                            button("Try again") { if (usedNumber) numberDialog() else connectSim() }
                        else button("Mobile network settings") { open(android.content.Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)) },
                        "Use More to retry setup or choose your default messaging app.")
                }
                else -> welcome(panel, "Chats", "Set up RCS",
                    "MR Phone will send your mobile data SIM’s ID to your carrier. This can affect RCS in another app.",
                    primary("Connect automatically") { connectSim() },
                    button("Back to chats") { backToChats() }, note)
            }
            return@with
        }

        val sv = caption("Checking RCS status…")
        statusView = sv
        panel.addView(sv, size())
        listenerButton = null
        if (contact == null && store.configured &&
            packageManager.resolveService(android.content.Intent(this, RcsConnectionService::class.java), 0) != null) {
            listenerButton = button(listenerLabel()) { toggleListener() }
            panel.addView(listenerButton, size())
        }

        val lv = box().apply {
            gravity = if (contact == null) Gravity.TOP else Gravity.BOTTOM
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        listView = lv
        val sc = ScrollView(this).apply { isFillViewport = true; addView(lv); if (contact != null) followLatest() }
        scrollView = sc
        panel.addView(sc, size(0, 1f))

        if (contact != null) {
            val input = messageField("RCS message")
            input.setOnFocusChangeListener { _, focused -> if (focused) sc.toEnd() }
            replyField = input
            val send = sendButton {}
            var registered = false
            var isSending = false
            fun updateSend() = send.ready(registered && !isSending && input.text.isNotBlank())
            refreshSend = { registered = it; updateSend() }
            input.doAfterTextChanged { updateSend() }
            updateSend()
            send.setOnClickListener {
                val text = input.text.toString().trim()
                if (!registered || isSending || text.isEmpty()) return@setOnClickListener
                isSending = true
                updateSend()
                worker.execute {
                    val res = runCatching {
                        submit(contact, text)
                    }.getOrElse { JSONObject().put("error", "Check your data SIM and reconnect RCS.") }
                    runOnUiThread {
                        isSending = false
                        updateSend()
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

    /** A network handoff or a changed SIM invalidates an earlier UI readiness check. */
    private fun submit(address: String, text: String): JSONObject {
        val sub = defaultSubId()
        check(sub >= 0 && store.load()?.optInt("sub_id", -1) == sub)
        check(connectivity?.activeNetwork != null && JSONObject(RcsNative.nativeStatus()).optString("state") == "connected")
        val response = JSONObject(RcsNative.nativeSendMessage(address, text))
        if (response.optBoolean("ok")) {
            // Local storage failure cannot turn an accepted send into a retry.
            runCatching { snapshot() }.onFailure { main.post { host.toast("Message submitted. Could not save a local copy.") } }
        }
        return response
    }

    override fun sendText(number: String, text: String, result: (Boolean) -> Unit) {
        worker.execute {
            val ok = runCatching {
                val address = android.telephony.PhoneNumberUtils.formatNumberToE164(number,
                    org.moqui.simsms.SimSms.countryOf(host, null).uppercase()) ?: number
                check(address.matches(Regex("[+]?[0-9]{7,15}")))
                submit("tel:$address", text).optBoolean("ok")
            }.getOrDefault(false)
            host.runOnUiThread { result(ok) }
            refreshState()
        }
    }

    private fun failSetup(issue: SetupIssue) {
        cancelRecovery()
        registered = false
        busy = false
        setupFailure = issue
        phase = SetupPhase.ERROR
        codeDialog?.dismiss()
        if (active && foreground) render() else publish?.invoke(emptyList())
    }

    private fun refreshState() {
        if (closed) return
        worker.execute {
            try {
                val msgs = snapshot()
                val deadline = history.pendingDelayMs()
                updateCarrierNetwork(host)
                val st = JSONObject(RcsNative.nativeStatus())
                val sameSim = !store.configured || (defaultSubId() >= 0 && store.load()?.optInt("sub_id", -1) == defaultSubId())
                if (!sameSim && st.optString("state") !in listOf("idle", "disconnected")) RcsNative.nativeDisconnect()
                val peers = (0 until msgs.length()).map { msgs.getJSONObject(it).optString("contact") }.distinct()
                val index = peers.associateWith { contactNames[it] ?: lookup(it) }

                val ims = st.optString("ims_config")
                val rcs = st.optString("rcs_config")
                if (st.optString("config_status") == "configured" && ims.isNotBlank() && rcs.isNotBlank() && !store.configured) {
                    val sub = provisioningSub
                    if (sub < 0 || sub != defaultSubId()) {
                        RcsNative.nativeDisconnect()
                        host.runOnUiThread { failSetup(SetupIssue.SIM) }
                        return@execute
                    }
                    val saved = JSONObject()
                        .put("sub_id", sub)
                        .put("ims_config", ims)
                        .put("rcs_config", rcs)
                    store.save(saved)
                    RcsNative.nativeConfigureAndConnect(sub, rcsDir, ims, rcs)
                }

                host.runOnUiThread {
                    if (closed || (!active && publish == null) || !foreground) return@runOnUiThread
                    main.removeCallbacks(expireSend)
                    deadline?.let { main.postDelayed(expireSend, it) }
                    listenerButton?.text = listenerLabel()
                    contactNames = index
                    val online = connectivity?.activeNetwork != null
                    val stateNow = st.optString("state")
                    registered = sameSim && online && stateNow == "connected" && st.optString("config_status") != "error"
                    if (store.configured && sameSim && online && RcsNative.background == null && st.optString("config_status") != "error") {
                        val step = recovery.observe(stateNow)
                        if (step.cancel) main.removeCallbacks(retryRegistration)
                        step.delayMs?.let { main.postDelayed(retryRegistration, it) }
                    } else cancelRecovery()
                    val next = setupPhase(store.configured, st.optString("config_status"))
                    if (next != SetupPhase.IDLE && phase != next) {
                        phase = next
                        busy = next in setOf(SetupPhase.CONNECTING, SetupPhase.CODE, SetupPhase.VERIFYING)
                        setupFailure = if (next == SetupPhase.ERROR) setupIssue(st.optString("last_error")) else null
                        if (next != SetupPhase.CODE) codeDialog?.dismiss()
                        if (active && !store.configured) render()
                    }
                    if (!active) {
                        val snapshot = phase.name + registered.toString() + msgs.toString()
                        if (snapshot != lastMessages) {
                            lastMessages = snapshot
                            val latest = (0 until msgs.length()).map { msgs.getJSONObject(it) }.groupBy { it.optString("contact") }
                            publish?.invoke(latest.map { (peer, history) ->
                                val row = history.maxBy { it.optLong("time") }
                                ChatPreview(displayName(peer), "RCS · " + row.optString("text"), row.optLong("time"), history.map { it.optString("text") },
                                    peer = peer, messages = history.map { item ->
                                        Bubble(item.optString("text"), item.optBoolean("mine"), displayName(peer),
                                            item.optLong("time"), item.optString("status"))
                                    }) { openPeer(peer) }
                            })
                        }
                        return@runOnUiThread
                    }
                    if (!store.configured && phase == SetupPhase.ERROR) return@runOnUiThread
                    if (store.configured && requestedPeer != null) {
                        compose(requestedPeer!!)
                        return@runOnUiThread
                    }
                    if (store.configured && listView == null) {
                        render()
                    }
                    val state = st.optString("state", "idle")
                    val cfg = st.optString("config_status", "")
                    refreshSend?.invoke(registered)
                    val message = when {
                        !sameSim -> "Data SIM changed. Select the original SIM and tap to reconnect."
                        !store.configured -> ""
                        !online -> "Waiting for a network"
                        cfg == "error" -> setupIssue(st.optString("last_error")).description
                        state == "connected" -> when {
                            !RcsConnectionService.enabled(host) -> "Connected · Receive while Chats is open"
                            !RcsConnectionService.notificationsAllowed(host) -> "Connected · Notifications off"
                            RcsNative.background == null -> "Connected · Background reception paused"
                            else -> "Connected · Background alerts on"
                        }
                        state == "disconnected" -> "RCS disconnected. Tap to reconnect."
                        else -> "Connecting… Tap to retry."
                    }
                    statusView?.apply {
                        visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
                        text = message
                        setOnClickListener(when {
                            store.configured && !registered -> View.OnClickListener { reconnect() }
                            else -> null
                        })
                    }
                    val snapshot = msgs.toString()
                    if (snapshot != lastMessages) {
                        lastMessages = snapshot
                        renderList(msgs)
                    }
                }
            } catch (e: Throwable) {
                host.runOnUiThread {
                    if (busy && !store.configured) {
                        failSetup(SetupIssue.UNKNOWN)
                    } else if (active) {
                        refreshSend?.invoke(false)
                        statusView?.apply {
                            visibility = View.VISIBLE
                            text = "Could not check RCS. Tap to retry."
                            setOnClickListener { reconnect() }
                        }
                    }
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
                val preview = ReactionText.preview(last.optString("text")).let { if (last.optBoolean("mine")) "You: $it" else it }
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

        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun connectSim(number: String = "") {
        if (busy) return
        val sub = defaultSubId()
        if (!SubscriptionManager.isValidSubscriptionId(sub)) {
            host.toast("Select a SIM for mobile data in Android settings first.")
            return
        }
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
            if (Build.VERSION.SDK_INT >= 29 && !SimRole.held(host)) {
                val roles = host.getSystemService(RoleManager::class.java)
                if (roles?.isRoleAvailable(RoleManager.ROLE_SMS) == true) {
                    host.dialog(AlertDialog.Builder(host).setTitle("Try carrier RCS with MR Phone?")
                        .setMessage("Android needs a default texting app to read this SIM ID. Switching can turn off Google Messages RCS. Your carrier may still decline registration. Keep Google Messages if you rely on it.")
                        .setNegativeButton("Keep current app", null)
                        .setPositiveButton("Choose default") { _, _ ->
                            pendingSub = sub
                            pendingNumber = number
                            runCatching { role.launch(roles.createRequestRoleIntent(RoleManager.ROLE_SMS)) }
                                .onFailure { pendingSub = -1; pendingNumber = ""; host.toast("Could not open Android’s texting app settings.") }
                        })
                    return
                }
            }
            host.dialog(AlertDialog.Builder(host).setTitle("RCS isn’t available here")
                .setMessage("This phone couldn’t share the SIM details needed for RCS. You can keep texting by SMS or use your existing messaging app.")
                .setPositiveButton("Back to chats") { _, _ -> host.onBackPressedDispatcher.onBackPressed() }
                .setNegativeButton("Stay here", null))
            return
        }
        provision(sub, sim.first.take(3).toInt(), sim.first.drop(3).toInt(), sim.second, "", number)
    }

    private fun provision(sub: Int, mcc: Int, mnc: Int, subscriber: String, equipment: String, number: String) {
        if (busy || store.configured) return
        busy = true
        phase = SetupPhase.CONNECTING
        reviewedFailure = false
        setupFailure = null
        usedNumber = number.isNotEmpty()
        render()
        worker.execute {
            try {
                check(sub == defaultSubId())
                provisioningSub = sub
                updateCarrierNetwork(host)
                RcsNative.nativeInit(rcsDir)
                val started = JSONObject(RcsNative.nativeStartAutoConfig(sub, mcc, mnc, subscriber, equipment, number, rcsDir))
                if (started.optString("config_status") == "error") {
                    host.runOnUiThread { failSetup(setupIssue(started.optString("last_error"))) }
                } else refreshState()
            } catch (_: Exception) {
                host.runOnUiThread { failSetup(if (sub == defaultSubId()) SetupIssue.NETWORK else SetupIssue.SIM) }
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
                }
        )
    }

    private fun otpDialog(): Unit = with(host) {
        if (phase != SetupPhase.CODE || codeDialog != null) return@with
        val input = field("Verification code").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        val prompt = dialog(AlertDialog.Builder(this).setTitle("Enter carrier code")
            .setView(input).setNegativeButton("Cancel", null).setPositiveButton("Verify", null))
        codeDialog = prompt
        prompt.setOnDismissListener { codeDialog = null }
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val code = input.text.toString().trim()
            if (!validCarrierCode(code)) {
                input.error = "Enter the digits from your carrier"
                return@setOnClickListener
            }
            prompt.dismiss()
            if (phase != SetupPhase.CODE) return@setOnClickListener
            worker.execute {
                if (provisioningSub != defaultSubId() || provisioningSub < 0) {
                    RcsNative.nativeDisconnect()
                    runOnUiThread { failSetup(SetupIssue.SIM) }
                } else {
                    RcsNative.nativeInputOtp(code)
                    refreshState()
                }
            }
        }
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
                .setMessage("Removes carrier settings. Encrypted history stays on this phone and reappears after setup.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset") { _, _ ->
                    currentContact = null
                    RcsConnectionService.disable(host)
                    pause()
                    worker.execute {
                        RcsNative.nativeDisconnect()
                        store.clear()
                        registered = false
                        File(rcsDir).listFiles()?.filter { it.isFile }?.forEach { it.delete() }
                        runOnUiThread {
                            phase = SetupPhase.IDLE
                            busy = false
                            setupFailure = null
                            initialized = false
                            if (active) { render(); resume() }
                        }
                    }
                }
        )
    }
}

internal fun prepareCarrierRoots(rcsDir: String) {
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
