// Exercise the same transitions and data the two installed applications use.
const root = "component://mr-phone/screen/Contacts.xml"
const book = "mantle.party.ContactBookServices."
const cards = "mr.phone.ContactServices."
spec({
    setup() {
        login("john.doe")
        ec.artifactExecution.disableAuthz()
    },
    cleanup() { ec.artifactExecution.enableAuthz() },
})
function render(path, params, method) {
    const page = ec.screen.makeTest().rootScreen(root).renderMode("html")
        .render(path, Object.assign({lastStandalone: "-2"}, params), method || null)
    if (page.errorMessages?.length) throw Error(Array.from(page.errorMessages).join(" | "))
    return String(page.output || "")
}
feature("Add a personal contact, find the card, star it, group it and edit the same CardDAV record", {
    when() {
        const firstName = "JuniperCard"
        render("Add/create", {firstName, lastName: "Wren", emailAddress: "wren@example.org", contactNumber: "5550183"}, "post")
        const contactBookId = call(book + "ensure#UserDefaultContactBook", {}).contactBookId
        const find = extra => call(book + "find#ContactBookParties", {contactBookId, text: firstName, ...extra}).contactList
        const partyId = find({})[0].partyId
        render("People/favorite", {partyId, starred: "Y"}, "post")
        render("Card/group", {partyId, groupName: "Friends"}, "post")
        const starred = find({favoritesOnly: true})[0]
        const people = render("People", {searchText: firstName})
        const detail = render("Card", {partyId})
        const before = call(cards + "get#PersonalCard", {partyId})
        render("Card/save", {partyId, version: before.version, cardText: before.cardText.replace("wren@example.org", "new@example.org")}, "post")
        const after = call(cards + "get#PersonalCard", {partyId})
        return {starred, people, detail, after, before}
    },
    then({starred, people, detail, after, before}) {
        starred.groupList[0].groupName == "Friends"
        people.includes("JuniperCard") == true
        detail.includes("wren@example.org") == true
        after.cardText.includes("new@example.org") == true
        after.objectName == before.objectName
    },
})
