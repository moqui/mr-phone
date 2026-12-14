package org.moqui.mobile

import android.app.AlertDialog
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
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

private const val READY = "From your desktop. Google Messages chooses RCS or SMS."
private const val ACCEPTED = "Accepted by your desktop"
private const val UNCONFIRMED = "Send not confirmed. Check Google Messages before you try again."

/** The optional desktop companion: existing Google Messages chats read and sent through the user's own computer. */
class LinkedMessages(private val host: PhoneHomeActivity, private val toPhone: () -> Unit) {
    private val companion = Companion(host)
    private val worker = Executors.newSingleThreadExecutor()
    private var generation = 0
    private var thread: String? = null
    private var chatTitle = ""
    private var sending = false
    private var paused = false
    private var replyField: android.widget.EditText? = null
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
    private fun guide() = host.open(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("https://github.com/moqui/mr-phone/tree/v0.1.8/companion")))
    private fun setup(): Unit = with(host) {
        val url = field("https://desktop.example.ts.net").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        val secret = field("Companion key").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        val form = box().apply {
            setPadding(dp(18),dp(8),dp(18),dp(8))
            addView(label("Enter your private desktop address and companion key. Never enter a Google password or Beeper token.", 14, muted).apply { setPadding(0,0,0,dp(8)) })
            addView(url, size().apply { bottomMargin = dp(8) })
            addView(secret, size())
        }
        val shown = dialog(AlertDialog.Builder(this).setTitle("Link your desktop")
            .setView(form).setNegativeButton("Cancel", null).setPositiveButton("Link", null), sensitive = true)
        shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {
                companion.save(url.text.toString().trim(), secret.text.toString().trim())
                shown.dismiss()
                show(panel)
            } catch (_: Exception) { toast("Check the HTTPS address and companion key.") }
        }
    }
    private fun unlink() = with(host) {
        if (!sending) dialog(AlertDialog.Builder(this).setTitle("Unlink your desktop?")
            .setMessage("Remove the saved companion key and discard local drafts on this phone.")
            .setNegativeButton("Cancel", null).setPositiveButton("Unlink") { _, _ ->
                drafts.clear()
                runCatching { companion.forget() }
                show(panel)
            })
    }
    private fun options(anchor: View) = with(host) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add("Setup guide").setOnMenuItemClickListener { guide(); true }
        if (companion.linked) menu.menu.add("Unlink desktop").setOnMenuItemClickListener { unlink(); true }
        IssueReport.add(host, menu)
        menu.show()
    }
    fun show(container: LinearLayout): Unit = with(host) {
        paused = false
        generation++
        panel = container
        panel.removeAllViews()
        val chat = thread
        val refresh = icon("Refresh", "Refresh") { if (!sending) load() }
        if (chat != null) panel.addView(threadBar(chatTitle, { back() }, refresh, reportMenu()), size())
        else {
            val more = icon("More", "Desktop options") {}.apply { setOnClickListener { options(it) } }
            if (companion.linked) chatsTop(panel, true, toPhone, {}, refresh, more)
            else chatsTop(panel, true, toPhone, {}, more)
        }
        if (!companion.linked) {
            welcome(panel, "Desktop", "Use your computer",
                "Link a computer that runs Beeper Desktop and the MR Phone companion. Then read and reply to your existing Google Messages chats here.",
                primary("Link desktop") { setup() },
                button("Setup guide") { guide() },
                "Beeper and the companion can read your messages. Keep Google Messages as your texting app. It can use SMS when RCS is unavailable.")
            return@with
        }
        status = caption(READY)
        panel.addView(status, size())
        list = box().apply { gravity = if (chat == null) Gravity.TOP else Gravity.BOTTOM; setPadding(dp(4), 0, dp(4), dp(8)) }
        scroll = ScrollView(this).apply { isFillViewport = true; addView(list); if (chat != null) followLatest() }
        panel.addView(scroll, size(0, 1f))
        if (chat != null) {
            val input = messageField("Message").apply {
                setText(drafts[chat].orEmpty())
                setSelection(length())
            }
            replyField = input
            val send = sendButton {}
            send.ready(input.text.isNotBlank())
            input.addTextChangedListener(object : android.text.TextWatcher {
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { drafts[chat] = s.toString() }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { send.ready(!s.isNullOrBlank()) }
            })
            send.setOnClickListener {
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
                                toast(if (ok) ACCEPTED else UNCONFIRMED)
                            } else if (ok) {
                                if (input.text.toString() == text) input.text.clear()
                                toast(ACCEPTED)
                                load()
                            } else status.text = UNCONFIRMED
                        }
                    }
                }
            }
            panel.addView(composer(input, send), size())
        }
        load()
    }
    private fun load() {
        val chat = thread
        val at = ++generation
        status.text = "Updating…"
        worker.execute {
            val response = runCatching {
                if (chat == null) companion.request("chats").getJSONArray("chats")
                else companion.request("messages?chat=" + Uri.encode(chat)).getJSONArray("messages")
            }.getOrNull()
            host.runOnUiThread {
                if (at != generation || paused || host.isDestroyed) return@runOnUiThread
                if (response == null) {
                    status.text = "Could not update. Check that the desktop is online, the key and the private connection."
                    return@runOnUiThread
                }
                render(response, chat)
            }
        }
    }
    private fun render(rows: JSONArray, chat: String?): Unit = with(host) {
        list.removeAllViews()
        status.text = READY
        if (rows.length() == 0) {
            list.gravity = Gravity.CENTER
            list.addView(empty(if (chat == null) "No conversations found on the desktop." else "No messages found in this chat."), size())
            return@with
        }
        list.gravity = if (chat == null) Gravity.TOP else Gravity.BOTTOM
        if (chat == null) {
            for (index in 0 until rows.length()) {
                val item = rows.optJSONObject(index) ?: continue
                val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                val name = item.optString("title").ifBlank { "Conversation" }
                list.addView(chatRow(name, ReactionText.preview(item.optString("preview")), "") { thread = id; chatTitle = name; show(panel) }, size())
            }
            return@with
        }
        val items = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.map {
            Bubble(it.optString("text").ifBlank { "Attachment. Open Google Messages to see it." }, it.optBoolean("mine"))
        }
        bubbles(list, items, chatTitle, replyField)
    }
}
