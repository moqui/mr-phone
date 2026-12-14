const xml = new TextDecoder().decode(imports.gi.GLib.file_get_contents("screen/Mobile.xml")[1])
function invoke(action, p) {
  const src = xml
    .split('<transition name="' + action + '"')[1]
    .split("<![CDATA[")[1]
    .split("]]>")[0]
  let result,
    name,
    args,
    count = 0
  const ec = {
    web: {
      parameters: p,
      sendError(c) {
        result = c
      },
      sendJsonResponse(r) {
        result = r
      },
    },
    message: { hasError: () => false },
    service: {
      sync() {
        return this
      },
      name(n) {
        name = n
        return this
      },
      parameters(a) {
        args = a
        return this
      },
      requireNewTransaction() {
        return this
      },
      disableAuthz() {
        return this
      },
      call() {
        if (name.endsWith("find#MyTextNumbers"))
          return { numberList: [{ phoneNumber: "+1234" }, { phoneNumber: "+2345", description: "Office" }] }
        if (name.endsWith("get#MyJmp"))
          return { numberList: [{ phoneNumber: "+1234", jmp: true, accountJid: "private" }] }
        if (!name.endsWith("open#PairRoom")) throw Error(name)
        count++
        return { ourNumber: "+1234", chatRoomId: "abcdef" }
      },
    },
  }
  Function("ec", src)(ec)
  return { result, count, args }
}
if (
  JSON.stringify(invoke("lines", {}).result) !==
  '{"lines":[{"number":"+1234","label":"JMP"},{"number":"+2345","label":"Office"}]}'
)
  throw Error("mapping")
for (const p of [
  { textFrom: "", textTo: "1234" },
  { textFrom: "+1234", textTo: "123,456" },
]) {
  const r = invoke("draft", p)
  if (r.count || r.result !== 400) throw Error("invalid")
}
if (invoke("draft", { textFrom: "+2345", textTo: "12345" }).result !== 400) throw Error("wrong line")
const r = invoke("draft", { textFrom: "+1234", textTo: "456" })
if (r.count !== 1 || r.result.room !== "abcdef" || r.args.fromNumber !== "+1234" || r.args.toNumber !== "456")
  throw Error("draft")
print("5 line and draft transition checks passed with mock services")
