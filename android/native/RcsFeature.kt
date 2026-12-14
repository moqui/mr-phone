package org.moqui.mobile

import android.widget.LinearLayout

/** Optional on-device RCS client (compiled in only when built with the `rcs` framework flag). */
interface RcsInbox {
    val linked: Boolean
    fun show(container: LinearLayout)
    fun compose(number: String)
    fun resume()
    fun pause()
    fun leave()
    fun close()
    fun back(): Boolean
}

/**
 * Reflection gate for the optional `rcs` feature.
 * When built without `--rcs`, no RCS companion classes are present in the APK.
 */
object RcsFeature {
    private const val IMPL_CLASS = "org.moqui.mobile.RcsMessages"

    fun available(): Boolean = try {
        Class.forName(IMPL_CLASS)
        true
    } catch (_: ClassNotFoundException) {
        false
    }

    fun create(host: PhoneHomeActivity): RcsInbox? = try {
        val cls = Class.forName(IMPL_CLASS)
        val ctor = cls.getConstructor(PhoneHomeActivity::class.java)
        ctor.newInstance(host) as? RcsInbox
    } catch (_: Throwable) {
        null
    }
}
