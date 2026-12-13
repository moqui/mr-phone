// Merge two reviewed personal cards only while their versions are current.
const cardService = "mr.phone.ContactServices."
spec({
    setup() {
        login("john.doe")
        ec.artifactExecution.disableAuthz()
    },
    cleanup() { ec.artifactExecution.enableAuthz() },
})
feature("Merge moves the email into the selected card and rejects stale input", {
    when() {
        const create = fields => call("mantle.party.ContactBookServices.create#PersonalContact",
            {firstName: "Maple", lastName: "Amberlake", ...fields}).partyId
        const partyId = create({contactNumber: "5550193"})
        const duplicateId = create({emailAddress: "maple@example.org"})
        const read = id => call(cardService + "get#PersonalCard", {partyId: id})
        const params = {partyId, duplicateId, version: read(partyId).version, duplicateVersion: read(duplicateId).version}
        const page = ec.screen.makeTest().rootScreen("component://mr-phone/screen/Contacts.xml").renderMode("html")
            .render("Card", {partyId, duplicateSearch: "Amberlake", lastStandalone: "-2"}, null)
        let stale = false
        try { call(cardService + "merge#PersonalCards", {...params, duplicateVersion: "old"}) }
        catch (err) { stale = String(err).includes("contact changed"); ec.message.clearErrors() }
        const before = read(partyId).cardText
        call(cardService + "merge#PersonalCards", params)
        const after = read(partyId).cardText
        return {stale, before, after, matches: String(page.output).includes("maple@example.org")}
    },
    then({stale, before, after, matches}) {
        matches == true
        stale == true
        before.includes("maple@example.org") == false
        after.includes("maple@example.org") == true
        after.includes("555") == true
    },
})
