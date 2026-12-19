# Android messaging workflows

Use two test numbers and a separate third number for groups. Keep the original messaging app installed.
Compare against [Google Messages quick actions](https://support.google.com/messages/answer/17499346?hl=en-419).
These are acceptance steps. They do not certify device or carrier behavior.

| Action | Expected result in MR Phone |
| --- | --- |
| Decline SMS access, then allow it | Show the access prompt or Settings. Read Android messages after permission. |
| Open Chats with contacts denied | Show phone numbers. Allow contact access to show names. |
| Compare a number with local and international formatting | Combine records when Android can resolve the same number. Preserve separate senders. |
| Open a split SMS and MMS conversation | Show both in time order. Check the newest message with the keyboard open and closed. |
| Open a chat with over 100 messages | Tap Earlier messages. Keep the previous first message in view. |
| Search for a filename or caption | Filter by Photos, Videos, Audio or Files. Open a matching attachment. |
| Search for a URL | Choose Links. Find the message by its text. |
| Open unread Android messages | Check the divider above the first unread message. Reopen the thread and check that the divider clears. |
| Receive a question | Tap a suggestion. Check that it fills the draft and sends nothing. Type to hide suggestions. |
| Tap the smiley | Insert an emoji at the cursor. Replace selected text. Close without changing the draft. |
| Tap the waveform | Deny microphone access, grant it, record, stop, preview and discard. Repeat and attach. Verify the separate send step. |
| Leave while recording | Check that the microphone turns off. Reopen the conversation and check that no recording was sent. |
| Check a pending send | Tap Check options. Open network settings and return. Confirm no automatic resend. |
| Tap a message | Toggle the inline time and date. Hold for more actions. |
| Hold a message | Reply, react, select text, copy, share or forward. Check the draft before sending. |
| Hold a message and choose Select more | Select several messages. Copy or forward their text in time order. |
| Star a local message | Find it under Starred. Remove the star and check the filter again. |
| React twice with the same emoji | Review the removal draft. An ambiguous quote must remain visible as text. |
| Start a group | Pick names and numbers. Remove duplicates. Check that Next requires two different recipients. Name the group or skip the name. |
| Choose Add people in a direct chat | Keep the first recipient selected. Check the original conversation after creating the group. |
| Choose Search in a conversation | Filter loaded messages. Close search to restore the conversation. |
| Fail an MMS send with another default app | Keep the caption and attachment in the open composer. Check for duplicates before retrying. |
| Change group members | Keep the original history separate. Review all numbers before sending one group MMS. |
| Attach a file | Cancel the picker, remove a file, then try a file with and without a caption. Check size errors. |
| Hold received media | Open or share only the selected part. Check the filename. Cancel the chooser without sending. |
| Return to Chats during setup | Watch for the RCS banner. Open the code prompt. Cancel it and open it again. |
| Verify a carrier code | Keep leading zeroes. Reject empty or nonnumeric input. A second tap must not resubmit. |
| Change data SIM during verification | Stop setup before submitting a code for the old SIM. Allow a fresh setup. |
| Let a code expire | Show Try again and keep SMS drafts. Check that the old code is absent from the next prompt. |
| Lose RCS service | Keep the RCS draft. Require a manual switch to SMS. |
| Receive with the app closed | Check the default SMS app and Android notification settings. Test direct RCS separately after process death. |

## Limits

- Android controls shared message visibility. The app cannot recover records another app never shared.
- Direct RCS needs carrier registration. Group creation and outbound attachments here use MMS.
- Group names and stars stay on the phone. Reactions use quoted text. Forwarding text excludes attachments.
- Sent-message edits, remote deletion, group RCS membership and full cross-app RCS history sync are unavailable.
- Search covers message text and attachment metadata. It does not index words inside photos or documents.

## Call failures

When a SIM call does not start, the app shows why: no permission, SIM not available, no calling service, or another failure.
The keypad keeps the number. The session recorder gets a fixed code under `phone.call.place` (`S11` placed, `S13`, `F13`, `F12` or `S12`), never the number.
Run `javac -d out android/native/CallOutcome.java android/checks/CallOutcomeChecks.java` with JDK 21.
Then run `java -cp out CallOutcomeChecks android/native/PhoneHomeActivity.kt`.

## Long SIM calls

Run `java -cp "$dialerClasses:$kotlinStdlib" android/checks/LongCallChecks.java` with JDK 21.
Set `dialerClasses` to the compiled SIM dialer classes and `kotlinStdlib` to the Kotlin standard library JAR.
This test advances a simulated clock for 26 hours. It checks the display and control rules only.

For a live test, use a consenting test line on a plan that allows long calls.
Check two-way audio and the call timer before and after 15 minutes, four hours and 24 hours.
Check speaker, earpiece, screen lock and return from another app.
After the call, open Calls and tap the information icon. Compare the end time with the carrier record.
A local disconnect can come from Android or an accessory. A remote disconnect does not identify which network or person ended the call.

## Investigate a dropped call

Open Calls and tap the information icon. Match the start time and duration to the affected call.
The app records connected calls before Android removes them. An unfinished entry can also mean a call is in progress.
Check which control requested End, the Android category, the last Wi-Fi calling change and the time of any app exit.
A missing exit record does not exclude a process failure. Android provides limited exit history from Android 11 onward.
Compare with a call on the same SIM, in the same location, using the system dialer.
Keep one variable different for each test. Avoid disabling Wi-Fi calling where cellular coverage is poor.

## Check carrier recovery

Run android/checks/carrier-profiles from the repository root. Use synthetic carrier data.
In the generated Android project, use the normal carrier build environment and run the following command.

```sh
./gradlew -I "$MR_PHONE_NATIVE/../rcs-rust/checks/history.gradle" :app:testUniversalDebugUnitTest --tests '*Rcs*Test' --tests '*PhoneLayoutTest'
```

Check the final signed package with android/checks/apk.py and the --rcs option.
Use a test line and a recipient who agreed to exchange messages. Registration can affect other clients.
Verify a reply in Chats and a second reply with the screen locked. Check the notification hides message content.
Change networks, restart the device and unlock. Verify reception resumes once. Check the encrypted history for duplicates.
Stop background reception. Verify it stays off after an update. Never infer delivery from registration or submission.
