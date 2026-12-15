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

/** Opt-in listener. Shares the single carrier engine and serial executor with Chats. */
class RcsConnectionService : Service() {
    companion object {
        private const val CHANNEL = "carrier_connection"
        private const val ID = 2702
        private const val STOP = "org.moqui.phone.STOP_RCS_LISTENER"
        private fun prefs(c: Context) = c.getSharedPreferences("rcs-rust-config", 0)
        fun enabled(c: Context) = prefs(c).getBoolean("background", false) && prefs(c).contains("ciphertext")
        fun enable(c: Context): Boolean {
            prefs(c).edit().putBoolean("background", true).apply()
            return runCatching {
                check(enabled(c))
                checkNotNull(c.startForegroundService(Intent(c, RcsConnectionService::class.java)))
                true
            }.getOrElse {
                prefs(c).edit().remove("background").apply()
                false
            }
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
    private var retries = 0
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

    private val retry = Runnable { refresh(true) }
    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(net: Network) {
            if (net != current) {
                val changed = current != null
                current = net
                retries = 0
                refresh(true, changed)
            }
        }
        override fun onLost(net: Network) {
            if (net == current) refresh(false)
        }
    }
    private val events: (Boolean) -> Unit = { incoming ->
        if (incoming && RcsNative.listener == null) notifyIncoming(this)
        refresh(false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || !enabled(this)) {
            disable(this)
            return START_NOT_STICKY
        }
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "RCS connection", NotificationManager.IMPORTANCE_LOW))
        startForeground(ID, notification("Checking connection…"))
        last = ""
        RcsNative.background = events
        if (!observing) {
            observing = runCatching { network.registerDefaultNetworkCallback(networks, main); true }.getOrDefault(false)
        }
        refresh(true)
        return START_STICKY
    }

    private fun refresh(connect: Boolean, switched: Boolean = false) {
        if (closed) return
        RcsNative.io.execute {
            if (closed || !enabled(this)) return@execute
            val status = runCatching {
                val saved = requireNotNull(RcsConfigStore(this).load())
                val sub = SubscriptionManager.getDefaultDataSubscriptionId()
                if (sub < 0 || saved.optInt("sub_id", -1) != sub) {
                    RcsNative.nativeDisconnect()
                    return@runCatching "sim"
                }
                if (network.activeNetwork == null) return@runCatching "offline"
                updateCarrierNetwork(this)
                val root = java.io.File(noBackupFilesDir, "rcs-client").absolutePath
                val state = JSONObject(RcsNative.nativeStatus()).optString("state")
                if (connect && (switched || state in setOf("idle", "disconnected"))) {
                    RcsNative.nativeInit(root)
                    RcsNative.nativeConfigureAndConnect(sub, root, saved.getString("ims_config"), saved.getString("rcs_config"))
                }
                JSONObject(RcsNative.nativeStatus()).optString("state")
            }.getOrDefault("error")
            if (RcsNative.listener == null) runCatching { history.merge(RcsNative.nativeMessagesJson()) }
                .onFailure { android.util.Log.w("RcsHistory", "Could not save background messages") }
            main.post {
                if (closed) return@post
                main.removeCallbacks(retry)
                val message = when (status) {
                    "connected" -> { retries = 0; "Connected to your carrier" }
                    "offline" -> "Waiting for a network"
                    "sim" -> "Data SIM changed. Open Chats to check setup."
                    "disconnected" -> {
                        val delay = registrationRetry(retries)
                        if (delay == null) "Disconnected. Open Chats to retry." else {
                            retries++
                            main.postDelayed(retry, delay)
                            "Disconnected. Reconnecting…"
                        }
                    }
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
        main.removeCallbacks(retry)
        if (observing) runCatching { network.unregisterNetworkCallback(networks) }
        if (RcsNative.background === events) RcsNative.background = null
        RcsNative.io.execute {
            history.close()
            if (RcsNative.listener == null && RcsNative.background == null) RcsNative.nativeDisconnect()
        }
        super.onDestroy()
    }
}
