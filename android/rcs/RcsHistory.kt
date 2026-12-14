package org.moqui.mobile

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/** Worker-thread archive. Only the local event key is visible outside the authenticated payload. */
internal class RcsHistory(context: Context) {
    private val path = File(context.noBackupFilesDir, "carrier-history.db")
    private val db by lazy {
        SQLiteDatabase.openOrCreateDatabase(path, null).apply {
            execSQL("CREATE TABLE IF NOT EXISTS messages (event TEXT PRIMARY KEY, nonce BLOB NOT NULL, body BLOB NOT NULL)")
        }
    }
    private val key by lazy { carrierKey("mr-phone-history-v1") }
    private val rows = linkedMapOf<String, JSONObject>()
    private var loaded = false
    private var previous: String? = null
    private var snapshot = JSONArray()
    private fun id(row: JSONObject) = row.getLong("time").toString() + ":" + row.getString("id")

    fun merge(live: String): JSONArray {
        if (previous == live) return snapshot
        if (!loaded) {
            db.rawQuery("SELECT event, nonce, body FROM messages ORDER BY rowid", null).use { c ->
                while (c.moveToNext()) {
                    val event = c.getString(0)
                    try {
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, c.getBlob(1)))
                        cipher.updateAAD(event.toByteArray())
                        val row = JSONObject(String(cipher.doFinal(c.getBlob(2)), Charsets.UTF_8))
                        if (id(row) != event) continue
                        if (row.optString("status") == "sending") row.put("status", "Delivery unknown")
                        rows[event] = row
                    } catch (_: Exception) {
                        android.util.Log.w("RcsHistory", "Could not read local message at row " + c.position)
                    }
                }
            }
            loaded = true
        }
        val incoming = JSONArray(live)
        val changes = linkedMapOf<String, JSONObject>()
        for (i in 0 until incoming.length()) {
            val row = incoming.getJSONObject(i)
            val event = id(row)
            if (rows[event]?.toString() != row.toString()) changes[event] = row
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
            rows.putAll(changes)
        }
        previous = live
        snapshot = JSONArray(rows.values.sortedBy { it.getLong("time") })
        return snapshot
    }

    fun close() { if (loaded) db.close() }
}
