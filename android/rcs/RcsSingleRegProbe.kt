package org.moqui.mobile

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionManager
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Runtime CarrierConfigManager.overrideConfig() manager with broadcast-loop guard,
 * direct-boot persistence, and instant kill switch for IMS Single Registration.
 */
object SingleRegOverride {
    private const val TAG = "MrPhoneSingleReg"
    private const val PREFS = "mr_phone_single_reg_v1"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_UCE_MODE = "uce_mode" // "OPTIONS" or "PRESENCE"

    const val KEY_SINGLE_REG = "ims.ims_single_registration_required_bool"
    const val KEY_PRESENCE_PUBLISH = "ims.enable_presence_publish_bool"
    const val KEY_SIP_OPTIONS = "use_rcs_sip_options_bool"

    enum class UceMode { OPTIONS, PRESENCE }

    private fun prefs(context: Context) =
        context.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun uceMode(context: Context): UceMode =
        if (prefs(context).getString(KEY_UCE_MODE, "OPTIONS") == "PRESENCE") UceMode.PRESENCE else UceMode.OPTIONS

    fun setEnabled(context: Context, enabled: Boolean, mode: UceMode = uceMode(context)) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_UCE_MODE, mode.name)
            .commit()
    }

    /**
     * Applies CarrierConfigManager.overrideConfig(subId, bundle) ONLY when current
     * values differ from the desired values (prevents ACTION_CARRIER_CONFIG_CHANGED loops).
     * Returns a short status message describing whether an override was written.
     */
    fun applyIfNeeded(context: Context, subId: Int): String {
        if (!isEnabled(context)) return "override disabled"
        if (!SubscriptionManager.isValidSubscriptionId(subId)) return "invalid subId=$subId"
        val ccm = context.getSystemService(CarrierConfigManager::class.java)
            ?: return "CarrierConfigManager unavailable"

        val wantOptions = uceMode(context) == UceMode.OPTIONS
        val wantPresence = !wantOptions

        val cur = runCatching { ccm.getConfigForSubId(subId) }.getOrNull()
        val curSingle = cur?.getBoolean(KEY_SINGLE_REG, false) == true
        val curOptions = cur?.getBoolean(KEY_SIP_OPTIONS, false) == true
        val curPresence = cur?.getBoolean(KEY_PRESENCE_PUBLISH, false) == true

        if (curSingle && curOptions == wantOptions && curPresence == wantPresence) {
            return "already active (subId=$subId, uce=${uceMode(context)})"
        }

        val bundle = PersistableBundle().apply {
            putBoolean(KEY_SINGLE_REG, true)
            putBoolean(KEY_SIP_OPTIONS, wantOptions)
            putBoolean(KEY_PRESENCE_PUBLISH, wantPresence)
        }
        return invokeOverrideConfig(ccm, subId, bundle)
    }

    /** Instant kill switch: disables auto-apply and clears the transient carrier override. */
    fun disableAndClear(context: Context, subId: Int): String {
        setEnabled(context, false)
        if (!SubscriptionManager.isValidSubscriptionId(subId)) return "disabled (invalid subId=$subId)"
        val ccm = context.getSystemService(CarrierConfigManager::class.java)
            ?: return "disabled (CarrierConfigManager unavailable)"
        return invokeOverrideConfig(ccm, subId, null)
    }

    private fun invokeOverrideConfig(ccm: CarrierConfigManager, subId: Int, bundle: PersistableBundle?): String {
        return try {
            val m = CarrierConfigManager::class.java.getMethod(
                "overrideConfig",
                Int::class.javaPrimitiveType,
                PersistableBundle::class.java
            )
            m.invoke(ccm, subId, bundle)
            val action = if (bundle == null) "cleared" else "applied"
            Log.i(TAG, "CarrierConfig override $action for subId=$subId")
            "override $action (subId=$subId)"
        } catch (t: Throwable) {
            val root = t.cause ?: t
            Log.e(TAG, "overrideConfig failed: ${root.javaClass.simpleName}: ${root.message}")
            "overrideConfig error: ${root.javaClass.simpleName}: ${root.message}"
        }
    }
}

/**
 * Direct-boot aware receiver that re-applies the transient single-registration override
 * cleanly on cold boot and carrier-config reloads without looping.
 */
@androidx.annotation.Keep
class SingleRegBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_BOOT_COMPLETED &&
            action != CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED
        ) return
        if (!SingleRegOverride.isEnabled(context)) return

        val subId = intent.getIntExtra(
            SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX,
            SubscriptionManager.getDefaultDataSubscriptionId()
        )
        SingleRegOverride.applyIfNeeded(context, subId)
    }
}

/**
 * Phase 0 diagnostic probe for Android IMS Single Registration (SipDelegate + UCE + ACS hand-off).
 * Uses reflection for @SystemApi Telephony/IMS classes so MR Phone builds against standard SDK 37.
 */
object SipDelegateProbe {
    private const val TAG = "MrPhoneImsProbe"
    private val exec = Executors.newSingleThreadExecutor()

    private val CPM_FEATURE_TAGS = setOf(
        "+g.3gpp.icsi-ref=\"urn%3Aurn-7%3A3gpp-service.ims.icsi.oma.cpm.msg\"",
        "+g.3gpp.icsi-ref=\"urn%3Aurn-7%3A3gpp-service.ims.icsi.oma.cpm.largemsg\"",
        "+g.3gpp.icsi-ref=\"urn%3Aurn-7%3A3gpp-service.ims.icsi.oma.cpm.session\"",
        "+g.3gpp.iari-ref=\"urn%3Aurn-7%3A3gpp-application.ims.iari.rcs.fthttp\""
    )

    fun showDialog(host: PhoneHomeActivity, savedAcsXml: () -> String?) {
        val subId = SubscriptionManager.getDefaultDataSubscriptionId()
        val logView = TextView(host).apply {
            textSize = 12f
            setTextColor(host.ink)
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(host.dp(10), host.dp(10), host.dp(10), host.dp(10))
            text = "Ready. subId=$subId, override=${SingleRegOverride.isEnabled(host)} (${SingleRegOverride.uceMode(host)})\n"
        }
        val peerInput = EditText(host).apply {
            hint = "Optional peer E.164 (e.g. +15551234567)"
            setSingleLine()
            setTextColor(host.ink)
            setHintTextColor(host.muted)
        }
        val box = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.dp(14), host.dp(10), host.dp(14), host.dp(4))
            addView(peerInput)
            addView(ScrollView(host).apply {
                addView(logView)
                layoutParams = LinearLayout.LayoutParams(-1, host.dp(280))
            })
        }

        fun append(line: String) {
            Log.i(TAG, line)
            host.runOnUiThread { logView.append(line + "\n") }
        }

        val dlg = AlertDialog.Builder(host)
            .setTitle("IMS Single-Reg Probe (Phase 0)")
            .setView(box)
            .setPositiveButton("Run IMS Probe", null)
            .setNeutralButton(
                if (SingleRegOverride.isEnabled(host)) "Kill Switch (Disable)" else "Enable Override",
                null
            )
            .setNegativeButton("Close", null)
            .create()

        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { btn ->
                val cur = SingleRegOverride.isEnabled(host)
                val msg = if (cur) {
                    SingleRegOverride.disableAndClear(host, subId)
                } else {
                    SingleRegOverride.setEnabled(host, true, SingleRegOverride.UceMode.OPTIONS)
                    SingleRegOverride.applyIfNeeded(host, subId)
                }
                append("Override toggle: $msg")
                (btn as? android.widget.Button)?.text =
                    if (SingleRegOverride.isEnabled(host)) "Kill Switch (Disable)" else "Enable Override"
            }

            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val peer = peerInput.text.toString().trim()
                exec.execute {
                    runProbe(host, subId, savedAcsXml(), peer, ::append)
                }
            }
        }
        dlg.show()
    }

    private fun runProbe(
        context: Context,
        subId: Int,
        acsXml: String?,
        peerE164: String,
        log: (String) -> Unit
    ) {
        log("--- Phase 0 Probe Start (subId=$subId, SDK=${Build.VERSION.SDK_INT}) ---")
        val pm = context.packageManager
        val hasSingleRegFeature = pm.hasSystemFeature("android.hardware.telephony.ims.singlereg")
        log("feature singlereg = $hasSingleRegFeature")

        val perms = listOf(
            "android.permission.PERFORM_IMS_SINGLE_REGISTRATION",
            "android.permission.ACCESS_RCS_USER_CAPABILITY_EXCHANGE",
            "android.permission.MODIFY_PHONE_STATE",
            "android.permission.CONNECTIVITY_USE_RESTRICTED_NETWORKS",
            "android.permission.READ_PRIVILEGED_PHONE_STATE",
            "android.permission.READ_CONTACTS"
        )
        for (p in perms) {
            val granted = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
            log("perm ${p.substringAfterLast('.')} = $granted")
        }

        val ccm = context.getSystemService(CarrierConfigManager::class.java)
        val cfg = runCatching { ccm?.getConfigForSubId(subId) }.getOrNull()
        log("cc single_reg=${cfg?.getBoolean(SingleRegOverride.KEY_SINGLE_REG, false)} " +
            "options=${cfg?.getBoolean(SingleRegOverride.KEY_SIP_OPTIONS, false)} " +
            "presence=${cfg?.getBoolean(SingleRegOverride.KEY_PRESENCE_PUBLISH, false)}")

        // Step 2: Optional ACS ProvisioningManager hand-off if ACS XML is available
        if (!acsXml.isNullOrBlank()) {
            pushAcsProvisioning(subId, acsXml, log)
        } else {
            log("ACS XML: none saved yet (connect carrier RCS first or test SipDelegate directly)")
        }

        // Step 3: Check SipDelegateManager.isSupported() and createSipDelegate()
        try {
            val imsMgr = context.getSystemService(Class.forName("android.telephony.ims.ImsManager"))
            val getSipDelMgr = imsMgr.javaClass.getMethod("getSipDelegateManager", Int::class.javaPrimitiveType)
            val sipDelMgr = getSipDelMgr.invoke(imsMgr, subId)
            val supported = sipDelMgr.javaClass.getMethod("isSupported").invoke(sipDelMgr) as Boolean
            log("SipDelegateManager.isSupported() = $supported")
            if (!supported) {
                log("STOP: SipDelegateManager.isSupported() == false")
                return
            }

            val reqCls = Class.forName("android.telephony.ims.DelegateRequest")
            val req = reqCls.getConstructor(Set::class.java).newInstance(CPM_FEATURE_TAGS)

            val stateCbCls = Class.forName("android.telephony.ims.stub.DelegateConnectionStateCallback")
            val msgCbCls = Class.forName("android.telephony.ims.stub.DelegateConnectionMessageCallback")

            var activeConn: Any? = null
            var activeConfigVersion = -1L
            var localAssocUri: String? = null

            val stateProxy = Proxy.newProxyInstance(context.classLoader, arrayOf(stateCbCls)) { _, method, args ->
                when (method.name) {
                    "onCreated" -> {
                        activeConn = args?.getOrNull(0)
                        log("Delegate.onCreated: conn=$activeConn")
                    }
                    "onFeatureTagStatusChanged" -> {
                        val reg = args?.getOrNull(0)
                        val denied = args?.getOrNull(1)
                        log("Delegate.onFeatureTagStatusChanged: registered=$reg denied=$denied")
                    }
                    "onConfigurationChanged" -> {
                        val sc = args?.getOrNull(0)
                        if (sc != null) {
                            activeConfigVersion = runCatching {
                                sc.javaClass.getMethod("getVersion").invoke(sc) as Long
                            }.getOrDefault(-1L)
                            val localAddr = runCatching { sc.javaClass.getMethod("getLocalAddress").invoke(sc) }.getOrNull()
                            val contactUser = runCatching { sc.javaClass.getMethod("getSipContactUserParameter").invoke(sc) }.getOrNull()
                            val assocUri = runCatching { sc.javaClass.getMethod("getSipAssociatedUriHeader").invoke(sc) }.getOrNull()
                            val serviceRoute = runCatching { sc.javaClass.getMethod("getSipServiceRouteHeader").invoke(sc) }.getOrNull()
                            localAssocUri = assocUri?.toString()
                            log("Delegate.onConfigurationChanged: v=$activeConfigVersion local=$localAddr user=$contactUser assoc=$assocUri route=$serviceRoute")
                        }
                    }
                    "onDestroyed" -> {
                        log("Delegate.onDestroyed: reason=${args?.getOrNull(0)}")
                    }
                }
                null
            }

            val msgProxy = Proxy.newProxyInstance(context.classLoader, arrayOf(msgCbCls)) { _, method, args ->
                when (method.name) {
                    "onMessageReceived" -> {
                        val sipMsg = args?.getOrNull(0)
                        val startLine = runCatching { sipMsg?.javaClass?.getMethod("getStartLine")?.invoke(sipMsg) }.getOrNull()
                        val viaBranch = runCatching { sipMsg?.javaClass?.getMethod("getViaBranchParameter")?.invoke(sipMsg) as? String }.getOrNull()
                        log("Delegate.onMessageReceived: startLine=$startLine viaBranch=$viaBranch")
                        if (activeConn != null && viaBranch != null) {
                            runCatching {
                                activeConn!!.javaClass.getMethod("notifyMessageReceived", String::class.java)
                                    .invoke(activeConn, viaBranch)
                            }
                        }
                    }
                    "onMessageSent" -> log("Delegate.onMessageSent: viaBranch=${args?.getOrNull(0)}")
                    "onMessageSendFailure" -> log("Delegate.onMessageSendFailure: viaBranch=${args?.getOrNull(0)} reason=${args?.getOrNull(1)}")
                }
                null
            }

            val createMethod = sipDelMgr.javaClass.getMethod(
                "createSipDelegate", reqCls, java.util.concurrent.Executor::class.java, stateCbCls, msgCbCls
            )
            createMethod.invoke(sipDelMgr, req, exec, stateProxy, msgProxy)
            log("createSipDelegate() invoked; waiting for callbacks...")

            // Step 4: Optional UCE capability query if peer E.164 supplied
            if (peerE164.isNotBlank()) {
                queryUceCapabilities(imsMgr, subId, peerE164, context, log)
            }
            // Note: keep localAssocUri reference used if live MESSAGE test is added next
            if (activeConfigVersion >= 0 && localAssocUri != null) {
                log("Active config v=$activeConfigVersion ready (callId=${UUID.randomUUID()})")
            }
        } catch (t: Throwable) {
            val root = t.cause ?: t
            log("SipDelegate error: ${root.javaClass.simpleName}: ${root.message}")
        }
    }

    private fun pushAcsProvisioning(subId: Int, xml: String, log: (String) -> Unit) {
        try {
            val pmCls = Class.forName("android.telephony.ims.ProvisioningManager")
            val pm = pmCls.getMethod("createForSubscriptionId", Int::class.javaPrimitiveType).invoke(null, subId)
            val notify = pmCls.getMethod("notifyRcsAutoConfigurationReceived", ByteArray::class.java, Boolean::class.javaPrimitiveType)
            notify.invoke(pm, xml.toByteArray(Charsets.UTF_8), false)
            log("ProvisioningManager.notifyRcsAutoConfigurationReceived() OK (${xml.length} bytes)")
        } catch (t: Throwable) {
            val root = t.cause ?: t
            log("ProvisioningManager hand-off error: ${root.javaClass.simpleName}: ${root.message}")
        }
    }

    private fun queryUceCapabilities(
        imsMgr: Any,
        subId: Int,
        peerE164: String,
        context: Context,
        log: (String) -> Unit
    ) {
        try {
            val rcsMgr = imsMgr.javaClass.getMethod("getImsRcsManager", Int::class.javaPrimitiveType).invoke(imsMgr, subId)
            val uce = rcsMgr.javaClass.getMethod("getUceAdapter").invoke(rcsMgr)
            val cbCls = Class.forName("android.telephony.ims.RcsUceAdapter\$CapabilitiesCallback")
            val cbProxy = Proxy.newProxyInstance(context.classLoader, arrayOf(cbCls)) { _, method, args ->
                when (method.name) {
                    "onCapabilitiesReceived" -> log("UCE.onCapabilitiesReceived: ${args?.getOrNull(0)}")
                    "onComplete" -> log("UCE.onComplete")
                    "onError" -> log("UCE.onError: code=${args?.getOrNull(0)} retryAfterMs=${args?.getOrNull(1)}")
                }
                null
            }
            val reqMethod = uce.javaClass.getMethod(
                "requestCapabilities", List::class.java, java.util.concurrent.Executor::class.java, cbCls
            )
            reqMethod.invoke(uce, listOf(Uri.parse("tel:$peerE164")), exec, cbProxy)
            log("RcsUceAdapter.requestCapabilities(tel:$peerE164) invoked")
        } catch (t: Throwable) {
            val root = t.cause ?: t
            log("UCE error: ${root.javaClass.simpleName}: ${root.message}")
        }
    }
}
