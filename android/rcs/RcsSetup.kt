package org.moqui.mobile

/** Error strings come from the bundled configuration client. Do not display raw network data. */
internal enum class SetupIssue(val description: String, val offerNumber: Boolean = false) {
    DISCOVERY("The setup server blocked the first connection (HTTP 403). It did not check your number. Check that mobile data is on for this SIM."),
    REFUSED("The setup server refused the request (HTTPS 403). Check the data SIM. You can try including your phone number.", true),
    DISABLED("The carrier profile disables RCS for this setup. Adding a number or SIM code here won’t enable it."),
    NO_DOCUMENT("The carrier returned no usable settings document. Try again with your SIM’s number.", true),
    NO_RCS("The carrier settings contain no RCS application. Check that this line supports independent RCS.", true),
    NO_IMS("The RCS settings do not match a carrier IMS account. Ask the carrier to check the profile for this SIM."),
    RESET("The carrier requested a profile reset. No registration is active."),
    PROFILE("Setup finished without a usable RCS profile. MR Phone needs a compatible profile to connect."),
    NUMBER("Your carrier needs a mobile data connection or your phone number. Try with the number for this SIM.", true),
    NETWORK("Couldn’t reach the setup server. Check your internet connection and the SIM selected for mobile data."),
    LATER("The setup service is temporarily unavailable. Try again later."),
    SIM("Couldn’t confirm the SIM details. Check which SIM supplies mobile data."),
    EXPIRED("The verification code expired. Start again to request a new code."),
    TIMEOUT("Setup took too long. Check mobile data and try again."),
    UNKNOWN("MR Phone couldn’t finish setup. Check your data SIM and try again.", true)
}

internal fun setupIssue(reason: String): SetupIssue = when {
    "DiscoveryHttp403" in reason -> SetupIssue.DISCOVERY
    "SetupHttps403" in reason -> SetupIssue.REFUSED
    "DisabledProfile" in reason -> SetupIssue.DISABLED
    "NoProfileDocument" in reason -> SetupIssue.NO_DOCUMENT
    "NoRcsApplication" in reason -> SetupIssue.NO_RCS
    "NoMatchingIms" in reason -> SetupIssue.NO_IMS
    "ResetProfile" in reason -> SetupIssue.RESET
    "MissingProfile" in reason -> SetupIssue.PROFILE
    "RequireCellularNetworkOrMsisdn" in reason -> SetupIssue.NUMBER
    "CodeExpired" in reason -> SetupIssue.EXPIRED
    "SetupTimeout" in reason -> SetupIssue.TIMEOUT
    "NetworkIO" in reason -> SetupIssue.NETWORK
    "ServiceUnavailable" in reason -> SetupIssue.LATER
    "InvalidArgument" in reason -> SetupIssue.SIM
    else -> SetupIssue.UNKNOWN
}

internal fun validCarrierCode(code: String) = code.length in 1..16 && code.all { it in '0'..'9' }

internal enum class SetupPhase { IDLE, CONNECTING, CODE, VERIFYING, ERROR, READY }

internal fun setupPhase(configured: Boolean, status: String): SetupPhase = when {
    configured -> SetupPhase.READY
    status == "error" -> SetupPhase.ERROR
    status == "otp_required" -> SetupPhase.CODE
    status == "verifying" -> SetupPhase.VERIFYING
    status.isBlank() -> SetupPhase.IDLE
    else -> SetupPhase.CONNECTING
}


/** Reconnect registration only. Never replay a send or resubmit an OTP. */
internal fun registrationRetry(attempt: Int): Long? = when (attempt) {
    0 -> 5000L
    1 -> 30000L
    2 -> 120000L
    else -> null
}
