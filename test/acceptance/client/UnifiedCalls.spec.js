feature("Calls has a missed filter and navigation in the same order as the Android app", {
    when() {
        const page = browser.newPage({user: "phone.client.a", password: "PhoneClient1!!", viewport: {width: 360, height: 800}, timeout: 4})
        page.goto("/phone?tab=calls")
        page.waitFor(() => document.querySelector('[role="status"]')?.textContent === "No calls yet.")
        page.click('a[href="#missed"]')
        page.waitFor(() => document.querySelector('[role="status"]')?.textContent === "No missed calls.")
        return page.evaluate(() => ({
            active: document.querySelector('footer a[aria-current="page"]').textContent,
            tabs: Array.from(document.querySelectorAll("footer a")).map(a => a.getAttribute("href")).join(" "),
            dial: document.querySelector("#keypad").getAttribute("href"),
            fits: document.documentElement.scrollWidth <= innerWidth
        }))
    },
    then({active, tabs, dial, fits}) {
        active == "Calls"
        tabs == "/phone /contacts /phone?tab=calls /qapps/phone/Calls/Dialer"
        dial == "/qapps/phone/Calls/Dialer"
        fits == true
    },
})
