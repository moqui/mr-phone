package journeys

import android.app.AlertDialog
import android.app.Notification
import android.telecom.Call
import fake.Phone
import org.moqui.mobile.PhoneHomeActivity
import org.moqui.simdialer.SimCallActivity
import org.moqui.simdialer.SimInCallService

/** The fake phone set up as each scenario says, and what a person sees on it. */
object Device {
    val phone: Phone get() = Phone.now

    /** MR Phone is the default phone and texting app, with its permissions, and one SIM. */
    fun ready(sims: Int = 1): Phone {
        phone.grantAll()
        if (sims >= 1) phone.sims.add(Phone.Sim(1, 1, "Test Mobile"))
        if (sims >= 2) phone.sims.add(Phone.Sim(2, 2, "Second Net"))
        return phone
    }

    fun home() = PhoneHomeActivity()

    /** Telecom binds the in-call service, as it does for the default phone app. */
    fun service() = SimInCallService().also { it.onCreate() }

    /** A call Telecom hands the service: ringing from [number] (null: withheld), or one the app placed. */
    fun call(service: SimInCallService, number: String?, state: Int, name: String? = null): Call {
        val call = Call(number, state)
        call.details.callerDisplayName = name
        service.onCallAdded(call)
        phone.drain()
        return call
    }

    /** The call screen as it opens from the notification or the app, drawn. */
    fun screen(intent: android.content.Intent? = null): SimCallActivity = SimCallActivity().also {
        if (intent != null) it.intent = intent
        it.onCreate(null); it.onStart(); phone.drain()
    }

    /** The button with [text] on [view], tapped. */
    fun tap(view: android.view.View?, text: String) {
        val found = find(view) { it is android.widget.TextView && it.text.toString() == text }
            ?: throw Journey.Failed("No '" + text + "' in: " + view?.words())
        found.performClick()
        phone.drain()
    }

    fun find(view: android.view.View?, test: (android.view.View) -> Boolean): android.view.View? {
        if (view == null) return null
        if (test(view)) return view
        if (view is android.view.ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i), test)?.let { return it }
        return null
    }

    fun SimCallActivity.words(): String = content?.words() ?: ""

    fun toasts(): List<String> = phone.toasts
    fun dialogs(): List<AlertDialog> = AlertDialog.shown
    fun lastDialog(): AlertDialog = AlertDialog.shown.last { it.isShowing }
    fun ring(): Notification? = phone.active["#7311"] ?: phone.foreground.takeIf { phone.foregroundId == 7311 }
    fun ongoing(): Notification? = phone.active["#7310"] ?: phone.foreground.takeIf { phone.foregroundId == 7310 }
    /** Every call notification a person can see now. */
    fun callNotifications(): List<Notification> = listOfNotNull(ring(), ongoing())
    fun started(component: String) = phone.started.filter { it.component?.className?.endsWith(component) == true }
}
