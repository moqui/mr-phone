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
| Tap a message | Show the sender, date, time and available status. |
| Hold a message | Reply, react, select text, copy or forward. Check the draft before sending. |
| Hold a message and choose Select more | Select several messages. Copy or forward their text in time order. |
| Star a local message | Find it under Starred. Remove the star and check the filter again. |
| React twice with the same emoji | Review the removal draft. An ambiguous quote must remain visible as text. |
| Start a group | Pick names and numbers. Remove duplicates. Check that Next requires two different recipients. |
| Change group members | Keep the original history separate. Review all numbers before sending one group MMS. |
| Attach a file | Cancel the picker, remove a file, then try a file with and without a caption. Check size errors. |
| Hold received media | Open or share only the selected part. Cancel the chooser without sending. |
| Lose RCS service | Keep the RCS draft. Require a manual switch to SMS. |
| Receive with the app closed | Check the default SMS app and Android notification settings. Test direct RCS separately after process death. |

## Limits

- Android controls shared message visibility. The app cannot recover records another app never shared.
- Direct RCS needs carrier registration. Group creation and outbound attachments here use MMS.
- Group names and stars stay on the phone. Reactions use quoted text. Forwarding text excludes attachments.
- Sent-message edits, remote deletion, group RCS membership and full cross-app RCS history sync are unavailable.
- Search covers message text and attachment metadata. It does not index words inside photos or documents.
