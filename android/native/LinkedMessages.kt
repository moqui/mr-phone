package org.moqui.mobile

import android.app.AlertDialog
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException
import java.net.URI
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import android.util.Base64

/** The companion credential is separate from the server account. Only send it to its saved HTTPS origin. */
private class Companion(private val host: PhoneHomeActivity) {
    private val prefs = host.getSharedPreferences("linked-messages", 0)
    private val alias = "mr-phone-companion"
    val linked get() = prefs.contains("ciphertext")
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val saved = store.getKey(alias, null) as? SecretKey
        if (saved != null) return saved
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun save(origin: String, token: String) {
        val site = URI(origin)
        require(site.scheme == "https" && !site.host.isNullOrBlank() && site.userInfo == null &&
            site.path in listOf("", "/") && site.query == null && site.fragment == null)
        require(token.length in 32..512 && token.all { it.code in 33..126 })
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.doFinal(JSONObject().put("origin", origin.trimEnd('/')).put("token", token).toString().toByteArray())
        prefs.edit().putString("ciphertext", Base64.encodeToString(bytes, Base64.NO_WRAP))
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP)).apply()
    }
    fun forget() {
        prefs.edit().clear().apply()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }
    fun request(path: String, payload: JSONObject? = null): JSONObject {
        fun bytes(name: String) = Base64.decode(prefs.getString(name, ""), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes("iv")))
        val config = JSONObject(String(cipher.doFinal(bytes("ciphertext")), Charsets.UTF_8))
        val url = URI(config.getString("origin") + "/v1/" + path).toURL()
        val con = url.openConnection() as HttpsURLConnection
        try {
            con.instanceFollowRedirects = false
            con.useCaches = false
            con.connectTimeout = 7000
            con.readTimeout = 15000
            con.setRequestProperty("Authorization", "Bearer " + config.getString("token"))
            con.setRequestProperty("Accept", "application/json")
            if (payload != null) {
                con.requestMethod = "POST"
                con.doOutput = true
                con.setRequestProperty("Content-Type", "application/json")
                val data = payload.toString().toByteArray()
                con.setFixedLengthStreamingMode(data.size)
                con.outputStream.use { it.write(data) }
            }
            if (con.responseCode !in 200..299) throw IOException("HTTP " + con.responseCode)
            return con.inputStream.bufferedReader().use { reader ->
                val text = StringBuilder()
                val buffer = CharArray(8192)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (text.length + count > 4_000_000) throw IOException("Result too large")
                    text.append(buffer, 0, count)
                }
                JSONObject(text.toString())
            }
        } finally { con.disconnect() }
    }
}

class LinkedMessages(private val host: PhoneHomeActivity) {
    private val companion = Companion(host)
    private val worker = Executors.newSingleThreadExecutor()
    private var generation = 0
    private var thread: String? = null
    private var chatTitle = ""
    private var sending = false
    private var paused = false
    private val drafts = mutableMapOf<String, String>()
    private lateinit var panel: LinearLayout
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView

    fun pause() { paused = true }
    fun resume() { paused = false; if (companion.linked && !sending) load() }
    fun leave() { generation++; thread = null }
    fun close() { generation++; worker.shutdownNow() }
    fun back(): Boolean {
        if (thread == null) return false
        thread = null
        show(panel)
        return true
    }
    private fun setup(): Unit = with(host) {
        val url = field("https://desktop.example.ts.net").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        val secret = field("Companion key").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        val form = box().apply {
            setPadding(dp(18),dp(8),dp(18),dp(8))
            addView(label("Use your private desktop URL and companion key. Never enter a Google password or Beeper token.", 14, muted))
            addView(url, size())
            addView(secret, size())
        }
        val dialog = ObscuredTouches.show(AlertDialog.Builder(this).setTitle("Link Google Messages")
            .setView(form).setNegativeButton("Cancel", null).setPositiveButton("Link", null))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {
                companion.save(url.text.toString().trim(), secret.text.toString().trim())
                dialog.dismiss()
                show(panel)
            } catch (_: Exception) { toast("Check the HTTPS address and companion key.") }
        }
    }
    fun show(container: LinearLayout): Unit = with(host) {
        paused = false
        generation++
        panel = container
        panel.removeAllViews()
        val chat = thread
        val header = box(false)
        if (chat != null) header.addView(button("Back") { back() })
        header.addView(label(if (chat == null) "Chats" else chatTitle, 22).apply { maxLines = 2 }, flex())
        if (companion.linked) header.addView(button("Refresh") { if (!sending) load() })
        panel.addView(header, size())
        if (chat == null) {
            val actions = box(false)
            actions.addView(button("MR chats") { server() }, flex())
            actions.addView(button(if (companion.linked) "Unlink" else "Link desktop") {
                if (!companion.linked) setup()
                else if (!sending) ObscuredTouches.show(AlertDialog.Builder(this).setTitle("Unlink Google Messages?")
                    .setMessage("Remove the saved companion key and discard local drafts on this device.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Unlink") { _, _ ->
                        drafts.clear()
                        runCatching { companion.forget() }
                        show(panel)
                    })
            }, flex())
            panel.addView(actions, size())
        }
        if (!companion.linked) {
            panel.addView(label("Google Messages", 21))
            panel.addView(label("Link a computer running Beeper Desktop and the MR Phone companion to read and reply to existing conversations. Keep Google Messages as your default texting app.", 16, muted))
            panel.addView(label("Beeper and the companion can read messages. Google Messages can use SMS when RCS is unavailable.", 15, muted))
            panel.addView(button("Setup guide") { open(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("https://github.com/moqui/mr-phone/tree/v0.1.4/companion"))) }, size())
            return@with
        }
        status = label("Google Messages · RCS or SMS", 13, muted)
        panel.addView(status, size())
        list = box()
        scroll = ScrollView(this).apply { addView(list) }
        panel.addView(scroll, size(0, 1f))
        if (chat != null) {
            val input = field("Message").apply {
                setText(drafts[chat].orEmpty())
                setSelection(length())
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { drafts[chat] = s.toString() }
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) {}
                })
            }
            panel.addView(box(false).apply {
                addView(input, flex())
                addView(button("Send") {
                    val text = input.text.toString()
                    if (!sending && text.isNotBlank()) {
                        sending = true
                        status.text = "Sending…"
                        val at = ++generation
                        worker.execute {
                            val ok = runCatching { companion.request("messages", JSONObject().put("chat", chat).put("text", text)).getBoolean("accepted") }.getOrDefault(false)
                            runOnUiThread {
                                sending = false
                                if (ok && drafts[chat] == text) drafts.remove(chat)
                                if (isDestroyed) return@runOnUiThread
                                if (generation != at) {
                                    toast(if (ok) "Accepted by desktop" else "Send unconfirmed. Check Google Messages before retrying.")
                                } else if (ok) {
                                    if (input.text.toString() == text) input.text.clear()
                                    toast("Accepted by desktop")
                                    load()
                                } else status.text = "Send unconfirmed. Check Google Messages before retrying."
                            }
                        }
                    }
                })
            }, size())
        }
        load()
    }
    private fun load() {
        val chat = thread
        val at = ++generation
        status.text = "Updating · RCS or SMS"
        worker.execute {
            val response = runCatching {
                if (chat == null) companion.request("chats").getJSONArray("chats")
                else companion.request("messages?chat=" + Uri.encode(chat)).getJSONArray("messages")
            }.getOrNull()
            host.runOnUiThread {
                if (at != generation || paused || host.isDestroyed) return@runOnUiThread
                if (response == null) {
                    status.text = "Could not update. Check the desktop, key and private connection."
                    return@runOnUiThread
                }
                render(response, chat)
            }
        }
    }
    private fun render(rows: JSONArray, chat: String?): Unit = with(host) {
        list.removeAllViews()
        status.text = if (rows.length() == 0) "No conversations or messages found" else "Google Messages · RCS or SMS"
        for (index in 0 until rows.length()) {
            val item = rows.optJSONObject(index) ?: continue
            if (chat == null) {
                val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                val name = item.optString("title").ifBlank { "Conversation" }
                list.addView(box().apply {
                    setPadding(dp(6),dp(8),dp(6),dp(8))
                    addView(label(name, 17).apply { maxLines = 1 })
                    addView(label(item.optString("preview"), 14, muted).apply { maxLines = 2 })
                    setOnClickListener { thread = id; chatTitle = name; show(panel) }
                }, size())
            } else {
                val mine = item.optBoolean("mine")
                val bubble = label(item.optString("text").ifBlank { "Attachment · open Google Messages" }).apply {
                    setPadding(dp(15),dp(10),dp(15),dp(10))
                    background = pill(if (mine) selected else soft, 18)
                    maxWidth = (resources.displayMetrics.widthPixels * .78f).toInt()
                }
                list.addView(bubble, LinearLayout.LayoutParams(-2,-2).apply {
                    gravity = if (mine) Gravity.END else Gravity.START
                    bottomMargin = dp(5)
                })
            }
        }
        if (chat != null) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }
}
