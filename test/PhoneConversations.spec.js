// MR Phone's conversations (plans/initial-design.md §5.2, §5.4; mr.phone.ConversationServices): the list of every network's
// rooms with who can read each (end-to-end encrypted with the lock, the server, the carrier, a mesh channel, each named
// when several), its folders paged after every filter, its row actions with Delete, Mark all read, one person's thread
// across their networks with the network picker beside Send, the search of messages by person, words, kind and date, and
// the access rules: the app opens for MR_PHONE_USERS only, the list and each of its actions are the user's own rooms, a
// person is the user's own, and a send goes only to that person's conversations that are not encrypted. No crypto runs
// here: the ciphertext is opaque.
// Run: moqui test mr-phone --spec PhoneConversations
const phoneRoot = "component://mr-phone/screen/Phone.xml"
const webroot = "component://webroot/screen/webroot.xml"
const CHAT = "org.moqui.chat.ChatServices."
const PHONE = "mr.phone.ConversationServices."
const A = "MR_PHONE_SPEC_A"
const B = "MR_PHONE_SPEC_B"
const C = "MR_PHONE_SPEC_C"

function sys(run) {
    const wasDisabled = ec.artifactExecution.disableAuthz()
    try {
        return run()
    } finally {
        if (!wasDisabled) ec.artifactExecution.enableAuthz()
    }
}
const username = (userId) => userId.toLowerCase().replace(/_/g, ".")
const login = (userId) => ec.user.internalLoginUser(username(userId))
// a service as the screens call it, as a user (the service's own checks decide)
function as(userId, name, parameters) {
    login(userId)
    let out = {}
    let thrown = ""
    try {
        out = sys(() => ec.service.sync().name(name.includes(".") ? name : CHAT + name).parameters(parameters || {}).call()) || {}
    } catch (err) {
        thrown = String(err.message || err)
    }
    const errors = thrown + (ec.message.hasError() ? ec.message.errorsString : "")
    ec.message.clearErrors()
    return Object.assign({errors}, out)
}
function makeUser(userId, groups) {
    sys(() => {
        if (ec.entity.find("moqui.security.UserAccount").condition("userId", userId).count() === 0) {
            const account = ec.entity.makeValue("moqui.security.UserAccount")
            account.setFields({userId, username: username(userId), userFullName: "Phone " + userId.slice(-1), disabled: "N"}, true, null, null)
            account.create()
        }
        for (const group of groups) {
            if (ec.entity.find("moqui.security.UserGroupMember").condition({userGroupId: group, userId}).count() > 0) continue
            const member = ec.entity.makeValue("moqui.security.UserGroupMember")
            member.setFields({userGroupId: group, userId, fromDate: ec.user.nowTimestamp}, true, null, null)
            member.create()
        }
    })
}
// a bridge of a network with no adapter in this build, and a room's mapping to it, both ways unless direction says
function bridgeRoom(roomId, typeEnumId, externalRoomId, directionEnumId) {
    sys(() => {
        const bridgeId = "MR_PHONE_SPEC_" + typeEnumId
        if (!ec.entity.find("moqui.chat.ChatBridge").condition("chatBridgeId", bridgeId).count()) {
            ec.entity.makeValue("moqui.chat.ChatBridge").setAll({chatBridgeId: bridgeId, name: "Spec " + typeEnumId, typeEnumId,
                adapterName: "phone-spec-missing", statusId: "CbsNotConnected"}).create()
        }
        const mapping = ec.entity.makeValue("moqui.chat.ChatRoomBridge")
        mapping.setSequencedIdPrimary()
        mapping.setAll({chatRoomId: roomId, chatBridgeId: bridgeId, externalRoomId, directionEnumId: directionEnumId || "CrbBoth",
            fromDate: ec.user.nowTimestamp}).create()
    })
}
// a group text of A's: a phone room (CrtExternal) whose SMS mapping names its numbers
function groupText(name, numbers) {
    const roomId = as(A, "create#Room", {roomTypeEnumId: "private", roomName: name}).chatRoomId
    sys(() => ec.entity.find("moqui.chat.ChatRoom").condition("chatRoomId", roomId).updateAll({roomTypeEnumId: "CrtExternal"}))
    bridgeRoom(roomId, "CbtSms", "+15550100/" + numbers)
    return roomId
}
// a screen or transition as user under the Phone root, authorization off: the services decide (the app's grant is the
// access feature's, through the apps root)
function screen(userId, path, parameters, method, mode) {
    login(userId)
    const str = sys(() => {
        let test = ec.screen.makeTest().rootScreen(phoneRoot)
        if (mode) test = test.renderMode(mode)
        return test.render(path, Object.assign(mode ? {lastStandalone: "-2"} : {}, parameters || {}), method || null)
    })
    const output = String(str.output || "")
    const errors = Array.from(str.errorMessages || []).join(" | ")
    ec.message.clearErrors()
    return {status: str.status, output, errors, broken: /Error rendering|Exception in render/.test(output)}
}
const sealed = (tag) => ({algorithm: "m.megolm.v1.aes-sha2", ciphertext: "AwgAEn" + tag, session_id: "session-" + tag,
    sender_key: "curve-" + tag, device_id: "DEVICEAAAA"})
const byRoom = (list) => Object.fromEntries(Array.from(list || []).map((row) => [row.chatRoomId, row]))
const conversations = (userId, folder, more) => as(userId, PHONE + "find#Conversations", Object.assign({folder: folder || "all", pageSize: 200}, more || {}))
const isMember = (userId, roomId) => sys(() => ec.entity.find("moqui.chat.ChatRoomMember").condition({chatRoomId: roomId, userId})
    .condition("leftDate", null).count()) > 0

let rooms = {}
let events = {}

spec({
    stepwise: true,
    setupSpec() {
        makeUser(A, ["MR_PHONE_USERS"])
        makeUser(B, ["MR_PHONE_USERS"])
        makeUser(C, [])
        rooms.plain = as(A, "create#Room", {roomTypeEnumId: "direct", memberUserIdList: [B], encrypted: false}).chatRoomId
        rooms.sealed = as(A, "create#Room", {roomTypeEnumId: "direct", memberUserIdList: [B], encrypted: true}).chatRoomId
        rooms.bridged = as(A, "create#Room", {roomTypeEnumId: "private", roomName: "Phone spec Telegram group", memberUserIdList: [B]}).chatRoomId
        rooms.sms = as(A, "create#Room", {roomTypeEnumId: "private", roomName: "Phone spec texts"}).chatRoomId
        rooms.smsIn = as(A, "create#Room", {roomTypeEnumId: "private", roomName: "Phone spec texts in"}).chatRoomId
        rooms.mixed = as(A, "create#Room", {roomTypeEnumId: "private", roomName: "Phone spec texts and Telegram"}).chatRoomId
        rooms.mesh = as(A, "create#Room", {roomTypeEnumId: "private", roomName: "Phone spec mesh"}).chatRoomId
        rooms.spam = as(A, "create#Room", {roomTypeEnumId: "private", roomName: "Phone spec spam", memberUserIdList: [B]}).chatRoomId
        rooms.leave = as(A, "create#Room", {roomTypeEnumId: "private", roomName: "Phone spec to delete", memberUserIdList: [B]}).chatRoomId
        rooms.others = as(B, "create#Room", {roomTypeEnumId: "private", roomName: "Phone spec not A's", memberUserIdList: [C]}).chatRoomId
        bridgeRoom(rooms.bridged, "CbtTelegram", "telegram-spec-chat")
        bridgeRoom(rooms.sms, "CbtSms", "+15550142")
        // an SMS bridge that only brings texts in: the carrier still reads them
        bridgeRoom(rooms.smsIn, "CbtSms", "+15550143", "CrbIn")
        bridgeRoom(rooms.mixed, "CbtSms", "+15550144")
        bridgeRoom(rooms.mixed, "CbtTelegram", "telegram-spec-mixed")
        bridgeRoom(rooms.mesh, "CbtMeshCore", "ch:Public")
        rooms.blockText = groupText("Phone spec group text", "+15550145,+15550146")
        rooms.spamText = groupText("Phone spec spam text", "+15550147,+15550148")
        sys(() => ec.entity.find("moqui.chat.ChatRoomMember").condition({chatRoomId: rooms.spam, userId: A}).updateAll({filterEnumId: "CmfSpam"}))
        events.hello = as(B, "send#Message", {chatRoomId: rooms.plain, body: "<p>Hello from chat</p>"}).eventSeq
        as(A, "send#Message", {chatRoomId: rooms.sealed, encrypted: sealed("m1")})
        // for the search: a link, a photo and a reply in a thread, all B's in the plain room
        events.link = as(B, "send#Message", {chatRoomId: rooms.plain, body: "<p>The menu: https://example.org/menu</p>"}).eventSeq
        events.photo = as(B, "send#Message", {chatRoomId: rooms.plain, body: "<p>A photo of the view</p>"}).eventSeq
        sys(() => {
            const file = ec.entity.makeValue("moqui.chat.ChatAttachment")
            file.setSequencedIdPrimary()
            file.setAll({chatRoomId: rooms.plain, eventSeq: events.photo, attachmentSeq: 1, location: "dbresource://chat/phone-spec/view.jpg",
                fileName: "view.jpg", contentType: "image/jpeg", fileSize: 4, uploadedByUserId: B, uploadedDate: ec.user.nowTimestamp}).create()
        })
        events.reply = as(B, "send#Message", {chatRoomId: rooms.plain, body: "<p>Lunch in the thread</p>", threadRootEventSeq: events.hello}).eventSeq
    }
})

feature("each conversation says who can read it: the lock only on the encrypted one; every bridge, any way, and every reader named", {
    when() {
        const all = conversations(A)
        const spam = conversations(A, "spam")
        const html = screen(A, "Conversations", {}, null, "html")
        const locks = (html.output.match(/🔒/g) || []).length
        return {all, found: byRoom(all.conversationList), spam: byRoom(spam.conversationList), html, locks}
    },
    then({all, found, spam, html, locks}) {
        all.errors == ""
        found[rooms.sealed].readers == "e2ee"
        found[rooms.sealed].locked == true
        found[rooms.sealed].readersText == "End-to-end encrypted"
        found[rooms.sealed].lastText.endsWith("Encrypted message")
        found[rooms.plain].readers == "server"
        found[rooms.plain].locked == false
        found[rooms.plain].readersText == "Your server can read these messages"
        found[rooms.plain].networkName == "MR Moqui"
        found[rooms.bridged].readers == "server"
        found[rooms.bridged].networkName == "Telegram"
        // a text is read by the carrier and by this server, which carries it
        found[rooms.sms].readers == "carrier"
        found[rooms.sms].readersText == "Your carrier and your server can read these messages"
        found[rooms.sms].networkName == "SMS"
        found[rooms.sms].locked == false
        // a bridge that only brings texts in counts as one that sends out
        found[rooms.smsIn].readers == "carrier"
        found[rooms.smsIn].networkName == "SMS"
        // two networks: both named, and each reader
        found[rooms.mixed].readers == "carrier"
        found[rooms.mixed].readersText == "Your carrier and your server can read these messages"
        found[rooms.mixed].networkName.includes("SMS") && found[rooms.mixed].networkName.includes("Telegram")
        // a mesh channel: anyone on it reads it
        found[rooms.mesh].readers == "mesh"
        found[rooms.mesh].readersText == "Anyone on the mesh channel and your server can read these messages"
        found[rooms.mesh].locked == false
        found[rooms.blockText].readers == "carrier"
        found[rooms.blockText].canBlock == true
        found[rooms.blockText].canReportSpam == true
        // Spam and blocked holds its own; the main list leaves it out
        found[rooms.spam] == null
        spam[rooms.spam].filtered == "spam"
        // the one browser render: every kind's line, the lock on the encrypted one alone
        html.status == 200 && !html.broken
        html.output.includes('data-readers="e2ee">🔒 End-to-end encrypted')
        html.output.includes("Your carrier and your server can read these messages")
        html.output.includes("Anyone on the mesh channel and your server can read these messages")
        html.output.includes("Your server can read these messages")
        locks == 1
    }
})

feature("pin, mute and archive are the user's own; the folders page after every filter; Mark all read clears every unread conversation", {
    when() {
        const unreadBefore = conversations(A, "unread")
        const pinned = screen(A, "Conversations/setPinned", {chatRoomId: rooms.sms, pinned: "true"}, "post")
        const muted = screen(A, "Conversations/setMuted", {chatRoomId: rooms.bridged, muted: "true"}, "post")
        const archived = screen(A, "Conversations/setArchived", {chatRoomId: rooms.bridged, archived: "true"}, "post")
        const after = conversations(A)
        const archive = conversations(A, "archived")
        // pages of one: the archived room is found though every other room is newer, and the list counts every room
        const archiveFirst = conversations(A, "archived", {pageSize: 1})
        const first = conversations(A, "all", {pageSize: 2})
        const second = conversations(A, "all", {pageSize: 2, pageIndex: 1})
        const read = screen(A, "Conversations/markAllRead", {}, "post")
        const unreadAfter = conversations(A, "unread")
        return {unreadBefore, pinned, muted, archived, after, archive: byRoom(archive.conversationList), archiveFirst, first, second, read, unreadAfter}
    },
    then({unreadBefore, pinned, muted, archived, after, archive, archiveFirst, first, second, read, unreadAfter}) {
        unreadBefore.unreadTotal >= 1
        byRoom(unreadBefore.conversationList)[rooms.plain].unreadCount >= 1
        pinned.errors == "" && muted.errors == "" && archived.errors == ""
        // pinned first; the archived one out of the main list, in Archived, still muted
        after.conversationList[0].chatRoomId == rooms.sms
        after.conversationList[0].isPinned == true
        byRoom(after.conversationList)[rooms.bridged] == null
        archive[rooms.bridged].archivedByMe == true
        archive[rooms.bridged].isMuted == true
        archiveFirst.conversationList.map((row) => row.chatRoomId).join() == rooms.bridged
        archiveFirst.conversationListCount == 1
        // the page fields: every room of the folder counted, two a page
        first.conversationListCount == after.conversationList.length
        first.conversationList.length == 2
        first.conversationListPageSize == 2
        first.conversationListPageMaxIndex == Math.ceil(after.conversationList.length / 2) - 1
        first.conversationListPageRangeLow == 1 && first.conversationListPageRangeHigh == 2
        second.conversationList.length == 2
        second.conversationListPageRangeLow == 3
        !second.conversationList.some((row) => first.conversationList.some((one) => one.chatRoomId === row.chatRoomId))
        // the unread total is the folder's, not the page's
        first.unreadTotal == after.unreadTotal
        read.errors == ""
        unreadAfter.unreadTotal == 0
        unreadAfter.conversationList.length == 0
    }
})

feature("Delete takes the conversation off the user's own list (the user leaves it); the other members keep it", {
    when() {
        const before = byRoom(conversations(A).conversationList)[rooms.leave]
        const deleted = screen(A, "Conversations/deleteConversation", {chatRoomId: rooms.leave}, "post")
        return {before, deleted, mine: byRoom(conversations(A).conversationList), theirs: byRoom(conversations(B).conversationList),
            stillB: isMember(B, rooms.leave), stillA: isMember(A, rooms.leave)}
    },
    then({before, deleted, mine, theirs, stillB, stillA}) {
        before != null
        before.deleteConfirm == "Delete Phone spec to delete for you? You leave the conversation."
        deleted.errors == ""
        mine[rooms.leave] == null
        stillA == false
        theirs[rooms.leave] != null
        stillB == true
    }
})

feature("a person's thread merges their conversations by time, with the encrypted one's ciphertext for the device; Send goes on the network picked, never to an encrypted or another person's conversation", {
    when() {
        const personKey = byRoom(conversations(A).conversationList)[rooms.plain].personKey
        const thread = as(A, PHONE + "get#PersonThread", {personKey})
        const sent = screen(A, "Person/send", {personKey, chatRoomId: rooms.plain, bodyText: "Reply on chat <b>&</b>"}, "post")
        const timeline = as(A, "get#Timeline", {chatRoomId: rooms.plain})
        const toSealed = as(A, PHONE + "send#PersonMessage", {personKey, chatRoomId: rooms.sealed, bodyText: "Reply on chat"})
        const toOther = as(A, PHONE + "send#PersonMessage", {personKey, chatRoomId: rooms.bridged, bodyText: "Reply on chat"})
        const page = screen(A, "Person", {personKey}, null, "html")
        return {personKey, thread, sent, timeline, toSealed, toOther, page}
    },
    then({personKey, thread, sent, timeline, toSealed, toOther, page}) {
        personKey != null
        thread.errors == ""
        thread.person.name == "Phone B"
        thread.roomList.map((room) => room.chatRoomId).sort().join() == [rooms.plain, rooms.sealed].sort().join()
        // both networks' main-timeline messages, oldest first; the encrypted one with no text, but its ciphertext
        thread.messageList.map((message) => message.text).includes("Hello from chat")
        thread.messageList.every((message, index) => index === 0 || thread.messageList[index - 1].sentDate <= message.sentDate)
        !thread.messageList.some((message) => message.text == "Lunch in the thread")
        thread.messageList.filter((message) => message.encrypted).length == 1
        thread.messageList.find((message) => message.encrypted).text.startsWith("Encrypted message")
        JSON.parse(thread.messageList.find((message) => message.encrypted).sealedJson).ciphertext == "AwgAEnm1"
        thread.messageList.find((message) => !message.encrypted).sealedJson == ""
        // the picker: the plain one only; the encrypted one is opened to write there
        thread.sendRoomList.map((room) => room.chatRoomId).join() == rooms.plain
        thread.encryptedRoomList.map((room) => room.chatRoomId).join() == rooms.sealed
        thread.defaultRoomId == rooms.plain
        sent.errors == ""
        // plain text, escaped into the paragraph
        timeline.eventList.some((event) => event.bodyText == "Reply on chat <b>&</b>")
        toSealed.reasonCode == "encryptedRoom"
        toOther.reasonCode == "notThisPerson"
        page.status == 200 && !page.broken
        page.output.includes("Phone B")
        page.output.includes("Send on")
        page.output.includes("Encrypted message: open the conversation to read it")
        page.output.includes("Reply on chat &lt;b&gt;&amp;&lt;/b&gt;")
    }
})

feature("messages are searched across conversations by person, words, kind and date, thread replies too; an encrypted conversation never", {
    when() {
        const personKey = byRoom(conversations(A).conversationList)[rooms.plain].personKey
        const search = (parameters) => as(A, PHONE + "find#Messages", parameters)
        const words = search({personKey, searchText: "lunch"})
        const photos = search({personKey, kind: "photos"})
        const links = search({personKey, kind: "links"})
        const now = Number(ec.user.nowTimestamp)
        const today = search({personKey, fromDate: new Date(now - 86400000)})
        const tomorrow = search({personKey, fromDate: new Date(now + 86400000)})
        const paged = search({personKey, pageSize: 1})
        const nothing = search({})
        const unknown = search({personKey, kind: "gifs"})
        const page = screen(A, "Search", {personKey, kind: "links"}, null, "html")
        return {words, photos, links, today, tomorrow, paged, nothing, unknown, page}
    },
    then({words, photos, links, today, tomorrow, paged, nothing, unknown, page}) {
        words.errors == ""
        words.messageList.map((message) => message.eventSeq).join() == String(events.reply)
        words.messageList[0].inThread == true
        words.messageList[0].threadRootEventSeq == events.hello
        words.messageList[0].senderName == "Phone B"
        words.messageList[0].networkName == "MR Moqui"
        // the person's encrypted conversation is not searched here, and the answer says there is one
        words.encryptedRoomCount == 1
        photos.messageList.map((message) => message.eventSeq).join() == String(events.photo)
        links.messageList.map((message) => message.eventSeq).join() == String(events.link)
        today.messageListCount >= 4
        !today.messageList.some((message) => message.chatRoomId === rooms.sealed)
        tomorrow.messageListCount == 0
        paged.messageList.length == 1
        paged.messageListCount == today.messageListCount
        paged.messageListPageMaxIndex == today.messageListCount - 1
        nothing.errors == "" && nothing.messageList.length == 0
        unknown.reasonCode == "unknownKind"
        page.status == 200 && !page.broken
        page.output.includes("https://example.org/menu")
        page.output.includes("not searched here")
    }
})

feature("access: the app opens for its group only; a conversation, each of its actions, a person and the search are the user's own", {
    when() {
        login(A)
        const holderPage = (() => {
            const str = ec.screen.makeTest().rootScreen(webroot).renderMode("tui").render("apps/phone/Conversations", {lastStandalone: "-2"}, null)
            ec.message.clearErrors()
            return {status: str.status, output: String(str.output || "")}
        })()
        login(C)
        const deniedPage = (() => {
            const str = ec.screen.makeTest().rootScreen(webroot).renderMode("tui").render("apps/phone/Conversations", {lastStandalone: "-2"}, null)
            ec.message.clearErrors()
            return {status: str.status, output: String(str.output || "")}
        })()
        const personKey = byRoom(conversations(A).conversationList)[rooms.plain].personKey
        const othersList = conversations(C)
        // each verb: C with the parameters that pass for A, then A
        const verb = (path, parameters) => ({others: screen(C, "Conversations/" + path, parameters, "post"), own: screen(A, "Conversations/" + path, parameters, "post")})
        const pin = verb("setPinned", {chatRoomId: rooms.plain, pinned: "true"})
        const mute = verb("setMuted", {chatRoomId: rooms.plain, muted: "true"})
        const archive = verb("setArchived", {chatRoomId: rooms.plain, archived: "true"})
        const block = verb("block", {chatRoomId: rooms.blockText})
        const spam = verb("reportSpam", {chatRoomId: rooms.spamText})
        const remove = verb("deleteConversation", {chatRoomId: rooms.mesh})
        const filtered = byRoom(conversations(A, "spam").conversationList)
        const ownThread = as(A, PHONE + "get#PersonThread", {personKey})
        const othersThread = as(C, PHONE + "get#PersonThread", {personKey})
        const othersSend = as(C, PHONE + "send#PersonMessage", {personKey, chatRoomId: rooms.plain, bodyText: "Not mine"})
        const ownSearch = as(A, PHONE + "find#Messages", {personKey, kind: "links"})
        const othersSearch = as(C, PHONE + "find#Messages", {personKey, kind: "links"})
        const othersAll = as(C, PHONE + "find#Messages", {kind: "links"})
        return {holderPage, deniedPage, othersList, pin, mute, archive, block, spam, remove, filtered, meshMember: isMember(A, rooms.mesh),
            ownThread, othersThread, othersSend, ownSearch, othersSearch, othersAll}
    },
    then({holderPage, deniedPage, othersList, pin, mute, archive, block, spam, remove, filtered, meshMember, ownThread, othersThread, othersSend,
            ownSearch, othersSearch, othersAll}) {
        // the holder's page is the list's one terminal render (its render-mode tui texts): the lock only on the encrypted one
        holderPage.status == 200
        holderPage.output.includes("Your server can read these messages")
        holderPage.output.includes("🔒 End-to-end encrypted")
        holderPage.output.includes("Your carrier and your server can read these messages")
        !/Error rendering|Exception in render/.test(holderPage.output)
        deniedPage.status != 200
        !deniedPage.output.includes("Your server can read these messages")
        // C's list has none of A's rooms; each of A's own actions passes where C's, with the same parameters, is refused
        !othersList.conversationList.some((row) => Object.values(rooms).includes(row.chatRoomId) && row.chatRoomId !== rooms.others)
        pin.others.errors != "" && pin.own.errors == ""
        mute.others.errors != "" && mute.own.errors == ""
        archive.others.errors != "" && archive.own.errors == ""
        block.others.errors != "" && block.own.errors == ""
        spam.others.errors != "" && spam.own.errors == ""
        remove.others.errors != "" && remove.own.errors == ""
        filtered[rooms.blockText].filtered == "blocked"
        filtered[rooms.spamText] != null
        meshMember == false
        ownThread.errors == ""
        othersThread.errors.includes("not among your conversations")
        othersSend.reasonCode == "notThisPerson"
        ownSearch.messageList.length == 1
        othersSearch.reasonCode == "notThisPerson"
        !othersAll.messageList.some((message) => Object.values(rooms).includes(message.chatRoomId) && message.chatRoomId !== rooms.others)
    }
})
