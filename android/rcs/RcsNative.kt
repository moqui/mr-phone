package org.moqui.mobile

/** JNI entry points for the Apache-2.0 `rust-rcs-client` native library (`libmr_phone_rcs.so`). */
@androidx.annotation.Keep
object RcsNative {
    init {
        System.loadLibrary("mr_phone_rcs")
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    internal var listener: ((Boolean) -> Unit)? = null

    /** Called by the carrier runtime. Never block a network callback on disk or Android UI. */
    fun messagesChanged(incoming: Boolean) {
        main.post { listener?.invoke(incoming) }
    }

    external fun nativeNetwork(cellular: Boolean, servers: String)
    external fun nativeAvailable(): Boolean
    external fun nativeInit(fsRootDir: String): String
    external fun nativeStartAutoConfig(
        subId: Int,
        mcc: Int,
        mnc: Int,
        imsi: String,
        imei: String,
        msisdn: String,
        fsRootDir: String,
    ): String
    external fun nativeInputOtp(otp: String): String
    external fun nativeConfigureAndConnect(
        subId: Int,
        fsRootDir: String,
        imsXml: String,
        rcsXml: String,
    ): String
    external fun nativeDisconnect(): String
    external fun nativeStatus(): String
    external fun nativeSendMessage(recipient: String, text: String): String
    external fun nativeMessagesJson(): String
}
