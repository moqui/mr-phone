package org.moqui.mobile

/** JNI entry points for the Apache-2.0 `rust-rcs-client` native library (`libmr_phone_rcs.so`). */
@androidx.annotation.Keep
object RcsNative {
    init {
        System.loadLibrary("mr_phone_rcs")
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
