# MR Phone on Android

MR Phone puts **Chats**, **Calls** and **Contacts** in one Android app. Choose how to reach someone based on the services you use.
This preview needs a matching MR Moqui server. Use a test account. The APK does not include a phone number.

## Install and sign in

1. Get the HTTPS server address and a test account from your administrator.
2. Open `/phone` on that server in a browser. Check that you can see all three tabs.
3. Install the ARM64 APK from [MR Phone releases](https://github.com/moqui/mr-phone/releases/latest).
4. Open MR Phone. Enter the server address and sign in.
5. Leave your default dialer in place while you test calls.

For updates, add `https://github.com/moqui/mr-phone` to Obtainium. Use the same release tag for the server component and APK.

## Choose how to call or message

- **SIM** — Use your carrier number for calls and texts. Set MR Phone as the default SMS app to write SMS and MMS messages in MR Phone.
- **SIP** — Make internet calls through a SIP provider configured on your MR Moqui server. Ask your administrator which number you can use.
- **Chat providers** — Open **Chats** to see conversations from accounts connected through MR Moqui. Choose a conversation to send a message or voice note.

SIM texts stay on your phone by default. To sync them, enable **Texts on the server** under **Notifications on this device**.
For personal RCS, keep Google Messages as the default SMS app. RCS conversations stay there.

## Send a test message with Google Messages

1. Set Google Messages as the default SMS app in Android settings.
2. Open **Chats → Text** in MR Phone. Enter a test recipient.
3. Select **Default messaging app**. Check the recipient in Google Messages.
4. Check the composer label. If you require RCS, continue only if it says **RCS message**.
5. Write the message in Google Messages. Send it and check for the reply there.

MR Phone passes the recipient to the composer. Google Messages keeps the conversation and controls delivery.
For a connected number, follow the [JMP setup steps](../SETUP.md).

## Troubleshoot sign-in and delivery

- **Missing tabs** — Ask the administrator to check the component version, seed data and `MR_PHONE_USERS` membership.
- **RCS unavailable** — Check **Messages settings → RCS chats** in Google Messages. Wait for **Connected**.
- **No reply in MR Phone** — Check which app sent the message. MR Phone cannot read Google Messages conversations.

See [server configuration](../SETUP.md) and [build instructions](../README.md#build-from-source).
