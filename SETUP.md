# Set up MR Phone

Install the ARM64 APK through [Obtainium](https://github.com/moqui/mr-phone/releases/latest). Keep your working dialer available during testing.

- Open **Chats**. Allow SMS access when Android asks. You can keep your default messaging app.
  Tap **Start chat** to choose a contact or enter a number. **Send SMS** uses the default SMS SIM. Carrier charges may apply.
  Chats reads SMS and MMS from Android. It also lists active Google Messages previews and connected carrier RCS conversations by time.
  When carrier RCS is configured, eligible phone numbers use RCS first. Open **Conversation options → Use SMS** to switch explicitly.
  That choice lasts for this conversation view. Drafts are separate. The composer names the active route.
  Direct RCS needs carrier service. It does not require a server account, desktop or Google Messages.
  Open **Chat options → Message history → Refresh** to reload Android’s shared messages.
  Android may hide some history until you select **Choose default**. This can stop RCS in your current app.
  Private RCS history stays in the original app. MR Phone can read copies that Android exposes as SMS or MMS.
  Use **Earlier messages** above the conversation to load older messages.
  Screenshots and screen sharing can include message text. The companion key, advanced SIM settings and carrier code dialogs block capture.
  Tap **Chat options → Show contact names** if names are missing. Allow access to contacts.
  An **Unread** line marks incoming Android texts you have not opened here since your last outgoing message.
  This marker stays local. Opening a conversation does not mark it read in another app.
  Tap a suggested reply to put it in your draft. Edit it or tap **Send**.
  Tap the smiley in the composer to insert an emoji. Use your keyboard for more emoji.
  Tap **Check options** under a pending message to review the status or network settings.
  Android may still send it. Avoid sending a second copy.
  Hold a message and choose an emoji. Review the quoted reply and tap Send. The composer shows the transport.
  Tap **+** to choose another emoji from your keyboard. Tap a badge to change your reaction. Choose your current reaction again to remove it.
  MR Phone displays a badge when a quoted reaction matches one earlier message in the loaded conversation.
  It reads emoji replies, earlier MR Phone replies and common English Tapbacks. Unmatched or ambiguous replies stay visible.
  These are text messages, including changes and removals. Other apps may show the text. Carrier charges may apply.
  Tap **Search messages** for Photos, Videos, Audio, Files and Links. Search local MMS by filename, type or caption.
  Photos have thumbnails. Tap an attachment to choose a viewer. MR Phone copies that part to private cache for the viewer.
  The viewer can read that file. The viewer limit is 32 MiB. Search does not read words inside images or documents.
  Tap **Start chat → Create group**. Choose at least two recipients. Tap **Next**.
  Open **Group details** to name the group on this phone. **Change people** opens a separate conversation.
  Check every number before sending. Group MMS shares recipients’ numbers. Carrier charges may apply.
  In SMS or group MMS, tap **+** beside the composer to attach one file. Tap its name to remove it.
  Tap the photo icon with an empty SMS or MMS draft to choose an image or video.
  Tap the waveform to record a voice message. Grant microphone access, then tap again to record.
  Tap **Stop** within 45 seconds. Preview with **Play**. Choose **Discard** or **Attach**.
  Leaving the app during recording discards the recording. Tap **Send** separately to send the attachment.
  A file changes an SMS to MMS. The app accepts up to 2 MB. Your carrier can set a lower limit.
  Hold a file to share it. Hold a message to select, copy or forward text. Review the draft before you send.
  Hold a local SMS or MMS and choose **Star message**. Find it under **Search messages → Starred**.
  Use **Chat options → Settings → Message notifications** to allow Android alerts.
  The default SMS app receives SMS and MMS in the background. Direct RCS alerts depend on a running client and live carrier connection.
  Select **Receive in background** to keep a visible connection notification. Allow Android notifications.
  The listener tries to reconnect after a network change, an app update or the first unlock after reboot.
  Select **Stop background connection** to cancel automatic recovery. After a force-stop, open Chats again.
  Keep the original data SIM active. A different SIM requires separate setup.
  A missing send result becomes **Delivery unknown**. Check with the recipient before sending again.
  The app does not retry messages or switch to SMS automatically. Replay detection needs a carrier message reference.
- Open **Keypad** to enter a number. Until you change defaults, **Call** opens your current dialer.
- Open **Contacts → Show my contacts**. Allow access to Android Contacts.
  MR Phone reads names and numbers directly. It does not copy them to your server.
  Use **Add contact** to save a new Android contact. Tap a name to text, edit the number or open the contact.
- Open **Calls → Set as default phone** to handle carrier calls. Review the Android prompt.
  Allow notifications and lock-screen call alerts. Test an incoming and outgoing call before relying on it.
  To switch back, open **Settings → Apps → Default apps → Phone app**.
- Leave Google Messages as the default **SMS app** for personal RCS.
  Open **Chats → Chat options → Settings → Google Messages previews → Connect Google Messages → Continue**. Grant MR Phone notification access in Android.
  Android grants broad notification access. MR Phone filters for Google Messages and keeps active previews in memory.
  Keep notifications enabled in Google Messages. Muted or dismissed notifications can disappear from MR Phone.
  If Android hides sender details, tap **Open** to read and reply in Google Messages.
  Reading a message there can clear its notification. MR Phone then removes the preview.
  Tap a conversation to reply when a **Send** button appears. The app cannot confirm the delivery method.
  For full history or a new conversation, open Google Messages.
  To disconnect, tap **Chats → Chat options → Settings → Google Messages previews → Chat options → Turn off phone previews** and turn off Android notification access.
- For an optional second method, use **Chats → Chat options → Settings → Desktop companion** and follow [desktop setup](companion/).
  This requires Beeper Desktop. Both the desktop and companion process can read linked messages.
  Use Google Messages directly if you need to confirm encryption or exclude SMS.
- Open **Chats → Chat options → Settings → MR chats** for the server features below. For a separate server copy of contacts,
  export a vCard from Android Contacts, then use the server's **Contacts → Add contact → Import** form.

## Texts on the server

Android keeps the local SMS and MMS records. No server account is needed for native messaging. The optional account sync stores a second copy on your server.
The server can read synced messages and pictures. Existing SIM sync supports two-way messaging, so leave it off for local-only use. This excludes carrier RCS and Google Messages notification previews.

**Changing the default texting app can turn off Google Messages RCS.** Keep Google Messages as default if you depend on it.
The SIM sync needs MR Phone as default. Use the following steps only if you accept that change.

1. Open **Chats → Chat options → Settings → Texts on the server → Open server app**.
2. Sign in to your own server. Open the account menu and select **Notifications on this device**.
3. Under **Default texting app**, select **Make default** if needed. Confirm the change in Android.
4. Under **Texts on the server**, select **Turn on**. Check the destination account before confirming.
5. Supply the SIM number if Android cannot read it. Check a known conversation on the server after import.
6. Use **Search** in MR chats to search server rooms by person, words, date and media type.

Use **Import again** to repeat an interrupted import. To stop sync, select **Turn off** and choose whether to keep the server rooms.
The native Chats list reads Android messages locally. Server search runs separately in MR chats.

## Experimental carrier RCS

This option requires a build with `--rcs`. It does not import Google Messages history.
Carrier registration can affect RCS in your current app. Keep your existing setup if you depend on it.

For ordinary SMS and MMS, skip this section. Direct RCS uses the active mobile data SIM.

1. For independent RCS, open **Chats → Chat options → RCS chats**.
   From a text conversation, use **Conversation options → Set up carrier RCS** to keep the recipient selected.
2. Tap **Connect automatically** to share your data SIM’s subscriber ID with its carrier for registration.
3. If Android withholds your SIM ID, you may see **Choose default**. Switching can disable Google Messages RCS.
   Keep your current app if you rely on it. Choosing MR Phone lets setup try again. It cannot guarantee carrier approval.
4. If setup fails, read the explanation under **RCS isn’t connected**.
   - Use **Try with my number** if offered. Enter the number for your data SIM and confirm.
   - For a network error, check the mobile data SIM. Use **More → Try automatic setup** to retry.
   - A missing or disabled profile means the client cannot complete registration with that configuration.
   - Use **Back to chats** to keep texting. To restore your previous app, select **More → Default messaging app**.
   - Leave **More → Advanced settings** alone unless your carrier supplies the details. SIM-based AKA authentication is unavailable.
5. If your carrier requests verification, tap **Enter code**. Enter the digits and tap **Verify**.
   You can return to Chats while setup runs. Tap **Open** on the RCS banner to finish verification.
   Keep the same mobile data SIM selected. Setup stops after two minutes. A verification code can expire sooner.
   If the code expires, tap **Try again**. Wait for the new code.
6. Wait for **Connected** before sending. Tap a disconnected status to reconnect. Check receipt on another phone.
   Send stays off until the carrier client registers. MR Phone does not resend a failed RCS message by SMS.

After registration, open **RCS chats → ⋮ → Receive in background** to keep the connection open.
Allow notifications. The persistent notification shows the connection state and lets you stop the listener.
On disconnection, MR Phone retries registration after 5 seconds, 30 seconds and 2 minutes.
It never retries a message or verification code. The listener stops if the data SIM changes.

This client supports text only. It has no SMS fallback, verified end-to-end encryption or background delivery guarantee.
MR Phone stores RCS message bodies and sender details in an encrypted local database. Event keys include timestamps.
Its encryption key is separate from the carrier configuration key. Both use Android Keystore.
Resetting registration keeps history on the phone. History appears again after registration, even if you change SIMs.
Clearing app data or uninstalling deletes the archive. Server sync does not back up carrier RCS.
The carrier library uses a temporary file in app-private storage during setup. **Reset** clears the saved configuration.

## 1. Prepare the server

If someone runs your server, ask for the HTTPS address and a test account that can open `/phone`.
The person running the server completes these steps.

1. Follow the [source instructions](README.md#build-from-source) using the same release tag as the APK.
2. Build the patched framework with the `channels` feature for JMP. Install the matching MR Phone and Mantle components.
3. Load the component's seed-initial data. Assign the account to `MR_PHONE_USERS`.
4. For SSO, allow `org.moqui.phone:/sso` in the server's redirect URIs.
5. Sign in and open `/phone`. Check for the **Text** button and the **Chats**, **Contacts**, **Calls** and **Keypad** tabs.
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
5. Open **Chats → Chat options → Settings → MR chats**. Enter the server address and sign in.
6. Choose **Chats → Text**, enter the recipient, and tap **Default messaging app**.
   You can also tap the message icon beside a contact or a recent number.
7. Check that Google Messages shows **RCS message** before sending. If it says **Text message**, stop if you require RCS.
   A lock on Send indicates end-to-end encryption. Replies and RCS history stay in Google Messages.

The default messaging action passes only the recipient to Android. It cannot force RCS.
If you choose MR Phone as the default SMS app instead, the same button opens its SIM composer for SMS/MMS.
Device texts stay on the phone unless you enable **Texts on the server** under **Notifications on this device**.

[Google RCS setup](https://support.google.com/messages/answer/7189714?hl=en) · [Messaging indicators](https://support.google.com/messages/answer/9592174?hl=en) · [Encryption indicators](https://support.google.com/messages/answer/10262381?hl=en)

## 3. Add a second number through JMP

1. Keep your carrier SIM active. Use an existing [JMP](https://jmp.chat/faq) number or register a separate one.
   Keep the Jabber ID associated with that number. No port is required.
2. In **MR chats**, open **Chats → Text → Manage connected numbers**. Find **JMP** in Chat settings.
   If the section is missing, check the number assignment and server configuration in step 1.
3. For an existing external Jabber account, select **My JID is on another server**.
   Enter the Jabber ID and an app password if available. This authorizes the server to connect to that account.
4. Once connected, open **Chats → Text**. Enter a test recipient with the country code.
   Choose **JMP** and verify the sending number. Review the draft before sending.
5. Confirm that the recipient sees the JMP number. Reply from the other phone and check the same conversation.

JMP texts cross the server and the carrier network. They have no end-to-end encryption or personal RCS.
The current bridge supports individual conversations. Use the SIM for group texts and emergency calls.
JMP voice requires a separate Jingle or SIP setup. Live JMP delivery and calling remain unverified.
