package journeys

import android.view.View
import journeys.Journey.Step
import journeys.Journey.check
import journeys.Journey.same
import org.moqui.mobile.Composer

/** Story SendText: a carrier conversation's composer, drafts and Send, as the released LocalChats thread() makes them. */
object SendText {
    @JvmField val STEPS = arrayOf(
        Step("cs1ty A draft in each of two conversations stays when switching between them", "cs1ty"),
        Step("cs3sd Send shows Sending SMS…, sends once, and clears the draft", "cs3sd"),
        Step("cs4fl A send that fails at once shows Could not send SMS. Draft kept., keeps the text, offers Send again, and sends nothing by itself", "cs4fl"),
        Step("cs5fd A failed text shows Failed · Check options; it opens Message not sent and Edit and retry, which puts the text in the draft unsent", "cs5fd"),
    )

    private const val TO = "+15550100"

    @JvmStatic fun cs1ty() {
        Device.ready()
        val chat = Composer(Device.home())
        chat.open(TO)
        chat.input.setText("See you at noon")
        chat.open("+15550199")
        same("", chat.input.text.toString(), "the other conversation's draft")
        chat.input.setText("Running late")
        chat.open(TO)
        same("See you at noon", chat.input.text.toString(), "the first draft")
        chat.open("+15550199")
        same("Running late", chat.input.text.toString(), "the second draft")
    }

    @JvmStatic fun cs3sd() {
        val phone = Device.ready()
        val chat = Composer(Device.home())
        chat.open(TO)
        chat.input.setText("On my way")
        chat.send.performClick()
        same("Sending SMS…", chat.status.text.toString(), "the status while it sends")
        check(!chat.input.isEnabled, "the composer waits while it sends")
        chat.worker.runAll()
        phone.drain()
        same(listOf("$TO: On my way"), phone.textsSent, "the texts sent")
        same("", chat.input.text.toString(), "the draft after the send")
        same(View.GONE, chat.status.visibility, "the status after the send")
    }

    @JvmStatic fun cs4fl() {
        val phone = Device.ready()
        phone.sendError = "Radio off"
        val chat = Composer(Device.home())
        chat.open(TO)
        chat.input.setText("On my way")
        chat.send.performClick()
        chat.worker.runAll()
        phone.drain()
        same("Could not send SMS. Draft kept.", chat.status.text.toString(), "the message")
        check(chat.status.isShown, "the message is shown")
        same("On my way", chat.input.text.toString(), "the text in the composer")
        check(chat.input.isEnabled && chat.send.isEnabled, "Send is ready again")
        // nothing is sent again by itself
        chat.worker.runAll()
        phone.elapse()
        same(1, phone.textsSent.size, "the sends")
    }

    @JvmStatic fun cs5fd() {
        val phone = Device.ready()
        val chat = Composer(Device.home())
        chat.open(TO)
        chat.show(listOf(Triple(1L, "Are you coming?", 1), Triple(2L, "See you at 6", 5)))
        val words = chat.list.words()
        check(words.contains("Failed · Check options"), "the failed text's line: $words")
        Device.tap(chat.list, "Failed · Check options")
        val sheet = Device.lastDialog()
        val sheetWords = sheet.words()
        check(sheetWords.contains("Message not sent"), "the sheet: $sheetWords")
        Device.tap(sheet.view, "Edit and retry")
        same("See you at 6", chat.input.text.toString(), "the draft")
        same(0, phone.textsSent.size, "texts sent")
        check(!sheet.isShowing, "the sheet closes")
    }
}
