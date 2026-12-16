package org.moqui.mobile

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.telephony.SubscriptionManager
import org.json.JSONObject

/** The encrypted profile is available only after unlock. Never enroll from a broadcast. */
class RcsRestoreReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (context.getSystemService(android.os.UserManager::class.java)?.isUserUnlocked != true) return
        RcsConnectionService.restore(context)
    }
}

/** Opt-in listener. Shares the single carrier engine and serial executor with Chats. */
class RcsConnectionService : Service() {
    companion object {
        private const val CHANNEL = "carrier_connection"
        private const val ID = 2702
        private const val STOP = "org.moqui.phone.STOP_RCS_LISTENER"
        private fun prefs(c: Context) = c.getSharedPreferences("rcs-rust-config", 0)
        fun enabled(c: Context) = prefs(c).getBoolean("background", false) && prefs(c).contains("ciphertext")
        fun enable(c: Context): Boolean {
            if (!prefs(c).contains("ciphertext") || !notificationsAllowed(c)) return false
            val wasEnabled = enabled(c)
            prefs(c).edit().putBoolean("background", true).apply()
            if (restore(c)) return true
            if (!wasEnabled) prefs(c).edit().remove("background").apply()
            return false
        }
        fun notificationsAllowed(c: Context): Boolean {
            val manager = c.getSystemService(NotificationManager::class.java) ?: return false
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel("carrier_rcs")?.importance != NotificationManager.IMPORTANCE_NONE
        }
        fun restore(c: Context): Boolean {
            if (!enabled(c) || !notificationsAllowed(c)) return false
            return runCatching {
                c.startForegroundService(Intent(c, RcsConnectionService::class.java)) != null
            }.getOrDefault(false)
        }
        fun disable(c: Context) {
            prefs(c).edit().remove("background").apply()
            c.stopService(Intent(c, RcsConnectionService::class.java))
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val history by lazy { RcsHistory(applicationContext) }
    private val manager by lazy { getSystemService(NotificationManager::class.java)!! }
    private val network by lazy { getSystemService(ConnectivityManager::class.java)!! }
    private var observing = false
    private val recovery = RegistrationRecovery()
    private var revision = 0L
    private var registeredForSim = false
    private var last = ""
    private var current: Network? = null
    @Volatile private var closed = false

    private fun notification(message: String): Notification {
        val open = PendingIntent.getActivity(this, ID, Intent(this, PhoneHomeActivity::class.java)
            .setAction("org.moqui.phone.SHOW_CHATS").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, ID, Intent(this, RcsConnectionService::class.java)
            .setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle("RCS messages").setContentText(message).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false)
            .addAction(Notification.Action.Builder(null, "Stop background connection", stop).build()).build()
    }

    private val retry = Runnable { refresh(true, recovery.expired()) }
    private fun resetRecovery() {
        main.removeCallbacks(retry)
        recovery.reset()
    }
    private val subscriptions by lazy { getSystemService(SubscriptionManager::class.java) }
    private val simChanges = object : SubscriptionManager.OnSubscriptionsChangedListener() {
        private var lastSub = SubscriptionManager.getDefaultDataSubscriptionId()
        override fun onSubscriptionsChanged() {
            val dataSim = SubscriptionManager.getDefaultDataSubscriptionId()
            if (lastSub == dataSim || closed) return
            lastSub = dataSim
            resetRecovery()
            refresh(true)
        }
    }
    private var lost = false
    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(net: Network) {
            if (net == current && !lost) return
            val changed = lost || current != null
            current = net
            lost = false
            resetRecovery()
            refresh(true, changed)
        }
        override fun onLost(net: Network) {
            if (net != current) return
            current = null
            lost = true
            resetRecovery()
            refresh(false)
        }
    }
    private val events: (Boolean) -> Unit = { incoming ->
        if (incoming && RcsNative.listener == null) {
            RcsNative.io.execute {
                val alert = runCatching {
                    history.merge(RcsNative.nativeMessagesJson())
                    history.claimIncoming()
                }.getOrDefault(true)
                if (alert) main.post { if (!closed && enabled(this)) notifyIncoming(this) }
            }
        }
        refresh(false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || !enabled(this)) {
            disable(this)
            return START_NOT_STICKY
        }
        if (!notificationsAllowed(this)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "RCS connection", NotificationManager.IMPORTANCE_LOW))
        if (runCatching { startForeground(ID, notification("Checking connection…")) }.isFailure) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        last = ""
        if (runCatching { RcsNative.background = events }.isFailure) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!registeredForSim) {
            registeredForSim = runCatching {
                val sm = requireNotNull(subscriptions)
                if (android.os.Build.VERSION.SDK_INT >= 30) sm.addOnSubscriptionsChangedListener(mainExecutor, simChanges)
                else {
                    @Suppress("DEPRECATION")
                    sm.addOnSubscriptionsChangedListener(simChanges)
                }
                true
            }.getOrDefault(false)
        }
        if (!observing) {
            observing = runCatching { network.registerDefaultNetworkCallback(networks, main); true }.getOrDefault(false)
        }
        refresh(true)
        return START_STICKY
    }

    private fun refresh(connect: Boolean, switched: Boolean = false) {
        if (closed) return
        val ticket = ++revision
        RcsNative.io.execute {
            if (closed || !enabled(this)) return@execute
            val status = runCatching {
                val saved = requireNotNull(RcsConfigStore(this).load())
                val sub = SubscriptionManager.getDefaultDataSubscriptionId()
                if (sub < 0) {
                    if (JSONObject(RcsNative.nativeStatus()).optString("state") !in listOf("", "idle", "disconnected")) {
                        runCatching { history.merge(RcsNative.nativeMessagesJson()) }
                        RcsNative.nativeDisconnect()
                    }
                    return@runCatching "waitingSim"
                }
                if (saved.optInt("sub_id", -1) != sub) {
                    runCatching { history.merge(RcsNative.nativeMessagesJson()) }
                    RcsNative.nativeDisconnect()
                    return@runCatching "sim"
                }
                if (network.activeNetwork == null) return@runCatching if (observing) "offline" else "disconnected"
                updateCarrierNetwork(this)
                val root = java.io.File(noBackupFilesDir, "rcs-client").absolutePath
                val state = JSONObject(RcsNative.nativeStatus()).optString("state")
                if (connect && (switched || state in setOf("", "idle", "disconnected"))) {
                    if (closed || !enabled(this) || sub != SubscriptionManager.getDefaultDataSubscriptionId()) return@execute
                    if (!java.io.File(root, "certs/roots.pem").isFile) prepareCarrierRoots(root)
                    RcsNative.nativeInit(root)
                    RcsNative.nativeConfigureAndConnect(sub, root, saved.getString("ims_config"), saved.getString("rcs_config"))
                }
                val result = JSONObject(RcsNative.nativeStatus())
                if (result.optString("config_status") == "error") "error" else result.optString("state")
            }.getOrDefault("error")
            if (RcsNative.listener == null) runCatching { history.merge(RcsNative.nativeMessagesJson()) }
                .onFailure { android.util.Log.w("RcsHistory", "Could not save background messages") }
            main.post {
                if (closed || ticket != revision || !enabled(this)) return@post
                val step = recovery.observe(status)
                if (step.cancel) main.removeCallbacks(retry)
                step.delayMs?.let { main.postDelayed(retry, it) }
                val message = when (status) {
                    "connected" -> "Connected to your carrier"
                    "offline" -> "Waiting for a network"
                    "waitingSim" -> "Waiting for your data SIM"
                    "sim" -> "Data SIM changed. Open Chats to check setup."
                    "disconnected", "idle" -> "Disconnected. Reconnecting…"
                    "connecting", "authenticated" -> "Connecting to your carrier…"
                    else -> "Open Chats to check RCS setup"
                }
                if (message != last) {
                    last = message
                    manager.notify(ID, notification(message))
                }
                if (status == "sim") disable(this)
            }
        }
    }

    override fun onBind(intent: Intent?) = null
    override fun onDestroy() {
        closed = true
        resetRecovery()
        if (registeredForSim) runCatching { subscriptions?.removeOnSubscriptionsChangedListener(simChanges) }
        if (observing) runCatching { network.unregisterNetworkCallback(networks) }
        if (runCatching { RcsNative.background }.isFailure) { super.onDestroy(); return }
        if (RcsNative.background === events) RcsNative.background = null
        RcsNative.io.execute {
            history.close()
            if (RcsNative.listener == null && RcsNative.background == null) RcsNative.nativeDisconnect()
        }
        super.onDestroy()
    }
}
