// The order MR Phone's client specs run in (moqui test-client mr-phone), and the server they run against with --serve:
// mr-phone with the users and conversation of PhoneClientFixtures.
suite(["MobileHome", "UnifiedCalls", "TextLine", "PhoneWalk", "AttachmentPicker"], {
    server: { components: ["mr-phone"], specs: ["PhoneClientFixtures"] },
})
