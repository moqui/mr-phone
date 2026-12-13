// Phone-width launch pages, with the same account as the conversation walk.
feature("The phone inbox and contact book fit a narrow screen and load with the app grant", {
    when() {
        const page = browser.newPage({user: "phone.client.a", password: "PhoneClient1!!", viewport: {width: 390, height: 844}})
        const phone = page.goto("/phone")
        page.waitFor(() => document.querySelector(".record") || document.querySelector("#next")?.textContent === "Retry")
        const messages = page.text()
        const fits = page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth && Array.from(document.querySelectorAll("nav a")).every(link => link.getBoundingClientRect().right <= window.innerWidth))
        page.screenshot("inbox")
        const contacts = page.goto("/contacts")
        page.waitFor(() => document.querySelector('[role="status"]')?.textContent !== "Loading…")
        const people = page.text()
        page.screenshot("contacts")
        return {phone, contacts, messages, people, fits}
    },
    then({phone, contacts, messages, people, fits}) {
        phone.status == 200
        contacts.status == 200
        fits == true
        messages.includes("Phone Client B")
        messages.includes("Lunch at noon?")
        messages.includes("Your server can read these messages")
        people.includes("Add contact")
        people.includes("June")
    }
})
