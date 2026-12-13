// MR Phone's golden path in a browser (plans/initial-design.md §7, Walk): phone.client.a (PhoneClientFixtures, the app's group
// only) opens the conversation list at /qapps/phone, sees the conversation with Phone Client B, its network and who can read
// it, opens it (BasicComms' Chat under the app, one room), sends a message, reacts to B's message, and searches the room.
// The rules behind each step are the server spec's (PhoneConversations); this walk checks that the screens work together.
// Run: moqui test-client mr-phone --acceptance --serve --spec PhoneWalk
const PASSWORD = "PhoneClient1!!"
let page = null

spec({
    setupSpec() {
        page = browser.newPage({user: "phone.client.a", password: PASSWORD, timeout: 30})
        page.allowProblems(/userPhoto\?userId=/)
    }
})

feature("the list shows every conversation with its network and who can read it, and one opens", {
    when() {
        const listed = page.goto("/qapps/phone/Conversations")
        const listText = page.text()
        page.getByRole("link", {name: "Phone Client B"}).click()
        page.waitForURL(/\/qapps\/phone\/Chat\?/)
        page.locator(".m-chat-msg").first().waitFor()
        return {listed, listText, url: page.url(), roomText: page.text()}
    },
    then({listed, listText, url, roomText}) {
        listed.status == 200
        listText.includes("Phone Client B")
        listText.includes("MR Moqui")
        listText.includes("Your server can read these messages")
        url.includes("single=true")
        roomText.includes("Lunch at noon?")
    }
})

feature("a message sent shows in the room, and a reaction on B's message shows its chip", {
    when() {
        page.click(".m-chat-composer [contenteditable]")
        page.keyboard.type("See you there")
        page.click(".m-chat-composer .m-chat-send")
        page.waitFor(() => Array.from(document.querySelectorAll(".m-chat-msg")).some((el) => el.innerText.includes("See you there")))
        const theirs = page.locator(".m-chat-msg").getByText("Lunch at noon?")
        theirs.hover()
        page.getByRole("button", {name: /React with/}).first().click()
        const chip = page.waitFor(() => {
            const row = Array.from(document.querySelectorAll(".m-chat-msg")).find((el) => el.innerText.includes("Lunch at noon?"))
            const found = row && row.querySelector(".m-chat-reaction")
            return found ? found.innerText.trim() : null
        })
        return {chip}
    },
    then({chip}) {
        chip.length > 0
    }
})

feature("search in the room finds the message", {
    when() {
        page.getByRole("button", {name: "Search in the room"}).first().click()
        page.fill("input[name^=roomSearch]", "lunch")
        page.press("Enter")
        const hit = page.waitFor(() => {
            const items = Array.from(document.querySelectorAll(".q-item")).map((el) => el.innerText)
            return items.find((text) => text.includes("Lunch at noon?")) || null
        })
        return {hit}
    },
    then({hit}) {
        hit.includes("Phone Client B")
    }
})

feature("Back returns from the full-screen thread to the MR Phone conversation list", {
    when() {
        page.getByRole("button", {name: "Back to chats"}).first().click()
        page.waitForURL(/\/qapps\/phone\/Conversations/)
        page.getByRole("link", {name: "Phone Client B"}).first().waitFor()
        return {text: page.text()}
    },
    then({text}) {
        text.includes("Start chat")
        text.includes("Your server can read these messages")
    }
})
