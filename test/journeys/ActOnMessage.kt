package journeys

import journeys.Journey.Step
import journeys.Journey.check
import journeys.Journey.same
import org.moqui.mobile.Composer

/** Story ActOnMessage: the released message sheet (MessageActions.kt) on a carrier conversation's bubbles. */
object ActOnMessage {
    @JvmField val STEPS = arrayOf(
        Step("ca1hd Holding a message opens its sheet: the reactions, Review before sending as SMS, Reply and the text actions", "ca1hd"),
        Step("ca3rp Reply on a long message puts its first 96 characters between quotes in the draft", "ca3rp"),
    )

    private fun hold(chat: Composer, text: String) {
        val bubble = Device.find(chat.list) { it is android.widget.TextView && it.text.toString() == text }
            ?: throw Journey.Failed("No bubble '$text' in " + chat.list.words())
        check(bubble.performLongClick(), "the bubble takes a hold")
    }

    @JvmStatic fun ca1hd() {
        Device.ready()
        val chat = Composer(Device.home())
        chat.open("+15550100")
        chat.show(listOf(Triple(1L, "Ready?", 1), Triple(2L, "Almost", 2)))
        hold(chat, "Ready?")
        val words = Device.lastDialog().words()
        for (item in listOf("React: Like", "React: Love", "Choose another emoji", "Review before sending as SMS", "Reply",
                "Select more", "Forward text", "Select text", "Message details", "Share text", "Copy text"))
            check(words.contains(item), "the sheet offers $item: $words")
    }

    @JvmStatic fun ca3rp() {
        Device.ready()
        val chat = Composer(Device.home())
        chat.open("+15550100")
        val long = "0123456789".repeat(15)
        chat.show(listOf(Triple(1L, long, 1)))
        hold(chat, long)
        Device.tap(Device.lastDialog().view, "Reply")
        same("“" + long.take(96) + "…”\n", chat.input.text.toString(), "the draft")
    }
}
