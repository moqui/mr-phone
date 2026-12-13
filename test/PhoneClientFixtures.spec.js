// The users and the conversation of MR Phone's client walk (test/acceptance/client/PhoneWalk.spec.js): phone.client.a, in MR_PHONE_USERS
// only (the app's own grant; Chat's transitions are reached under the app), and phone.client.b, with a password of their own, and
// a plain direct conversation of the two with a message from B. moqui test-client mr-phone --acceptance --serve runs this spec on its
// server's scratch database; the rows are made only when they are missing. Not demo data, so no production load reaches it.
// Run: moqui test mr-phone --spec PhoneClientFixtures
const PASSWORD = "PhoneClient1!!"

function sys(run) {
    const wasDisabled = ec.artifactExecution.disableAuthz()
    try {
        return run()
    } finally {
        if (!wasDisabled) ec.artifactExecution.enableAuthz()
    }
}

function ensureUser(username, fullName) {
    const existing = sys(() => ec.entity.find("moqui.security.UserAccount").condition("username", username).one())
    const userId = existing != null ? existing.userId : sys(() => call("org.moqui.impl.UserServices.create#UserAccount",
        {username, newPassword: PASSWORD, newPasswordVerify: PASSWORD, userFullName: fullName})).userId
    sys(() => {
        if (ec.entity.find("moqui.security.UserGroupMember").condition({userGroupId: "MR_PHONE_USERS", userId}).count() > 0) return
        const member = ec.entity.makeValue("moqui.security.UserGroupMember")
        member.setFields({userGroupId: "MR_PHONE_USERS", userId, fromDate: ec.user.nowTimestamp}, true, null, null)
        member.create()
    })
    return userId
}

feature("the walk's two users and their conversation, with a message from B", {
    when() {
        const a = ensureUser("phone.client.a", "Phone Client A")
        const b = ensureUser("phone.client.b", "Phone Client B")
        ec.user.internalLoginUser("phone.client.a")
        sys(() => {
            const books = call("mantle.party.ContactBookServices.get#UserContactBooks", {})
            const book = Array.from(books.contactBookList || []).find(row => row.isOwner && row.isDefault)
            const result = book && call("mantle.party.ContactBookServices.find#ContactBookParties",
                {contactBookId: book.contactBookId, text: "june@example.org"})
            if (!result?.contactList?.length) call("mantle.party.ContactBookServices.create#PersonalContact",
                {firstName: "June", lastName: "Hills", emailAddress: "june@example.org", comments: "Private fixture note"})
        })
        const room = sys(() => call("org.moqui.chat.ChatServices.create#Room", {roomTypeEnumId: "direct", memberUserIdList: [b], encrypted: false})).chatRoomId
        ec.user.internalLoginUser("phone.client.b")
        const before = sys(() => ec.entity.find("moqui.chat.ChatEvent").condition({chatRoomId: room, eventTypeEnumId: "CetMessage"}).count())
        if (!before) sys(() => call("org.moqui.chat.ChatServices.send#Message", {chatRoomId: room, body: "<p>Lunch at noon?</p>"}))
        ec.message.clearErrors()
        return {a, b, room}
    },
    then({a, b, room}) {
        a != null
        b != null
        room != null
    }
})
