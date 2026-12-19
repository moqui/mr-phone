package journeys

import android.app.NotificationManager
import android.os.Build
import journeys.Journey.Step
import journeys.Journey.check
import journeys.Journey.same

/** Story SetUpPhone: the call alert notices of Calls and Keypad (PhoneHomeActivity.callAlertNotice) on Android 14. */
object SetUpPhone {
    @JvmField val STEPS = arrayOf(
        Step("cs3nt Each missing call alert setting shows its notice in turn, and each button opens the right setting", "cs3nt"),
    )

    @JvmStatic fun cs3nt() {
        val phone = Device.ready()
        Build.VERSION.SDK_INT = 34
        phone.granted.remove("android.permission.POST_NOTIFICATIONS")
        val home = Device.home()
        same("Incoming calls need notification access. | Allow", home.alertNotice(), "the notice with notifications refused")
        home.noticeButton()!!.performClick()
        check(phone.logs.contains("ask android.permission.POST_NOTIFICATIONS"), "Allow asks Android: ${phone.logs}")
        same("Call notifications are off. | Settings", home.alertNotice(), "the notice once asked and refused")
        home.noticeButton()!!.performClick()
        same("android.settings.APP_NOTIFICATION_SETTINGS", phone.started.last().action, "Settings opens the app's notifications")
        phone.granted.add("android.permission.POST_NOTIFICATIONS")
        same("", home.alertNotice(), "no notice with every setting on")
        phone.channels.getValue("sim-calls-ring").importance = NotificationManager.IMPORTANCE_NONE
        same("Incoming calls may not appear over other apps. | Settings", home.alertNotice(), "the notice with the channel off")
        phone.channels.getValue("sim-calls-ring").importance = NotificationManager.IMPORTANCE_DEFAULT
        same("Incoming calls may not appear over other apps. | Settings", home.alertNotice(), "the notice with the channel lowered")
        home.noticeButton()!!.performClick()
        same("android.settings.CHANNEL_NOTIFICATION_SETTINGS", phone.started.last().action, "Settings opens the channel")
        same("sim-calls-ring", phone.started.last().getStringExtra("android.provider.extra.CHANNEL_ID"), "the channel opened")
        phone.channels.getValue("sim-calls-ring").importance = NotificationManager.IMPORTANCE_HIGH
        phone.fullScreenAllowed = false
        same("Show incoming calls on the lock screen. | Settings", home.alertNotice(), "the notice without full-screen access")
        home.noticeButton()!!.performClick()
        same("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT", phone.started.last().action, "Settings opens full-screen access")
        same("package:org.moqui.phone", phone.started.last().data.toString(), "for this app")
    }
}
