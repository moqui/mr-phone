package org.moqui.simdialer

import android.app.Activity
import android.content.Context
import android.telecom.Call
import fake.Phone

/** The crate's Rust (JNI), as its Kotlin callers see it: the screening's first look, and the shell's call bar told. */
object SimDialerNative {
    fun ensure(context: Context): Boolean = true
    fun screenOr(context: Context, number: String, emergency: Boolean): Int = if (emergency) 0 else Phone.now.screenLook
    fun tellOr(context: Context, json: String) { Phone.now.told.add(json) }
    fun handoffProofOr(context: Context, from: String, body: String): Boolean = false
    fun handoffAnswerOr(context: Context, number: String, emergency: Boolean): Int = 0
    fun handoffEndedOr(context: Context) {}
    fun dialLinkOr(context: Context, number: String): String? = null
    fun signedInOr(context: Context): Boolean = false
    fun refreshOr(context: Context) {}
}

/** The server handoff (the ladder's step 3) is a server feature: no handoff is armed on the test phone. */
object SimHandoff {
    var labelled: Call? = null
    fun added(context: Context, call: Call, number: String, ringing: Boolean, emergency: Boolean) {}
    fun removed(context: Context, call: Call) {}
    fun dial(context: Context, number: String, digits: String): String = "{}"
}

class SimRoleActivity : Activity()
class SimDialActivity : Activity()
