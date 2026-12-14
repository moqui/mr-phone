# Set up MR Phone

Install the Android client and the matching server component. Use test data while you check delivery.
The APK alone does not provide an account, a server or a telephone number.

## 1. Prepare the server

If someone runs your server, ask for the HTTPS address and a test account that can open `/phone`.
The person running the server completes these steps.

1. Follow the [source instructions](README.md#build-from-source) using the same release tag as the APK.
2. Build the patched framework with the `channels` feature for JMP. Install the matching MR Phone and Mantle components.
3. Load the component's seed-initial data. Assign the account to `MR_PHONE_USERS`.
4. For SSO, allow `org.moqui.phone:/sso` in the server's redirect URIs.
5. Sign in and open `/phone`. Check for the **Text** button and the **Chats**, **Calls** and **Contacts** tabs.
6. For JMP, add the JMP number in **System → Voice → Numbers** with its country code. Route it to the user.
   Give the account permission to send from that number. Enable JMP self-service or configure its messaging bridge as administrator.

Use a private test environment. No production server changes are part of installing the APK.

## 2. Keep your carrier and personal RCS

1. Add [moqui/mr-phone](https://github.com/moqui/mr-phone) to Obtainium once. Install or update MR Phone on an ARM64 Android phone.
2. In Android, open **Settings → Apps → Default apps**. Set **SMS app** to **Google Messages**.
   The **Phone app** setting is separate. Leave your working dialer in place until you verify calls.
3. Open Google Messages. Tap your profile, then **Messages settings → RCS chats**.
   Turn on RCS, verify the SIM number if prompted and wait for **Connected**.
4. To avoid automatic SMS retries, turn off **Automatically resend as text (SMS/MMS)**.
   This setting cannot make an SMS-only recipient use RCS.
5. Open MR Phone. Enter the server address and sign in.
6. Choose **Chats → Text**, enter the recipient, and tap **Default messaging app**.
   You can also tap the message icon beside a contact or a recent number.
7. Check that Google Messages shows **RCS message** before sending. If it says **Text message**, stop if you require RCS.
   A lock on Send indicates end-to-end encryption. Replies and RCS history stay in Google Messages.

MR Phone passes only the recipient to the Android composer. It cannot force RCS or read Google Messages conversations.
If you choose MR Phone as the default SMS app instead, the same button opens its SIM composer for SMS/MMS.
Device texts stay on the phone unless you enable **Texts on the server** under **Notifications on this device**.

[Google RCS setup](https://support.google.com/messages/answer/7189714?hl=en) · [Messaging indicators](https://support.google.com/messages/answer/9592174?hl=en) · [Encryption indicators](https://support.google.com/messages/answer/10262381?hl=en)

## 3. Add a second number through JMP

1. Keep your carrier SIM active. Use an existing [JMP](https://jmp.chat/faq) number or register a separate one.
   Keep the Jabber ID associated with that number. No port is required.
2. In MR Phone, open **Chats → Text → Manage connected numbers**. Find **JMP** in Chat settings.
   If the section is missing, check the number assignment and server configuration in step 1.
3. For an existing external Jabber account, select **My JID is on another server**.
   Enter the Jabber ID and an app password if available. This authorizes the server to connect to that account.
4. Once connected, open **Chats → Text**. Enter a test recipient with the country code.
   Choose **JMP** and verify the sending number. Review the draft before sending.
5. Confirm that the recipient sees the JMP number. Reply from the other phone and check the same conversation.

JMP texts cross the server and the carrier network. They have no end-to-end encryption or personal RCS.
The current bridge supports individual conversations. Use the SIM for group texts and emergency calls.
JMP voice requires a separate Jingle or SIP setup. Live JMP delivery and calling remain unverified.
