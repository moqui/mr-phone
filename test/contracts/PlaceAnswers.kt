package contracts

import fake.Phone
import journeys.Device
import journeys.Journey.Step
import journeys.Journey.same
import org.moqui.simdialer.SimCalls
import java.io.File

/**
 * Contract: what the released SimCalls.place answers for each state of the phone, and what the keypad then shows
 * (PhoneHomeActivity.call). The baseline is test/contracts/place-answers.txt, one line a case:
 * `<case> | <answer> | <keypad message, or - for none>`. A change of any answer or message fails until the owner
 * approves the new baseline.
 */
object PlaceAnswers {
    @JvmField val STEPS = arrayOf(Step("place-answers SimCalls.place answers and keypad messages match test/contracts/place-answers.txt", "check"))

    private class Case(val name: String, val number: String, val subId: Long, val setUp: (Phone) -> Unit)

    private val cases = listOf(
        Case("one SIM, placed", "5550100123", 1, {}),
        Case("no SIM line chosen", "5550100123", -1, {}),
        Case("SIM account gone", "5550100123", 9, {}),
        Case("Telecom refuses for permission", "5550100123", 1, { it.place = Phone.Place.SECURITY }),
        Case("Telecom fails", "5550100123", 1, { it.place = Phone.Place.ERROR }),
        Case("no Telecom", "5550100123", 1, { it.telecom = false }),
        Case("emergency, placed", "911", -1, {}),
        Case("emergency, refused, dialer opens", "911", -1, { it.place = Phone.Place.SECURITY }),
        Case("emergency, refused, no other dialer", "911", -1, { it.place = Phone.Place.SECURITY; it.dialers.clear(); it.systemDialer = null }),
        Case("emergency, no Telecom", "911", -1, { it.telecom = false }),
    )

    private fun run(case: Case, keypad: Boolean): String {
        Phone.now = Phone()
        Device.ready()
        case.setUp(Phone.now)
        if (!keypad) return org.json.JSONObject(SimCalls.place(android.content.Context(), case.number, case.subId)).let {
            "state=" + it.get("state") + " emergency=" + it.get("emergency") + " reason=" + it.get("reason")
        }
        if (case.subId != 1L && case.number != "911") return "n/a"
        Device.home().call(case.number)
        return Phone.now.toasts.joinToString(" / ").ifEmpty { "-" }
    }

    @JvmStatic fun check() {
        val actual = cases.map { "${it.name} | ${run(it, false)} | ${run(it, true)}" }
        val file = File(System.getProperty("journey.root"), "test/contracts/place-answers.txt")
        val expected = file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        if (expected != actual) {
            println("    actual:")
            actual.forEach { println("      $it") }
        }
        same(expected.joinToString("\n"), actual.joinToString("\n"), "the answers")
    }
}
