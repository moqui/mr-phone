// Simulate the Android compose boundary. This spec never invokes a real SMS handler.
feature("Choose a text route without transmitting a draft", {
    when() {
        const page = browser.newPage({user: "phone.client.a", password: "PhoneClient1!!", viewport: {width: 360, height: 800}, timeout: 5})
        page.goto("/phone")
        page.evaluate(() => {
            window.moquiDesktop = {openExternal: async uri => { window.composeUri = uri }}
        })
        page.click("#newText")
        page.fill("#recipient", "123?body=test")
        page.click("#systemText")
        const blocked = page.evaluate(() => !window.composeUri && document.querySelector("#textLine").open)
        page.fill("#recipient", "+1 (202) 555-0141")
        const fits = page.evaluate(() => document.querySelector("#textLine").scrollWidth <= innerWidth)
        page.click("#systemText")
        page.waitFor(() => !document.querySelector("#textLine").open)
        const uri = page.evaluate(() => window.composeUri)
        const lines = page.evaluate(async () => {
            const result = await fetch("/phone/lines")
            return result.ok && Array.isArray((await result.json()).lines)
        })
        return {blocked, fits, uri, lines}
    },
    then({blocked, fits, uri, lines}) {
        blocked == true
        fits == true
        uri == "smsto:+12025550141"
        lines == true
    },
})
