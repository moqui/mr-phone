package org.moqui.mobile

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/** Worker-thread archive. Only the local event key is visible outside the authenticated payload. */
internal class RcsHistory(
    context: Context,
    keyProvider: () -> SecretKey = { carrierKey("mr-phone-history-v1") },
    private val now: () -> Long = System::currentTimeMillis
) {
    // Both the foreground inbox and the listener merge on the same serial executor.
    // Invalidate the other reader's cached snapshot only after a successful commit.
    private companion object {
        var revision = 0L
        val unannounced = mutableSetOf<File>()
        const val PENDING_MS = 120_000L
    }
    private data class Receipt(val sub: Int, val sender: String, val reference: String)
    private val path = File(context.noBackupFilesDir, "carrier-history.db")
    private val database = lazy {
        SQLiteDatabase.openOrCreateDatabase(path, null).apply {
            execSQL("CREATE TABLE IF NOT EXISTS messages (event TEXT PRIMARY KEY, nonce BLOB NOT NULL, body BLOB NOT NULL)")
        }
    }
    private val db by database
    private val key by lazy(keyProvider)
    private val rows = linkedMapOf<String, JSONObject>()
    private val receipts = mutableMapOf<Receipt, String>()
    private var readRevision = -1L
    private var previous: String? = null
    private var nextExpiry = Long.MAX_VALUE
    fun pendingDelayMs(): Long? = nextExpiry.takeIf { it != Long.MAX_VALUE }?.let { (it - now()).coerceAtLeast(1L) }
    private var snapshot = JSONArray()
    private fun id(row: JSONObject) = row.getLong("time").toString() + ":" + row.getString("id")
    private fun receipt(row: JSONObject): Receipt? {
        if (row.optBoolean("mine")) return null
        val pair = row.optJSONArray("receipt") ?: return null
        val reference = pair.optString(1)
        if (reference.isBlank() || reference.length > 256) return null
        return Receipt(pair.getInt(0), row.getString("contact"), reference)
    }

    fun merge(live: String): JSONArray {
        val time = now()
        if (readRevision == revision && previous == live && time < nextExpiry) return snapshot
        if (readRevision != revision) {
            rows.clear()
            receipts.clear()
            db.rawQuery("SELECT event, nonce, body FROM messages ORDER BY rowid", null).use { c ->
                while (c.moveToNext()) {
                    val event = c.getString(0)
                    try {
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, c.getBlob(1)))
                        cipher.updateAAD(event.toByteArray())
                        val row = JSONObject(String(cipher.doFinal(c.getBlob(2)), Charsets.UTF_8))
                        if (id(row) != event) continue
                        receipt(row)?.let { receipts[it] = event }
                        rows[event] = row
                    } catch (_: Exception) {
                        android.util.Log.w("RcsHistory", "Could not read local message at row " + c.position)
                    }
                }
            }
        }
        val incoming = JSONArray(live)
        val changes = linkedMapOf<String, JSONObject>()
        val staged = mutableMapOf<Receipt, String>()
        val pending = mutableSetOf<String>()
        var expiry = Long.MAX_VALUE
        for (i in 0 until incoming.length()) {
            val row = incoming.getJSONObject(i)
            val event = id(row)
            val receipt = receipt(row)
            if (receipt != null) {
                val first = staged[receipt] ?: receipts[receipt]
                if (first != null && first != event) continue
                staged[receipt] = event
            }
            val old = changes[event] ?: rows[event]
            if (old != null) {
                // Only a pending outgoing message can change. Never replace a different message on collision.
                if (!old.optBoolean("mine") || !row.optBoolean("mine") ||
                    old.optString("contact") != row.optString("contact") ||
                    old.optString("text") != row.optString("text")) continue
                val status = old.optString("status")
                if (status != "sending" && status != "Delivery unknown") continue
                if (status == "Delivery unknown" && row.optString("status") == "sending") continue
            }
            if (row.optString("status") == "sending") {
                val deadline = row.getLong("time") + PENDING_MS
                if (time >= deadline) row.put("status", "Delivery unknown")
                else {
                    pending.add(event)
                    expiry = minOf(expiry, deadline)
                }
            }
            if (old?.toString() != row.toString()) changes[event] = row
        }
        // A restart or disconnect can lose the acknowledgement. Never resend an ambiguous operation.
        for ((event, old) in rows) {
            if (old.optString("status") == "sending" && event !in pending && event !in changes) {
                changes[event] = JSONObject(old.toString()).put("status", "Delivery unknown")
            }
        }
        if (changes.isNotEmpty()) {
            db.beginTransaction()
            try {
                for ((event, row) in changes) {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.ENCRYPT_MODE, key)
                    cipher.updateAAD(event.toByteArray())
                    val data = cipher.doFinal(row.toString().toByteArray())
                    db.execSQL("INSERT OR REPLACE INTO messages VALUES (?, ?, ?)", arrayOf(event, cipher.iv, data))
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            if (changes.values.any { !it.optBoolean("mine") && it.optString("status") == "received" }) {
                unannounced.add(path)
            }
            rows.putAll(changes)
            receipts.putAll(staged)
            revision++
        }
        readRevision = revision
        previous = live
        nextExpiry = expiry
        snapshot = JSONArray(rows.values.sortedBy { it.getLong("time") })
        return snapshot
    }

    /** Consume after merging an incoming callback, including when Chats is visible.
     * One generic alert covers all newly committed messages in that batch. */
    fun claimIncoming(): Boolean = unannounced.remove(path)

    fun close() { if (database.isInitialized()) db.close() }
}
