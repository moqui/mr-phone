// Keep private content in memory. History stores the folder only.
(() => {
    const contacts = location.pathname.replace(/\/$/, "") === "/contacts"
    const view = contacts ? "contacts" : "phone"
    const find = selector => document.querySelector(selector)
    const list = find("ol")
    const status = find('[role="status"]')
    const next = find("#next")
    const input = find("input")
    const filters = contacts ? {all: "All", favorites: "Favorites"} :
        {all: "All", unread: "Unread", archived: "Archived", spam: "Spam"}
    const node = (tag, text, cls) => {
        const element = document.createElement(tag)
        element.textContent = text || ""
        if (cls) element.className = cls
        return element
    }
    if (contacts) {
        document.title = "MR Contacts"
        find("h1").textContent = "Contacts"
        find("link[rel=icon]").href = find("#identity").src = "/mr-phone/contacts-e-ledger.svg"
        input.placeholder = "Find a name, number or email"
        find("#manage").setAttribute("aria-label", "Manage contacts")
        find("#filter").setAttribute("aria-label", "Filter contacts")
        find("#manage").href = "/qapps/contacts/People"
        find("#compose").href = "/qapps/contacts/Add"
        find("#compose").textContent = "Add contact"
    }
    find('footer a[href="/' + view + '"]').setAttribute("aria-current", "page")
    for (const [key, label] of Object.entries(filters)) {
        const link = node("a", label)
        link.href = "#" + key
        find("nav").append(link)
    }
    function showFilters(open) {
        find("#folders").hidden = !open
        find("#filter").setAttribute("aria-expanded", String(open))
        find("#deepSearch").hidden = contacts || !open
    }
    find("#filter").onclick = () => showFilters(find("#folders").hidden)
    input.onfocus = () => showFilters(true)
    function row(item) {
        const li = node("li")
        const name = item.name || item.phone || item.email || "Unknown"
        const link = node(item.partyId || item.room ? "a" : "div", "", "record")
        if (item.partyId) link.href = "/qapps/contacts/Card?partyId=" + encodeURIComponent(item.partyId)
        if (item.room) link.href = "/qapps/phone/Chat?single=true&inbox=mobile&chatRoomId=" + encodeURIComponent(item.room)
        const initial = Array.from(name.trim())[0] || "?"
        const avatar = node("span", initial.toLocaleUpperCase(), "avatar hue" + initial.codePointAt(0) % 5)
        avatar.setAttribute("aria-hidden", "true")
        const body = node("span", "", "body")
        const title = node("span", "", "title")
        title.append(node("strong", name), node("small", item.favorite ? "★" : item.time))
        const prefix = name + ": "
        const preview = item.preview?.startsWith(prefix) ? item.preview.slice(prefix.length) : item.preview
        body.append(title, node("span", contacts ? item.phone || item.email : preview, "preview"))
        if (!contacts) body.append(node("small", [item.network, item.readers].filter(Boolean).join(" · "), "access"))
        link.append(avatar, body)
        if (item.unread) {
            const badge = node("span", String(item.unread), "badge")
            badge.setAttribute("aria-label", item.unread + " unread")
            link.append(badge)
        }
        li.append(link)
        return li
    }
    let pending, query = "", page = 0
    async function load(index) {
        pending?.abort()
        const request = pending = new AbortController()
        const hash = location.hash.slice(1)
        const folder = Object.hasOwn(filters, hash) ? hash : "all"
        for (const link of document.querySelectorAll("nav a"))
            link.setAttribute("aria-current", link.hash === "#" + folder ? "page" : "false")
        if (folder !== "all") showFilters(true)
        find("h1").textContent = folder === "all" ? (contacts ? "Contacts" : "Chats") : filters[folder]
        find("#archive").hidden = true
        if (!index) list.replaceChildren()
        next.hidden = true
        status.textContent = "Loading…"
        try {
            const params = new URLSearchParams({view, folder, pageIndex: index, searchText: query})
            const response = await fetch("/" + view + "/rows?" + params, {cache: "no-store", signal: request.signal})
            if (!response.ok) throw Error()
            const result = await response.json()
            if (pending !== request) return
            list.append(...result.rows.map(row))
            page = index
            status.textContent = list.children.length ? "" : query ? "No matches." : contacts ? "No contacts here yet." : "No conversations here."
            next.hidden = index >= result.last
            find("#archive").hidden = contacts || !next.hidden || folder !== "all" || !!query
            next.textContent = "Show more"
            next.onclick = () => load(page + 1)
        } catch {
            if (pending !== request) return
            status.textContent = "Could not load the list."
            next.hidden = false
            next.textContent = "Retry"
            next.onclick = () => load(index)
        }
    }
    find("form").onsubmit = event => {
        event.preventDefault()
        query = input.value.trim()
        load(0)
    }
    input.onsearch = () => {
        if (!input.value && query) { query = ""; load(0) }
    }
    // Start with an empty draft. Never pass an existing thread, recipient, or message to the chooser.
    const handoff = find("#handoff")
    const message = handoff.querySelector("textarea")
    const choose = find("#chooseApp")
    const nativeShare = window.moquiDesktop?.share
    if (!contacts && (nativeShare || navigator.share)) {
        find("#otherApp").hidden = false
        find("#otherApp").onclick = () => { handoff.showModal(); message.focus() }
        find("#dismiss").onclick = () => handoff.close()
        handoff.onclose = () => {
            message.value = ""
            choose.disabled = true
            find("#shareError").textContent = ""
        }
        message.oninput = () => { choose.disabled = !message.value.trim() }
        choose.onclick = async () => {
            const text = message.value.trim()
            if (!text) return
            choose.disabled = true
            try {
                if (nativeShare) await nativeShare({text})
                else await navigator.share({text})
                handoff.close()
            } catch (error) {
                if (error.name !== "AbortError") find("#shareError").textContent = "Could not open the app chooser. Try again."
                choose.disabled = !message.value.trim()
            }
        }
    }
    window.addEventListener("hashchange", () => load(0))
    window.addEventListener("pageshow", () => load(0))
    window.addEventListener("pagehide", () => {
        pending?.abort()
        pending = null
        if (handoff.open) handoff.close()
        list.replaceChildren()
    })
})()
