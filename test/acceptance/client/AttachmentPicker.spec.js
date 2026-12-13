// No sending. Wait for both upload receipts before checking the draft.
let page
spec({
    setupSpec() {
        page = browser.newPage({user: "phone.client.a", password: "PhoneClient1!!", viewport: {width: 390, height: 844}, timeout: 5})
        page.allowProblems(/userPhoto\?userId=/)
        page.goto("/phone")
        page.click("a.record")
        page.locator(".m-chat-msg").first().waitFor()
    },
})
feature("A GIF and a contact stay in the draft until Send", {
    when() {
        page.click(".m-chat-attach")
        page.click('[data-attach="gif"]')
        page.click('.m-chat-gif[aria-label="love"]')
        page.waitFor(() => document.querySelector(".m-chat-composer")?.innerText.includes("love.gif"))
        page.click(".m-chat-attach")
        page.click('[data-attach="contact"]')
        page.getByText("june@example.org").first().click()
        page.waitFor(() => document.querySelectorAll(".m-chat-composer .q-chip").length === 2 &&
            !document.querySelector(".m-chat-composer .q-spinner"))
        const draft = page.evaluate(() => document.querySelector(".m-chat-composer").innerText)
        const messages = page.evaluate(() => document.querySelectorAll(".m-chat-msg").length)
        return {draft, messages}
    },
    then({draft, messages}) {
        draft.includes("love.gif")
        draft.includes("contact.vcf")
        messages == 1
    },
})
