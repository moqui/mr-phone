package org.moqui.mobile

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.UserManager
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsRecoveryTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("rcs-rust-config", 0)
    private val receiver = RcsRestoreReceiver()
    private fun broadcast(action: String) = receiver.onReceive(app, Intent(action))
    private fun started() = shadowOf(app).nextStartedService?.component?.className
    @Before fun prepare() {
        prefs.edit().clear().commit()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(NotificationManager::class.java)!!).setNotificationsEnabled(true)
        shadowOf(app.getSystemService(UserManager::class.java)!!).setUserUnlocked(true)
    }
    @After fun cleanup() { prefs.edit().clear().commit() }
    @Test fun freshInstallAndDisabledListenerNeverRegister() {
        broadcast(Intent.ACTION_BOOT_COMPLETED)
        assertNull(started())
        prefs.edit().putString("ciphertext", "fixture").commit()
        broadcast(Intent.ACTION_MY_PACKAGE_REPLACED)
        assertNull(started())
        assertTrue(RcsConnectionService.enable(app))
        assertEquals(RcsConnectionService::class.java.name, started())
        RcsConnectionService.disable(app)
        broadcast(Intent.ACTION_BOOT_COMPLETED)
        assertNull(started())
        assertFalse(RcsConnectionService.enabled(app))
    }
    @Test fun restoreOnlyAfterUnlockWithPermission() {
        prefs.edit().putString("ciphertext","fixture").putBoolean("background",true).commit()
        shadowOf(app.getSystemService(UserManager::class.java)!!).setUserUnlocked(false)
        broadcast(Intent.ACTION_BOOT_COMPLETED)
        assertNull(started())
        shadowOf(app.getSystemService(UserManager::class.java)!!).setUserUnlocked(true)
        broadcast(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        assertNull(started())
        broadcast(Intent.ACTION_BOOT_COMPLETED)
        assertEquals(RcsConnectionService::class.java.name, started())
        broadcast(Intent.ACTION_MY_PACKAGE_REPLACED)
        assertEquals(RcsConnectionService::class.java.name, started())
        shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        broadcast(Intent.ACTION_BOOT_COMPLETED)
        assertNull(started())
        assertTrue(RcsConnectionService.enabled(app))
    }
    @Test fun duplicateCallbacksDoNotDelayRetryOrRestartMessages() {
        val plan = RegistrationRecovery()
        for (delay in listOf(5000L,30000L,120000L,900000L,900000L)) {
            assertEquals(delay,plan.observe("disconnected").delayMs)
            assertEquals(RegistrationRecovery.Step(false),plan.observe("disconnected"))
            assertFalse(plan.expired())
        }
        assertEquals(90000L,plan.observe("connecting").delayMs)
        assertEquals(RegistrationRecovery.Step(false),plan.observe("authenticated"))
        assertTrue(plan.expired())
        assertEquals(RegistrationRecovery.Step(true),plan.observe("connected"))
        assertEquals(5000L,plan.observe("disconnected").delayMs)
        for (state in listOf("offline","sim","error")) {
            assertEquals(RegistrationRecovery.Step(true),plan.observe(state))
        }
    }
    @Test fun notificationContainsNoMessageAndReturnsToChats() {
        notifyIncoming(app)
        val manager = app.getSystemService(NotificationManager::class.java)!!
        val alert = manager.activeNotifications.single().notification
        assertEquals("carrier_rcs",alert.channelId)
        assertEquals("Open Chats to read it",alert.extras.getString(android.app.Notification.EXTRA_TEXT))
        assertEquals("org.moqui.phone.SHOW_CHATS",shadowOf(alert.contentIntent).savedIntent.action)
        assertEquals(android.app.Notification.VISIBILITY_PRIVATE,alert.visibility)
    }
}
