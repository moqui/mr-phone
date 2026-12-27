// History stores the folder only. Only the host can keep account lists for offline use.
(() => {
    const contacts = location.pathname.replace(/\/$/, "") === "/contacts"
    const calls = !contacts && new URLSearchParams(location.search).get("tab") === "calls"
    const chats = !contacts && !calls
    const view = contacts ? "contacts" : "phone"
    const find = selector => document.querySelector(selector)
    const list = find("ol")
    const status = find('[role="status"]')
    const next = find("#next")
    const input = find("input")
    const filters = calls ? {all: "All", missed: "Missed"} : contacts ? {all: "All", favorites: "Favorites"} :
        {all: "All", ...(window.moquiDesktop?.sim?.threads ? {sms: "SMS"} : {}), unread: "Unread", archived: "Archived", spam: "Spam"}
    const node = (tag, text, cls) => {
        const element = document.createElement(tag)
        element.textContent = text || ""
        if (cls) element.className = cls
        return element
    }
    const dialer = "/qapps/phone/Calls/Dialer"
    const numberOf = value => {
        const clean = String(value || "").replace(/[\s().-]/g, "")
        return /^\+?\d{1,20}$/.test(clean) ? clean : ""
    }
    const host = window.moquiDesktop
    const sheet = find("#textLine")
    const recipient = find("#recipient")
    const lineStatus = find("#lineStatus")
    const lines = find("#lines")
    const system = find("#systemText")
    let generation = 0
    function busy(disabled) {
        recipient.disabled = system.disabled = disabled
        for (const button of lines.children) button.disabled = disabled
    }
    function clearSheet() {
        generation++
        recipient.value = lineStatus.textContent = ""
        lines.replaceChildren()
        busy(false)
    }
    sheet.onclose = clearSheet
    find("#cancelText").onclick = () => sheet.close()
    find("#newText").hidden = !chats
    find("#newText").onclick = () => chooseLine("")
    system.onclick = () => draft(null)
    async function chooseLine(number) {
        clearSheet()
        const current = generation
        recipient.value = number
        sheet.showModal()
        if (number) system.focus()
        else recipient.focus()
        try {
            // This request never includes the recipient or any device messages.
            const response = await fetch("/phone/lines", {cache: "no-store", redirect: "error"})
            if (!response.ok) throw Error()
            const data = await response.json()
            if (current !== generation || !sheet.open) return
            for (const line of data.lines) {
                const button = node("button", line.label + " · " + line.number)
                button.type = "button"
                button.disabled = system.disabled
                button.onclick = () => draft(line.number)
                lines.append(button)
            }
        } catch {
            if (current === generation) lineStatus.textContent = "Connected numbers are unavailable."
        }
    }
    async function draft(from) {
        if (system.disabled || !sheet.open) return
        const to = numberOf(recipient.value)
        if (!to) {
            lineStatus.textContent = "Enter a phone number, including the country code for international texts."
            recipient.focus()
            return
        }
        const current = generation
        busy(true)
        lineStatus.textContent = ""
        try {
            if (from === null) {
                // Android resolves the current default on each tap. Only the number leaves this page.
                if (window.moquiDesktop?.openExternal) await window.moquiDesktop.openExternal("smsto:" + to)
                else location.assign("sms:" + to)
                if (current === generation) sheet.close()
                return
            }
            const response = await fetch("/phone/draft", {method: "POST", redirect: "error",
                body: new URLSearchParams({textFrom: from, textTo: to,
                    moquiSessionToken: find('meta[name="moquiSessionToken"]').content})})
            if (!response.ok) throw Error()
            const {room} = await response.json()
            if (!room) throw Error()
            if (current === generation && sheet.open)
                location.assign("/qapps/phone/Chat?single=true&inbox=mobile&chatRoomId=" + encodeURIComponent(room))
        } catch {
            if (current === generation) lineStatus.textContent = from === null ?
                "Choose a default SMS app in Android settings and try again." :
                "Could not open this line. Check your number and connection. Nothing was sent."
        } finally {
            if (current === generation) busy(false)
        }
    }
    // The standalone page has no access to the device's private SMS or calls database.
    function inShell(link, path) {
        if (!host?.openInShell) return
        link.onclick = async event => {
            event.preventDefault()
            let root = "/qapps/BasicComms"
            try {
                const config = await (await fetch("/qapps/clientConfig", {cache: "no-store"})).json()
                if (config.calls?.appRoot) root = config.calls.appRoot.replace(/\/$/, "")
            } catch { /* Use the default mount if offline. */ }
            try { await host.openInShell(root + path) }
            catch { status.textContent = "Could not open device tools. Sign in again or check the server settings." }
        }
    }
    inShell(find("#deviceChats"), "/Chat")
    const keypad = find("#keypad")
    if (keypad) inShell(keypad, "/Calls/Dialer")
    else if (calls) inShell(find("#compose"), "/Calls/Dialer")
    function quickActions(li, item, name) {
        const number = numberOf(item.phone)
        if (!number) return
        const buttons = find("#actions").content.cloneNode(true)
        const text = buttons.querySelector(".text-action")
        text.onclick = () => chooseLine(number)
        text.setAttribute("aria-label", "Text " + name)
        const phone = buttons.querySelector(".call-action")
        phone.href = dialer + "?number=" + encodeURIComponent(number)
        inShell(phone, "/Calls/Dialer?number=" + encodeURIComponent(number))
        phone.setAttribute("aria-label", "Open dialer for " + name)
        li.append(buttons)
    }

    // Route 401/403 auth expiry through the shared shell sign-in bridge before fallback.
    let signInRequested = false
    function requestSignIn() {
        const fn = window.moquiDesktop?.requireSignIn
        if (typeof fn !== "function") return false
        if (signInRequested) return true
        signInRequested = true
        const returnPath = (location.pathname || "/") + (location.hash || "")
        Promise.resolve(fn({ reason: "session_expired", returnPath })).catch(() => { signInRequested = false })
        return true
    }

    // Merge SIM and account history on the phone. Only the date cursor goes back to the server.
    async function recentCalls(before, signal, saved, denied) {
        const sim = window.moquiDesktop?.sim
        let serverCalls = [], offline = false, fromStore = false
        try {
            const response = await fetch("/phone/rows?view=calls&beforeDate=" + (before || ""), {
                signal, cache: "no-store", headers: saved ? {"X-Moqui-Saved": "1"} : {}
            })
            if (response.status === 401 || response.status === 403) {
                requestSignIn()
                denied?.()
            }
            if (!response.ok) throw Error()
            signInRequested = false
            fromStore = saved || !!response.headers?.get("X-Moqui-Offline")
            serverCalls = (await response.json()).calls
            if (!Array.isArray(serverCalls)) throw Error()
        } catch (error) {
            if (!sim?.callLog || signal.aborted) throw error
            serverCalls = []
            offline = true
        }
        let merged
        if (sim?.callLog) {
            try { merged = await sim.callLog({serverCalls, before: before || null, limit: 30, markSeen: false}) }
            catch (error) { if (offline) throw error }
        }
        if (offline && !Array.isArray(merged?.calls)) throw Error()
        const rows = merged?.calls || serverCalls.map(c => ({
            name: c.otherNames?.join(", "), number: c.otherNumberList?.length === 1 ? c.otherNumberList[0] : "",
            time: c.startedDate, outcome: c.outcome, room: c.chatRoomId, direction: c.role === "caller" ? "out" : "in"
        }))
        let names = {}
        const numbers = rows.map(c => c.number).filter(Boolean)
        if (numbers.length && window.moquiDesktop?.contactNames) {
            try { names = await window.moquiDesktop.contactNames(numbers) || {} } catch { /* Use the name from history. */ }
        }
        const cursor = merged?.calls ? merged.before : rows.length === 30 && rows.at(-1).time
        return {offline, fromStore, cursor: cursor && (!before || +cursor < +before) ? cursor : null, rows: rows.map(c => {
            const missed = c.outcome === "missed"
            const label = missed ? "Missed" : c.outcome === "declined" ? "Declined" :
                c.outcome === "blocked" ? "Blocked" : c.direction === "out" ? "Outgoing" : "Incoming"
            const date = new Date(Number(c.time))
            return {name: names[c.number] || c.name || c.number || "Unknown caller", phone: c.number, room: c.room,
                missed, preview: label + (c.count > 1 ? " (" + c.count + ")" : ""),
                time: c.time && !isNaN(date) ? date.toLocaleString([], {month: "short", day: "numeric", hour: "numeric", minute: "2-digit"}) : ""}
        })}
    }

    if (calls) {
        find("#manage").href = "/qapps/phone/Calls/History"
        find("#manage").setAttribute("aria-label", "Manage calls")
        find("#filter").setAttribute("aria-label", "Call settings")
        find("#tools").hidden = false
        find("form").hidden = true
        const compose = find("#compose")
        if (keypad) compose.hidden = true
        else {
            // Keep the dialer reachable on cached pages with three tabs.
            compose.href = dialer
            compose.textContent = "Dial pad"
            compose.className = "dial"
        }
    }
    if (contacts) {
        find("h1").textContent = "Contacts"
        input.placeholder = "Find a name, number or email"
        find("#manage").setAttribute("aria-label", "Manage contacts")
        find("#filter").setAttribute("aria-label", "Filter contacts")
        find("#manage").href = "/qapps/contacts/People"
        find("#compose").href = "/qapps/contacts/Add"
        find("#compose").textContent = "Add contact"
    }
    find('footer a[href="/' + (calls ? "phone?tab=calls" : view) + '"]').setAttribute("aria-current", "page")
    for (const [key, label] of Object.entries(filters)) {
        const link = node("a", label)
        link.href = "#" + key
        find("nav").append(link)
    }
    function showFilters(open) {
        find("#folders").hidden = chats && !filters.sms && !open
        find("#extras").hidden = !open
        find("#filter").setAttribute("aria-expanded", String(open))
        find("#deepSearch").hidden = !chats || !open || location.hash === "#sms"
    }
    find("#deviceChats").hidden = !chats || !host?.openInShell
    if (contacts) {
        find("#options").href = "/qapps/contacts/People"
        find("#options").textContent = "Groups and import"
    }
    if (calls) find("#options").href = "/qapps/phone/Settings/Phone"
    showFilters(false)
    if (window.moquiIssueReport?.postMessage) {
        find("#issueReport").hidden = false
        find("#issueReport").onclick = () => { showFilters(false); window.moquiIssueReport.postMessage("open") }
    }
    find("#filter").onclick = () => showFilters(find("#extras").hidden)
    input.onfocus = () => showFilters(true)
    // Device-only searches never go to the account server.
    async function deviceMessages() {
        const host = window.moquiDesktop
        const state = await host.sim.state()
        if (!state?.sms?.held) return null
        const result = await host.sim.threads({limit: 200})
        const threads = Array.isArray(result) ? result : result?.threads
        if (!Array.isArray(threads)) throw Error()
        const visible = threads.filter(t => t.threadId != null && !t.blocked)
        const numbers = [...new Set(visible.flatMap(t => t.numbers || [t.key]).filter(Boolean))]
        const names = Object.create(null)
        if (host.contactNames) {
            for (let i = 0; i < numbers.length; i += 50) {
                try { Object.assign(names, await host.contactNames(numbers.slice(i, i + 50))) }
                catch { break }
            }
        }
        return visible.sort((a, b) => b.date - a.date).map(t => {
            const keys = t.numbers?.length ? t.numbers : [t.key || ""]
            const name = keys.map(k => names[k] || k.replace(/^x:/, "")).join(", ")
            return {name, room: "sim:" + t.threadId, preview: t.snippet, unread: t.unreadCount,
                time: new Date(Number(t.date)).toLocaleDateString([], {month: "short", day: "numeric"}),
                network: "SMS / MMS", readers: "Carrier · No end-to-end encryption", numbers: keys.join(" ")}
        }).filter(t => !query || [t.name, t.numbers, t.preview].join(" ").toLowerCase().includes(query.toLowerCase()))
    }

    function row(item) {
        const li = node("li")
        const name = item.name || item.phone || item.email || "Unknown"
        const link = node(item.partyId || item.room || calls ? "a" : "div", "", "record")
        if (calls) {
            link.href = numberOf(item.phone) ? dialer + "?number=" + encodeURIComponent(numberOf(item.phone)) : "/qapps/phone/Calls/History"
            if (!item.room && numberOf(item.phone)) inShell(link, "/Calls/Dialer?number=" + encodeURIComponent(numberOf(item.phone)))
            if (item.missed) li.className = "missed"
        }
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
        if (chats) body.append(node("small", [item.network, item.readers].filter(Boolean).join(" · "), "access"))
        link.append(avatar, body)
        if (item.unread) {
            const badge = node("span", String(item.unread), "badge")
            badge.setAttribute("aria-label", item.unread + " unread")
            link.append(badge)
        }
        li.append(link)
        if (contacts || (calls && !item.room)) quickActions(li, item, name)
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
        if (chats && !filters.sms && folder !== "all") showFilters(true)
        if (chats) {
            input.placeholder = folder === "sms" ? "Search recent device texts" : "Search conversations"
            find("#deepSearch").hidden = folder === "sms" || find("#extras").hidden
        }
        find("h1").textContent = calls ? "Calls" : contacts ? "Contacts" : folder === "all" ? "Chats" : filters[folder]
        find("#archive").hidden = true
        if (!index) { page = 0; list.replaceChildren() }
        next.hidden = true
        status.textContent = "Loading…"
        // Read the first saved page while the live request runs. An old read must never win.
        let finished = false, preview = false
        const current = () => pending === request
        const savedFirst = host?.savedReads && !query && !index
        const showPreview = items => {
            if (finished || !current() || !items.length) return
            list.append(...items.map(row))
            preview = true
            status.textContent = "Saved on this device · Checking for updates…"
        }
        try {
            if (folder === "sms") {
                const rows = await deviceMessages()
                if (pending !== request) return
                if (!rows) {
                    status.textContent = "Make MR Phone your default SMS app to see device texts."
                    showFilters(true)
                } else {
                    list.append(...rows.map(row))
                    status.textContent = rows.length ? "" : query ? "No recent texts match." : "No device texts yet."
                }
                return
            }
            if (calls) {
                const filter = rows => rows.filter(item => folder !== "missed" || item.missed)
                if (savedFirst) recentCalls(index, request.signal, true)
                    .then(result => showPreview(filter(result.rows))).catch(() => {})
                const result = await recentCalls(index, request.signal, false, () => {
                    if (!current()) return
                    finished = true
                    preview = false
                    list.replaceChildren()
                })
                if (!current()) return
                finished = true
                if (preview) list.replaceChildren()
                page = index
                const shown = filter(result.rows)
                list.append(...shown.map(row))
                status.textContent = result.offline ? "Showing device calls only." : result.fromStore ? "Offline · Saved calls" : list.children.length ? "" :
                    result.cursor ? "No matches on this page." : folder === "missed" ? "No missed calls." : "No calls yet."
                next.hidden = !result.cursor
                next.textContent = "Show earlier calls"
                next.onclick = () => load(result.cursor)
                return
            }
            const params = new URLSearchParams({view, folder, pageIndex: index, searchText: query})
            const url = "/" + view + "/rows?" + params
            const options = {cache: "no-store", signal: request.signal}
            if (savedFirst) fetch(url, {...options, headers: {"X-Moqui-Saved": "1"}})
                .then(response => response.ok ? response.json() : null)
                .then(data => { if (Array.isArray(data?.rows)) showPreview(data.rows) }).catch(() => {})
            const response = await fetch(url, options)
            if (!current()) return
            if (!response.ok) {
                if (response.status === 401 || response.status === 403) {
                    requestSignIn()
                    preview = false
                    list.replaceChildren()
                }
                throw Error()
            }
            signInRequested = false
            const result = await response.json()
            if (!current()) return
            finished = true
            const items = result.rows.map(row)
            if (preview) list.replaceChildren()
            list.append(...items)
            page = index
            status.textContent = response.headers?.get("X-Moqui-Offline") ? "Offline · Saved list" : list.children.length ? "" : query ? "No matches." : contacts ? "No contacts here yet." : "No conversations here."
            next.hidden = index >= result.last
            find("#archive").hidden = contacts || !next.hidden || folder !== "all" || !!query
            next.textContent = "Show more"
            next.onclick = () => load(page + 1)
        } catch {
            if (pending !== request) return
            finished = true
            status.textContent = preview ? "Offline · Saved list" : "Could not load the list."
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
    if (chats && (nativeShare || navigator.share)) {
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
    window.addEventListener("hashchange", () => {
        // Never reuse a local SMS search in a server-backed tab.
        input.value = query = ""
        load(0)
    })
    document.addEventListener("visibilitychange", () => {
        if (!document.hidden && !handoff.open && !page) load(0)
    })
    window.addEventListener("online", () => {
        if (!document.hidden && !handoff.open && !page && !sheet.open) load(0)
    })
    window.addEventListener("pageshow", () => {
        if (chats && location.hash.startsWith("#text=")) {
            const number = new URLSearchParams(location.hash.slice(1)).get("text")
            history.replaceState(history.state, "", location.pathname + location.search)
            chooseLine(numberOf(number))
        }
        return load(0)
    })
    window.addEventListener("pagehide", () => {
        pending?.abort()
        pending = null
        if (sheet.open) sheet.close()
        if (handoff.open) handoff.close()
        list.replaceChildren()
    })
})()
