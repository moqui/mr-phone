package org.moqui.mobile

import android.database.sqlite.SQLiteDatabase
import java.io.File
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Exercise encrypted SQLite storage with a synthetic AES key and a controlled clock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsHistoryTest {
    private val app = RuntimeEnvironment.getApplication()
    private val path = File(app.noBackupFilesDir, "carrier-history.db")
    private val stores = mutableListOf<RcsHistory>()
    private var time = 1000L
    private fun open() = RcsHistory(app, { SecretKeySpec(ByteArray(32) { 1 }, "AES") }, { time })
        .also { stores.add(it) }
    private fun restart() {
        stores.forEach { it.close() }
        stores.clear()
    }
    @After fun cleanup() {
        open().claimIncoming()
        restart()
        SQLiteDatabase.deleteDatabase(path)
    }
    private fun row(id: String, sender: String = "sender-a", status: String = "received",
                    sub: Int = 1, text: String = "test text") = JSONObject()
        .put("time", time).put("id", id).put("contact", sender).put("text", text)
        .put("mine", status != "received").put("status", status).apply {
            if (status == "received") put("receipt", JSONArray().put(sub).put("opaque-reference"))
        }
    private fun RcsHistory.read(vararg rows: JSONObject) = merge(JSONArray(rows.toList()).toString())
    private fun JSONArray.status() = getJSONObject(0).getString("status")

    @Test fun retransmissionAfterRestartDoesNotReplaceOrDuplicate() {
        assertEquals(1, open().read(row("first")).length())
        restart()
        time += 500
        val next = open()
        val replay = next.read(row("retry", text = "changed text"), row("different", "sender-b"), row("other", sub = 2))
        assertEquals(3, replay.length())
        assertEquals("test text", replay.getJSONObject(0).getString("text"))
        restart()
        assertEquals(3, open().read().length())
        restart()
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT event, body FROM messages", null).use { cursor ->
                assertEquals(3, cursor.count)
                while (cursor.moveToNext()) {
                    val data = cursor.getString(0) + String(cursor.getBlob(1), Charsets.ISO_8859_1)
                    for (value in listOf("sender-a", "opaque-reference", "test text")) assertFalse(data.contains(value))
                }
            }
        }
    }

    @Test fun staleBackgroundSnapshotCannotRegressAcknowledgedSend() {
        val foreground = open()
        val background = open()
        val pending = row("m", status = "sending")
        assertEquals("sending", foreground.read(pending).status())
        assertEquals("sending", background.read(pending).status())
        assertEquals("sent", foreground.read(row("m", status = "sent")).status())
        assertEquals("sent", background.read(pending).status())
        restart()
        assertEquals("sent", open().read().status())
    }

    @Test fun lostAcknowledgementIsUnknownUntilLateReply() {
        val pending = row("m", status = "sending")
        assertEquals("sending", open().read(pending).status())
        restart()
        val recovered = open()
        assertEquals("Delivery unknown", recovered.read().status())
        assertEquals("Delivery unknown", recovered.read(pending).status())
        val saved = recovered.read(row("m", status = "sent"))
        assertEquals(1, saved.length())
        assertEquals("sent", saved.status())
    }

    @Test fun unchangedNativeSnapshotExpiresAndReceivesFailure() {
        val store = open()
        val pending = row("m", status = "sending")
        assertEquals("sending", store.read(pending).status())
        time += 119999
        assertEquals("sending", store.read(pending).status())
        time++
        assertEquals("Delivery unknown", store.read(pending).status())
        assertEquals("Failed (403)", store.read(pending.put("status", "Failed (403)")).status())
        assertEquals("Failed (403)", store.read(pending.put("status", "sent")).status())
    }

    @Test fun backgroundAndForegroundShareOneAlertAfterCommitOnly() {
        val foreground = open()
        val background = open()
        val first = row("one")
        val second = row("two", "sender-b")
        assertEquals(2, foreground.read(first, second).length())
        assertEquals(2, background.read(first, second).length())
        assertTrue(background.claimIncoming())
        assertFalse(foreground.claimIncoming())
        restart()
        val reopened = open()
        time++
        assertEquals(2, reopened.read(row("replayed")).length())
        assertFalse(reopened.claimIncoming())
    }

    @Test fun failedWriteCannotClaimAlertOrConsumeReceipt() {
        var ready = false
        val store = RcsHistory(app, {
            check(ready)
            SecretKeySpec(ByteArray(32) { 1 }, "AES")
        }, { time })
        stores.add(store)
        try {
            store.read(row("one"))
            fail("Encryption should fail")
        } catch (_: IllegalStateException) { }
        assertFalse(store.claimIncoming())
        ready = true
        assertEquals(1, store.read(row("one")).length())
        assertTrue(store.claimIncoming())
        restart()
        assertEquals(1, open().read().length())
    }

    @Test fun equalBodiesWithoutReceiptsAreSeparateMessages() {
        val first = row("one").apply { remove("receipt") }
        val second = row("two").apply { remove("receipt") }
        assertEquals(2, open().read(first, second).length())
        restart()
        assertEquals(2, open().read(first, second).length())
    }
}
