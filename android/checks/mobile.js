const source = new TextDecoder().decode(imports.gi.GLib.file_get_contents("icons/mobile.js")[1])
const html = new TextDecoder().decode(imports.gi.GLib.file_get_contents("screen/Mobile/index.html.fancy")[1])
const nav = html.split("<footer")[1].split("</footer>")[0]
const tabs = Array.from(nav.matchAll(/<\/svg>([^<]+)<\/a>/g), m => m[1])
if (tabs.join(",") !== "Chats,Contacts,Calls,Keypad") throw Error("mobile tab order")

async function run(mode) {
  const els = {},
    events = {},
    requests = []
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
  const win = {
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
  const loc = {
    pathname: ["texts", "calls"].includes(mode) ? "/phone" : "/contacts",
    hash: mode === "texts" ? "#sms" : mode === "calls" ? "#missed" : "",
    search: mode === "calls" ? "?tab=calls" : "",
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
  loc.assign = (url) => opened.push(url)
  const fetch = async (url, options) => {
    requests.push({ url, options })
    return {
      ok: mode !== "denied" || url !== "/phone/draft",
      json: async () => ({
        lines: [{ number: "+15551111", label: "JMP" }],
        room: "my/example",
        calls: [],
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
  await events.pageshow()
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
Promise.all(["keypad", "texts", "calls", "contacts", "default", "malformed", "unavailable", "jmp", "denied"].map(run))
  .catch((e) => {
    printerr(e, e.stack)
    failed = true
  })
  .finally(() => loop.quit())
loop.run()
if (failed) imports.system.exit(1)
