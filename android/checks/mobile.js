const source = new TextDecoder().decode(imports.gi.GLib.file_get_contents("icons/mobile.js")[1])
const html = new TextDecoder().decode(imports.gi.GLib.file_get_contents("screen/Mobile/index.html.fancy")[1])
const nav = html.split("<footer")[1].split("</footer>")[0]
const tabs = Array.from(nav.matchAll(/<\/svg>([^<]+)<\/a>/g), m => m[1])
if (tabs.join(",") !== "Chats,Contacts,Calls,Keypad") throw Error("mobile tab order")

async function run(mode) {
  const els = {},
    events = {},
    requests = []
  const hold = mode.startsWith("saved")
  let release, painted
  const live = new Promise(resolve => { release = resolve })
  const preview = new Promise(resolve => { painted = resolve })
  function el() {
    return {
      children: [],
      value: "",
      focus() {},
      showModal() {
        this.open = true
      },
      close() {
        this.open = false
        this.onclose?.()
      },
      append(...a) {
        this.children.push(...a)
        if (this === els.ol) painted()
      },
      replaceChildren() {
        this.children = []
      },
      setAttribute(k, v) {
        this[k] = v
      },
      querySelector: get,
      content: { cloneNode: () => el() },
    }
  }
  function get(s) {
    return (els[s] ??= el())
  }
  const reports = []
  const win = {
    moquiIssueReport: {postMessage: (...args) => reports.push(args)},
    moquiDesktop: {
      contactNames: async () => ({ "+15551234": "Zoe" }),
      sim: {
        state: async () => ({ sms: { held: true } }),
        threads: async () => [
          { threadId: 5, key: "+15551234", snippet: "hello" },
          { blocked: true, threadId: 7 },
        ],
        callLog: async () => ({
          calls: [
            { time: 12640000, outcome: "missed", number: "+15551234" },
            { time: 12400000, outcome: "placed" },
          ],
        }),
      },
    },
    addEventListener(k, f) {
      events[k] = f
    },
  }
  const callView = mode === "calls" || mode === "savedCallsRefused"
  const loc = {
    pathname: mode === "texts" || callView ? "/phone" : "/contacts",
    hash: mode === "texts" ? "#sms" : mode === "calls" ? "#missed" : "",
    search: callView ? "?tab=calls" : "",
  }
  const doc = { querySelector: get, querySelectorAll: () => [], createElement: el, addEventListener() {} }
  class Params {
    constructor(p) {
      this.p = p
    }
    get(k) {
      return this.p.split("=")[1]
    }
    toString() {
      return JSON.stringify(this.p)
    }
  }
  class Controller {
    abort() {}
  }

  const opened = [],
    external = []
  if (!["texts", "calls", "contacts"].includes(mode))
    win.moquiDesktop = {
      openExternal: async (url) => {
        if (mode === "unavailable") throw Error()
        external.push(url)
      },
      openInShell: async (path) => opened.push(path),
    }
  win.moquiDesktop.savedReads = hold
  loc.assign = (url) => opened.push(url)
  const fetch = async (url, options) => {
    requests.push({ url, options })
    if (hold && !options.headers?.["X-Moqui-Saved"]) {
      await live
      if (mode.endsWith("Refused")) return {ok: false, status: 403}
      if (mode === "savedDown") throw Error("Offline")
    }
    return {
      ok: mode !== "denied" || url !== "/phone/draft",
      json: async () => ({
        lines: [{ number: "+15551111", label: "JMP" }],
        room: "my/example",
        calls: [{otherNames:["Zoe"], otherNumberList:["+15551234"], startedDate:123456, outcome:"missed"}],
        rows: [{ name: "Zoe", phone: "+1 555 1234", partyId: "one" }],
        last: 0,
      }),
    }
  }
  Function(
    "document",
    "window",
    "navigator",
    "location",
    "URLSearchParams",
    "AbortController",
    "fetch",
    source,
  )(doc, win, {}, loc, Params, Controller, fetch)
  get("#issueReport").onclick()
  if (JSON.stringify(reports) !== '[["open"]]' || !get("#extras").hidden) throw Error("Invalid report payload")
  const openedPage = events.pageshow()
  if (hold) {
    await preview
    if (get("ol").children.length !== 1 || requests.length !== 2 || requests[0].options.headers["X-Moqui-Saved"] !== "1")
      throw Error("Did not show a saved row with live fetch blocked")
    release()
    await openedPage
    if (get("ol").children.length !== (mode.endsWith("Refused") ? 0 : 1)) throw Error("Wrong rows after refresh")
    if (mode === "savedDown" && !get('[role="status"]').textContent.includes("Offline")) throw Error("No offline status")
    print(mode + " passed")
    return
  }
  await openedPage
  if (mode === "keypad") {
    await get("#keypad").onclick({preventDefault() {}})
    if (opened.length !== 1 || opened[0] !== "/qapps/BasicComms/Calls/Dialer" || external.length)
      throw Error("wrong keypad route")
    print("keypad passed")
    return
  }
  let rows = get("ol").children
  if (rows.length !== 1)
    throw Error(mode + " row count " + rows.length + " " + get('[role="status"]').textContent)
  if (mode === "texts") {
    if (requests.length || !rows[0].children[0].href.endsWith("sim%3A5")) throw Error("device route")
    get("input").value = "local-private"
    get("form").onsubmit({ preventDefault() {} })
    loc.hash = "#all"
    events.hashchange()
    if (requests.length !== 1 || requests[0].url.includes("local-private")) throw Error("query leaked")

    print(mode + " passed")
    return
  }
  if (!get(".call-action").href.endsWith("?number=%2B15551234")) throw Error("wrong call action")
  if (mode === "calls" && rows[0].className !== "missed") throw Error("missed filter")
  await get(".text-action").onclick()
  if (mode === "calls" || mode === "contacts") {
    if (get("#recipient").value !== "+15551234") throw Error("wrong text action")
    print(mode + " passed")
    return
  }
  if (get("#recipient").value !== "+15551234" || requests.at(-1).url !== "/phone/lines")
    throw Error("bad recipient")
  if (mode === "malformed") get("#recipient").value = "123?body=a"
  if (mode === "jmp" || mode === "denied") {
    await get("#lines").children[0].onclick()
    const r = requests.at(-1)
    if (
      r.url !== "/phone/draft" ||
      r.options.method !== "POST" ||
      r.options.body.p.textFrom !== "+15551111" ||
      external.length
    )
      throw Error("line")
    if (mode === "denied" ? opened.length || !get("#textLine").open : !opened[0].endsWith("my%2Fexample"))
      throw Error("draft")
  } else {
    await get("#systemText").onclick()
    if (mode === "default" ? external[0] !== "smsto:+15551234" : external.length || !get("#textLine").open)
      throw Error("external")
    if (opened.length || requests.some((x) => x.url === "/phone/draft")) throw Error("fallback")
  }
  print(mode + " passed")
}
const loop = new imports.gi.GLib.MainLoop(null, false)
let failed = false
Promise.all(["keypad", "savedLive", "savedRefused", "savedCallsRefused", "savedDown", "texts", "calls", "contacts", "default", "malformed", "unavailable", "jmp", "denied"].map(run))
  .catch((e) => {
    printerr(e, e.stack)
    failed = true
  })
  .finally(() => loop.quit())
loop.run()
if (failed) imports.system.exit(1)
