# MR Phone and MR Contacts: initial design

This document describes the design goals. See the [README](../README.md) for available features and build instructions.

## 1. What it is

Two Android apps on one MR Moqui server, for business and for personal use:

1. **MR Phone.** Messages and calls in one app, like Google Messages plus the phone dialer.
   - One conversation list for every network: SMS, MMS, RCS, MR Moqui chat, Signal, XMPP, Matrix, Telegram, WhatsApp,
     Instagram, Messenger, iMessage, GroupMe and apps with no API (Hinge).
   - Reactions, replies, GIFs, stickers, voice notes, photos, videos, files, search, scheduled send.
   - Calls over a VoIP provider (SIP trunk) with the person's own number, and over MR Moqui between users.
2. **MR Contacts.** One address book for MR Phone, the phone's dialer and every network. A person has all their
   numbers, addresses and network handles on one card.

The two apps share the server and the account; each keeps its own device key (§5.1, D7). MR Phone asks MR Contacts' data for names, photos and
networks. MR Contacts opens MR Phone to call or text.

**The trust bar.**

- **A call does not drop because the network got bad.** It goes down a ladder: wideband VoIP, then low-bitrate VoIP,
  then the carrier's own voice network, and back up when data returns (§5.5).
- **Audio is as clear as the path allows, and the app says which path it is.** HD between MR Moqui users and on SIP
  paths with Opus or G.722. A call to an ordinary phone number crosses the phone network as G.711, which is
  narrowband; the app does not call that HD (§5.5).
- **Nothing fails without a word.** A message shows where it is: saved, sent, delivered, read, failed or not known.
  When a network cannot do a thing, the app does the nearest thing and says so (§5.2).
- **The app shows who can read a message.** The lock shows only when a conversation is end-to-end encrypted. Bridged
  networks say "Your server can read these messages". SMS says "Your carrier can read these messages" (§5.4).
- **A phase is "lab passed" when its judge run passes, and "proven" only after its phone and field rows pass** (§7).

## 2. Sources

| Source | What we take | What we do not take |
| --- | --- | --- |
| Google Messages (the published feature list and the user's daily use) | The feature set and the flows, walked feature by feature in §5.2 | Its code, name, icons, look and Google's servers |
| [Comms-Framework](../../../../../plans/archive/Comms-Framework.md), [Comms-Messaging](../../../../../plans/archive/Comms-Messaging.md), [Comms-Messaging2](../../../../../plans/archive/Comms-Messaging2.md) | Everything they built (§4) and their decisions, including the RCS conflict ([Comms-Messaging §13.4](../../../../../plans/archive/Comms-Messaging.md#134-the-rcs-conflict)) | Nothing is built again |
| HEMP and [Dev-HEMP](../../../../../plans/Dev-HEMP.md) | The process and the `hemp/` file set | |
| [mr-mantle](https://github.com/moqui/mr-mantle) | Party, Person, ContactMech, PartyRelationship, the CardDAV contact services | |

## 3. The connection

| Part | Where | What |
| --- | --- | --- |
| MR Phone APK | `crates/moqui-mobile`, built with `MOQUI_CLIENT_CONF` start path `/phone`, its own package id, label and icon ([Another app](../../../../../crates/moqui-mobile/README.md#another-app)), with the `--phone` roles | Default SMS app, default phone app, Telecom calls, FCM or UnifiedPush, the notification bridge (§5.3) |
| MR Contacts APK | The same crate, start path `/contacts`, its own package id, label and icon, signed with the same key | The Android contacts sync (built), the contact screens. Owns the Android account; MR Phone's sign-in offers it (§5.1) |
| Server | An MR Moqui instance with `mr-mantle` and `mr-phone` | `mr-phone` mounts two apps under `apps.xml`: **Phone** and **Contacts**. Their screens use BasicComms' services and components |
| VoIP provider | Telnyx first (decision D-V4 of Comms-Framework), SIP over TLS with SRTP, SMS and MMS by its API | Holds the person's main number (decision D0) |
| Carrier | The SIM line, kept | Mobile data, emergency calls, and the voice network that step 3 of the ladder and call-through use |

## 4. What exists (the overlap)

Read on mr-moqui `origin/master`, 2026-12-12, and checked against the code by the review.

| Need | Built | Where |
| --- | --- | --- |
| Chat rooms, reactions, replies, edits, voice notes, stickers, files and media tabs, server search | Yes | `basic-comms` Chat, [Comms guide](../../../../../docs/tools/Comms.md) |
| Pin, archive, spam and block per member | Yes | `ChatRoomMember.isPinned`, `archivedEventSeq`, `filterEnumId` (`framework/entity/ChatEntities.xml`) |
| Phone layout of chat, notifications with Reply, codes from texts | Yes | Comms-Messaging phases 1, 2, 21 |
| SMS and MMS through a provider number (Telnyx, Twilio, Sinch), group MMS | Yes, fakes only | `crates/moqui-channels`, [SMS](../../../../../docs/interfaces/SMS.md) |
| SIM texts as the default SMS app | Yes, emulator only | `tauri-plugin-sim-sms`, Comms-Messaging2 MG11, MG12 |
| Business RCS (Twilio, Sinch) | Yes, fakes only | [RCS](../../../../../docs/interfaces/RCS.md) |
| XMPP for local users and federation, JMP numbers | Yes | `crates/moqui-xmpp`, JMP-Chat |
| iMessage (BlueBubbles), GroupMe, mesh radios | Yes, fakes only | `crates/moqui-channels` |
| End-to-end encrypted rooms (Olm and Megolm), on by default for direct rooms with devices; calls (SFrame) | Yes | [Chat-Keys](../../../../../docs/interfaces/Chat-Keys.md), Comms-Framework C7, W8 |
| SIP trunks, voicemail, call handling, ring groups, IVR, registrar, caller-ID grants | Yes, provider profiles not verified | `crates/moqui-sip`, `crates/moqui-host/src/sip`, `PhoneNumberUser`, [SIP](../../../../../docs/interfaces/SIP.md) |
| Opus FEC and DTX; RED; jitter buffer with PLC | Yes | `crates/moqui-audio/src/opus.rs`; `crates/moqui-rtc/src/sfu/mod.rs`; `crates/moqui-rtc/src/audio` |
| ICE restart, 60 s reconnect grace, TURN over TCP and TLS 443, quality icon, direct path | Yes, not on a real phone | Comms-Messaging §8.3 |
| Default phone app, Telecom calls, Bluetooth routing, call screening, emergency on the SIM | Yes, emulator only | `CallConnectionService`, `tauri-plugin-sim-dialer`, MG10 |
| A number's fallback when the server is away | Yes | `moqui.call.PhoneNumberFallback` |
| Push to one app of the phone | The field only: `WebPushSubscription.appId`; every build sends `org.moqui.mobile` and no sender can name an app. P1 builds the rest | `framework/entity/SecurityEntities.xml` |
| Android contacts sync over CardDAV | Yes, emulator only | `ContactsSyncAdapter`, Mantle `ContactDavServices`, MG7 |
| One person across networks | Yes | `moqui.chat.ChatPerson`, `ChatPersonAddress` (phase 22) |
| Who a caller is | Yes | the `call-context` shell provider ([Comms](../../../../../docs/tools/Comms.md)) |
| A second APK with its own id, name and icon | Yes, with limits | `crates/moqui-mobile/README.md` "Another app" |

Not built, though it may look built: search inside encrypted rooms on the device
([Future-Plans](../../../../../plans/Future-Plans.md), Comms), personal RCS.

## 5. The gaps and their design

Framework work goes to mr-moqui as a generic capability. App work goes in this component. Every new adapter and
job follows the repository's failure tolerance: one failing network, number or item logs an error that names it, and
the rest go on.

### 5.0 The number (decision D0, first)

Personal RCS needs the number on a SIM with Google Messages. A number on the VoIP provider cannot have personal RCS
([Comms-Messaging §13.4](../../../../../plans/archive/Comms-Messaging.md#134-the-rcs-conflict)). The SIM and the RCS
bridge must never serve one number. So the person chooses one:

| Choice | Main number on | RCS | Default SMS app on the phone | Calls | Step 3 and call-through | Emergency |
| --- | --- | --- | --- | --- | --- | --- |
| **A (recommended)** | Telnyx (ported) | **No personal RCS.** Others see SMS and MMS. Business RCS possible | MR Phone (SIM texts, for the step 3 proof and the SIM line's own texts) | VoIP with the ladder, the main number as caller ID | The SIM line, a second number nobody needs to know | SIM line |
| B | The SIM | Personal RCS through the Google Messages web bridge (P12) | Google Messages (it must hold the role for RCS); MR Phone's SIM texts are off | Carrier calls only; no VoIP number, no ladder | Not needed | SIM |
| C | Both: Telnyx number and a SIM line with RCS | RCS on the SIM number only, through the bridge | Google Messages; step 3's proof text then goes through the bridge, so the server-started handoff is off and only the phone-started one runs | VoIP on the Telnyx number | SIM line | SIM line |

What else choice A changes, before the port:

- **Codes by text.** After the port the number is a VoIP number. Some banks and sign-in services refuse to send codes
  to VoIP numbers. Move those accounts to the SIM line's number, or keep them on choice C.
- **10DLC.** Texts from the provider number need a US 10DLC brand and campaign (a sole-proprietor brand for a person),
  with its limits. Texts are blocked until the registration is approved; the port waits for it.
- **Satellite texts.** Carrier satellite texting (direct to cell, the case with no signal in the mountains) works only
  on the SIM's number. The SIM line keeps it.

The choice the person asked for, "works with RCS", is met only by B or C. A is recommended because the person asked
first for calls that hold, which need the number on the VoIP provider. A needs a carrier plan with voice and data,
which the person keeps. The rest of this plan assumes A, and marks what changes under B or C.

### 5.1 Two apps on one phone (framework)

Gaps: a second APK takes the `org.moqui.mobile:` links; the sign-in is per APK. The server keeps `appId` on each
push registration (`WebPushSubscription.appId`), but every build sent `org.moqui.mobile` and no sender could name an app.

- Each build's link scheme comes from its package id. SSO, room and call links name the app that asked for them.
  A second build's SSO hand-back is `<its id>:/sso`: the server's `app-redirect-uris` must list it.
- Push: each build sends its package id and the kinds it takes (`MOQUI_ANDROID_PUSH_KINDS`); `send#WebPush` takes
  `appIdList`. MR Phone builds with all kinds, MR Contacts with `contacts`, so a ring never reaches MR Contacts.
- One sign-in, the safe part: the APK that turned on the contacts sync (MR Contacts) owns the Android account, with
  the server and user name in its user data. The other APK reads them, only when both are signed with the same key
  (Android's rule, and a signature check), and its sign-in offers that account. The person signs in once more there,
  by single sign-on in a browser that is signed in already, or by the password.
- Left out, not safe: one device key or session for both APKs. AccountManager keeps its data outside the Android
  Keystore; one key for two apps cannot be revoked for one app, and one sign-out would end both apps' push; the
  server would need a new path that makes a key from a key. Each APK keeps its own key. Open decision D7.
- An app root may name its own favicon and manifest icon and name (§5.7).

### 5.2 Messages like Google Messages (app, with framework gaps)

The Phone app's home is the conversation list. The screens are XML screens in this component that reuse BasicComms'
chat components and services, with a `.qvue` only where XML widgets cannot do the screen (the conversation and the
composer, as BasicComms' Chat does), and its tui twin ([Practices-App-Dev](../../../../../docs/dev/Practices-App-Dev.md)
§6). Nothing in the chat data model is copied.

**Mobile architecture**

Use standalone web pages for the two launch routes, /phone and /contacts.
Each page loads its own HTML, CSS and JavaScript. Use authenticated XML transitions for paged JSON.
Keep the current filter in the URL fragment. Keep results in memory only.
Use a retry action on failure. Never show an old response after a newer search.
Keep one owner for the call, chat and key state. Open those screens in the existing client.
Keep the XML lists for desktop, terminal and record actions.

**Mobile screen design and checks**

Use Signal for visual design. Follow the centered title, avatar rows, quiet timestamps and blue unread markers.
Use Google Messages for interactions. Keep Start chat within thumb reach and show filters during search.
Use the same composer for attachments, reactions, replies and voice notes across networks.
Keep unsupported actions out of the composer. Show the network and its privacy limits before sending.
Keep the app's own icons and the server's access labels.

1. Lead with search and a clear action to start a chat. Put folder actions in one menu.
2. Show the sender, preview, time and unread state together. Keep the network and who can read it visible.
3. Open one conversation. Put Back beside the person's name. Return to the conversation list without opening a second inbox.
4. Use rounded incoming and outgoing bubbles, centered time labels and a rounded composer. Keep reactions next to the message.
5. Test the list, send, reaction, search and return with an account that has only MR_PHONE_USERS.
6. Check the contact card and the phone links on a device. Check narrow screens and large text before release.

**The walk of Google Messages, feature by feature:**

| Google Messages feature | MR Phone | Phase |
| --- | --- | --- |
| Conversation list, unread, pin, archive, mute, delete, block, spam folder | Built data (§4); new list screen | P3 |
| One person's thread across networks, network picker beside Send | Gap: a person view that merges the person's rooms from `ChatPersonAddress` by time; the composer sends to the room of the network picked | P3 |
| Reactions, reply, copy, forward, star, delete for me and for everyone, edit | Built in chat; fallback rule below for networks without them | P3, P7 |
| Emoji, GIF, sticker, photo, video, file, voice note, location, contact card | MR Phone adds a local GIF picker and personal vCards to the chat composer | P3, P6, P7 |
| Voice note transcript | Built engine (speech to text, [Machine-Learning](../../../../../plans/archive/Machine-Learning.md)); gap: a Transcribe action on a voice note, off for encrypted rooms unless done on the device | P3 |
| Scheduled send, message reminders | Built (phase 15, Comms-Messaging2 MG2). In an encrypted room a message goes at its time only if the app is open; otherwise when it next opens, marked sent late (the on-time send is in Future-Plans). The composer says so | P3 |
| Disappearing messages, view once | Built (phase 16) | P3 |
| Mark all read | Gap, small | P3 |
| Search: all conversations and one, by person, date, kind (photos, videos, links, files) | Built on the server for plain rooms. Gap: search on the device inside encrypted rooms (in memory over what it decrypted, the decided design) | P3 |
| One-time codes: copy from the notification, delete after 24 h | Built (phase 21) | P3 |
| Smart reply and suggested actions | Gap, optional: suggestions by Assist on plain rooms only; never on encrypted rooms | Later |
| Notifications with Reply, mark read, bubbles | Built (phase 2). Encrypted rooms show no text in the notification (decided); a setting to show it on this device is the Later item in Future-Plans | P3 |
| Group chats, group name and photo, group MMS | Built (Telnyx group MMS is at most 8 recipients) | P3 |
| Messages on the computer | Built: the same server in the browser and the desktop app | — |
| Delivery and read receipts, typing | Per network capability | P3 |
| Spam protection | Built (phase 11) | P3 |
| Calls: dialer, recents, voicemail with transcript, call screening, spam calls | Built (MG10, Voicemail) | P4 |

**The feature fallback rule.** Each adapter declares what it can do (the capability matrix,
[Chat-Bridges](../../../../../docs/interfaces/Chat-Bridges.md)). When a network cannot do a feature, MR Phone does the
nearest thing and marks it:

| Feature | Network cannot do it | MR Phone does |
| --- | --- | --- |
| Reaction | SMS, MMS | Sends the text form that Google Messages and iPhones show: `👍 to "…"`. A text in that form that comes in becomes a reaction |
| Reply to a message | SMS, MMS | Sends the text with a short quote line |
| Edit | SMS, MMS, some bridges | Sends a correction `* …` as a new message. The local bubble shows "edited, sent as a new message" |
| Delete for everyone | SMS, MMS | Not offered. "Delete for me" only |
| GIF, sticker | A text-only network | Sends the link |
| Voice note | SMS | Sends it as MMS audio, or a link if it is over the carrier limit |
| Read receipt, typing | Most bridges | Not shown. The state stops at "delivered" or "sent" |

**GIFs.** MR Phone searches 12 bundled animations by name and keyword. Search stays on the user's server.
The composer attaches the selected file to the draft. Carrier delivery depends on MMS support and size limits.
Keep external catalogs optional. Follow the [provider rules](https://developers.giphy.com/docs/api/best-practices/) for any future integration.

**Contact cards.** Show the name, phone and email from the default personal book.
Only those displayed fields go into the vCard. Exclude private notes, photos and internal IDs.

**Other apps.** Open the device chooser with new text only. The user chooses the destination and recipient.
This route does not synchronize history or report delivery. The destination app controls privacy.

### 5.3 Networks (framework adapters)

The rule: an official API first. A bridge that copies a personal account is experimental, behind a cargo feature,
off by default, with the network's terms and the server's plaintext copy shown at setup.

| Network | Status | Path | Limits and compliance |
| --- | --- | --- | --- |
| SMS, MMS | Built | The provider number (choice A) or the SIM (choice B) | US 10DLC registration for the provider number before texts go out (the operator's step, shown in setup). Telnyx group MMS at most 8 recipients |
| RCS, business | Built, fakes only | Twilio, Sinch RBM | A vetted brand and a carrier launch |
| RCS, personal | Gap | Google Messages web bridge (`libgm`, AGPL sidecar), only under choice B or C | Server holds plaintext; against Google's terms |
| MR Moqui chat | Built | Direct | End-to-end encrypted (§5.4) |
| XMPP, JMP | Built | `moqui-xmpp` | |
| Signal | Gap | `signal-cli` as a linked device, run by the operator (the Future-Plans design) | Server holds plaintext; Signal can unlink an idle device |
| Telegram | Gap (the bridge type `CbtTelegram` exists, no adapter) | TDLib (official client library, BSL-1.0) for a personal account, the Bot API for business | One session per account: the adapter runs on one node by leader election |
| WhatsApp | Gap | Business: Cloud API. Personal: experimental bridge | Cloud API: the 24-hour window, templates, Meta app review; a number on the Cloud API cannot also be used in the WhatsApp app. Personal is against WhatsApp's terms |
| Instagram, Messenger | Gap | Business and creator accounts: Meta's messaging APIs. Personal: experimental bridge | The 24-hour window and app review. Personal is against Meta's terms |
| Matrix | Gap (C6) | Client and federation APIs in Moqui | Later |
| iMessage, GroupMe | Built, fakes only | BlueBubbles, GroupMe API | |
| Hinge and other apps with no API | Gap | **The notification bridge** (framework, Android): a `NotificationListenerService` files each `MessagingStyle` notification of the apps the person turns on; a reply goes back through the notification's own Reply action (`RemoteInput`) | P9 starts with a spike on the real app: if its notifications carry no text or no Reply action, the path is read-only or refused, and the screen says so. Text only, no history, the app must be on the same phone. A sideloaded APK on Android 13+ needs "Allow restricted settings" before the listener can be turned on; setup shows the steps |

**One path or many for the personal bridges.** The bridge type `CbtMatrixAppservice` exists, and Future-Plans' C6c
(the Matrix appservice API) would let the existing mautrix bridges (Signal, WhatsApp, Meta, Telegram, Google
Messages) plug in through one API. P10 starts by comparing that path with one adapter per network: build cost, what
each carries (reactions, edits, media, receipts), and how many outside processes the operator runs. The cheaper path
that carries §5.2's features wins; the choice is recorded in P10's analysis.

### 5.4 Security: the protocol (decision D1)

The person asked for the most secure protocol. The ranking, for messages between MR Moqui users:

| Protocol | Forward secrecy | Heals after a key leak (post-compromise) | Post-quantum | In MR Moqui |
| --- | --- | --- | --- | --- |
| Olm (1:1) and Megolm (groups) | Yes; Megolm only per session | Olm yes; **Megolm no** | No | Built |
| Signal protocol with PQXDH and the SPQR ratchet (2025) | Yes | Yes for 1:1; groups use Sender Keys, which heal about as poorly as Megolm | 1:1 yes (key exchange and ratchet) | No |
| **MLS (RFC 9420) with the X-Wing suite (X25519 with ML-KEM-768)** | Yes | **Yes, also in groups** | Key exchange yes; signatures stay Ed25519 | No |

**Decision D1: MLS with the X-Wing suite is the target for all MR Moqui rooms, direct and group.** MLS itself is an
IETF standard (RFC 9420) and heals groups after a key leak; Megolm does not. The X-Wing suite is still an IETF draft;
`openmls` (MIT) has it through its libcrux provider. Signal's protocol is as strong for one-to-one, but it has no
standard group protocol, and its library (libsignal) is AGPL.

What it costs, honestly:

- Client encryption today is matrix-sdk-crypto (WASM). Cross-signing, key backup and the SFrame call keys (sent as
  Olm to-device messages) all ride on it ([Chat-Keys](../../../../../docs/interfaces/Chat-Keys.md)). S1 replaces that
  SDK, not only a session layer: device verification, backup, recovery, call-key delivery and the encrypted-file keys
  move to MLS.
- Matrix interop for encrypted rooms (C6 with Element) goes away for MLS rooms.
- So S1 is two steps. **S1a, a spike:** openmls with X-Wing built to WASM in the WebView and the desktop, its storage,
  a group of 3 devices with add, remove and a key update, and an SFrame call key from an MLS exporter. **S1b, the
  replacement**, only if S1a passes, with a migration: new rooms on MLS, existing rooms stay on Megolm until their
  members move them. S1a also designs the server's part: the server orders each group's commits (MLS's delivery
  service) and holds key packages; and a key-update policy (each device updates its leaf at least weekly and after
  any membership change), without which MLS does not heal after a key leak.
- On-device search in encrypted rooms (P3) searches the decrypted text in memory, so it does not depend on the
  protocol and does not wait for S1.
- Until then, the built Olm and Megolm stay in use, on by default for direct rooms with devices.
- Encrypted rooms keep the same limits (no server search, no bridges, no server previews).
- The real exposure is the bridges and SMS, whatever the protocol: every bridged conversation shows "Your server can
  read these messages", and SMS shows "Your carrier can read these messages".
- Calls: SRTP with SDES on TLS to the trunk, DTLS-SRTP to the phone, SFrame end to end between MR Moqui users. A call
  to a phone number is decrypted at the trunk; the call screen says so.

### 5.5 Calls that hold (framework)

Provider: Telnyx. The carrier plan stays for data, step 3 and call-through.

**Audio clarity, honestly.** HD needs both ends:

| Call | Codec end to end | HD |
| --- | --- | --- |
| MR Moqui user to MR Moqui user | Opus | Yes |
| To a SIP address or a provider that takes Opus or G.722 | Opus or G.722 | Yes |
| To an ordinary phone number | Opus to the server, then G.711 over the phone network | No, narrowband. The app shows no HD mark |
| Step 3 (carrier voice) | The carrier's codec to the carrier's network, then G.711 across the phone network to Telnyx | No, narrowband |

**The ladder.** The phone measures loss, jitter and round trip every second (`getStats`, built). The server measures
its side from RTCP and the media flow.

| Step | Path | Audio | Who moves the call |
| --- | --- | --- | --- |
| 1 | VoIP over Wi-Fi or mobile data | Opus wideband, 24–32 kbit/s, FEC; RED on calls that are not end-to-end encrypted (the encrypted page leaves RED out) | — |
| 2 | VoIP, weak network | Opus 18 kbit/s with in-band FEC (libopus codes FEC at 18 kbit/s from about 11 % expected loss; at 16 kbit/s only at 25 %, which a browser never sets), 20 ms frames, audio only. The media server passes each receiver's loss back to the sender (the worst receiver's RTCP loss), so a sender on a clean uplink still codes FEC for a lossy downlink. That relayed loss is only for FEC: the phone's ladder and "Your network is weak" read the uplink loss the media server measured itself, which it sends on the call socket | The phone, after 3 s of bad measures of its own network; back up after 10 s of good ones |
| 3 | The carrier's voice network | Carrier voice, joined to the same call | Both ends race; the first one that connects wins (below) |

Step 2 is a P4 spike first: how the WebView's WebRTC encoder takes a lower bitrate (`RTCRtpSender.setParameters`
`maxBitrate`) and longer frames (`ptime`/`maxptime` by renegotiation), and what the server's own Opus encoder
(`crates/moqui-audio/src/opus.rs`, 20 ms frames today) must change for the SIP side. If longer frames need a
renegotiation that costs audio, step 2 keeps 20 ms frames and lowers only the bitrate.

**Which calls step 3 serves.** A carrier leg can join only a call whose media the server can read: calls to and from
phone numbers and SIP addresses. An end-to-end encrypted call (SFrame, every call in an encrypted room) adds no phone
leg and is never lowered (Comms-Framework W8). For those calls:

- By default, step 3 is not offered. When data fails, the call shows "Reconnecting…" for the 60 s reconnect grace
  (built), then ends with "Lost the data connection" and a Call back by carrier button.
- An opt-in setting, "In encrypted calls, allow the cellular fallback" (decision D8), lets the Owner accept a lowered
  call in advance. Then step 3 joins a carrier leg, both sides see "Encrypted to the server only" at once, and either
  side can end the call. This is a deliberate, visible exception to W8's rule and is built in mr-moqui only behind
  that setting.

Step 3 in detail:

- **What Android allows.** An app, even the default phone app, can send DTMF on a carrier call
  (`Call.playDtmfTone`), but it cannot hear the call's audio or the DTMF that comes in (that needs
  `CAPTURE_AUDIO_OUTPUT`, a system permission). So the phone never waits for a challenge by audio. The default SMS app
  does receive the SIM's texts with no data connection (they go over the cellular network).
- **Arming.** At call start, while data is up, the server sends the phone, over the call's secure socket, a fresh
  random handoff key for this call leg. The phone keeps it in memory with the call-through number. Under choice B
  there is no step 3.
- **When step 3 starts.** Not on a single drop. The server starts it first, 12 s with no media from the phone
  (`calls/handoff@no-media-seconds`; not the 60 s reconnect grace, which stays for web pages). The built page restarts
  ICE 1.5 s after its connection goes `disconnected` (a few seconds after the loss) and joins again 8 s after that; the
  phone starts its own step 3 only when that join has not connected 4 s later, about 15 to 19 s after the loss (mr-moqui
  docs/interfaces/SIP.md "Step 3: the carrier network"). So a normal Wi-Fi to data change never starts step 3.
- **Phone-started handoff (fastest).** The phone dials the call-through number over the carrier and sends, by DTMF,
  the leg number, a counter and a short code: an HMAC of them under the handoff key. The server accepts each code
  once, joins that leg to the same CallSession, and ignores a replay. No ringing on the phone.
- **Server-started handoff.** The server first sends a text from the trunk to the SIM number with its proof: an HMAC
  under the handoff key of the call leg and the time. MR Phone, as the default SMS app, checks it and arms auto-answer
  for the next call from the trunk's number for 60 s. Then the server calls the SIM line. MR Phone answers only that
  call, and opens the microphone at once. A spoofed caller ID with no valid text rings like any other call, labelled
  "Continue your call?" only if a handoff is armed, so the person decides. A spoofer cannot make the proof without the
  handoff key, and the code that the phone sends back is single use.
- **Wi-Fi calling.** When the phone has Wi-Fi but the server cannot be reached over it, the carrier call of step 3
  may itself go over the carrier's Wi-Fi calling. Step 3 needs only that the carrier can carry a voice call.
- **The gap.** The other side hears "One moment" for 5 to 15 s while the carrier call connects. The call does not hang
  up. The history records the gap.
- **Back up.** When data returns and stays good for 10 s, the phone joins by VoIP (`move#Call`, built), and the server
  ends the carrier leg once the VoIP media connects.
- **Call-through for a new call with no data.** MR Phone dials the call-through number and sends the destination and
  a single-use code by DTMF: an HMAC under a call-through key that the phone got while it had data. The server checks
  the SIM number and the code under the built voice fraud policy (destination limits, rate limits,
  `System/Voice/Fraud`), then dials the destination with the person's main number as caller ID. A PIN is used only
  when the person dials the access number by hand from another phone.
- **What the far side sees.** A call that rings the SIM shows the trunk's number unless the trunk presents the
  caller's number on the forward, which is not built (Future-Plans); P5 builds it where Telnyx allows it.
- **Where step 3 helps.** In the US, carrier voice is VoLTE, which needs LTE but not working internet data. Step 3
  saves a call when the internet path fails (a captive portal, a dead backhaul, a blocked VoIP port, a congested cell)
  and the LTE voice bearer still works. It cannot save a call when the phone has no LTE signal at all; the trust bar
  says "while any network can carry voice" for that reason.
- **Inbound with no data.** The number rings the app and, at the same time or after a delay, the SIM line
  (`CallHandlingSetting.ringMobile`, built: the mobile rings as a call through the trunk). Gap: "press 1 to accept" on
  the mobile leg (in Future-Plans), so the carrier's voicemail never takes the call; and ringing the mobile at once
  when the server has no connection to the phone. (`PhoneNumberFallback` is a different thing: the edge node's rule
  while the server itself is away.)
- Emergency calls stay on the SIM (built).

Other gaps: the receiver-loss relay does not cross media nodes, so in a room over several nodes a sender does not code
FEC for a lossy subscriber on another node (review P4c L3); adaptive Opus bitrate on the audio leg (today only the
video layer adapts); RTCP and SRTCP on SIP legs;
**HD on SIP:** the trunk offer lists PCMU, PCMA, Opus in that order and the answer takes the offerer's order, and
G.722 is offered only to desk phones ([SIP](../../../../../docs/interfaces/SIP.md)). P4 adds a per-trunk-profile codec
order with Opus and G.722 first, checked against the live trunk in P2's profile.

### 5.6 MR Contacts (app)

Mantle owns contacts (Party, Person, ContactMech). The framework keeps only `ChatPerson` for chat. MR Contacts links
the two.

- **List** with search, favorites at the top, groups, and the letter rail. **Card** with photo, all numbers, emails,
  addresses and network handles; Call, Text, Video and the network for each; notes; recent calls and messages.
- **Edit, merge duplicates** (by number, email and name), **import** the phone's other contacts once, **share** a
  contact as a vCard message, **import** a vCard (`moqui-lib` `pim/vcard.rs`, built).
- **Caller names everywhere:** MR Phone fills the `call-context` shell provider from Mantle, and the same lookup names
  texts on every network.
- **Sync:** the Android contacts account over CardDAV (built). Add CardDAV sync-collection and categories (the
  Remaining-Work gaps), so favorites and groups reach the phone.

### 5.7 Icons

- MR Phone: an old telephone (a desk phone with a handset on its cradle and a rotary dial). Launcher icon and favicon.
- MR Contacts: options in [`../icons/`](../icons/), E by default. The person chooses (D5).
- Each app root names its own icon for the manifest and favicon.

### 5.8 Business and personal (app)

- Several numbers per person: a business number and a personal number on the trunk (`PhoneNumber`), each with its
  caller-ID grant (`PhoneNumberUser`, built). The caller ID picker on every call; the default follows the contact
  (a business contact gets the business number).
- Conversations of a business number are kept apart: a filter in the list (All, Business, Personal), and a business
  number's texts can go to a ring group or a shared room (built routes).
- Per number: business hours and after-hours voicemail (built call handling and schedules), its own greeting.

## 6. Data model

Existing entities first.

| Concept | Entity |
| --- | --- |
| Person, contact, numbers, emails | Mantle `Party`, `Person`, `ContactMech`, `PartyContactMech` |
| Favorites, groups | Mantle `PartyClassification` or `ContactList`, decided in P6's analysis |
| A person on chat networks | `moqui.chat.ChatPerson`, `ChatPersonAddress` |
| Conversations, messages, reactions, files | `moqui.chat.ChatRoom`, `ChatEvent`, `ChatAttachment` |
| Pin, archive, spam per user | `ChatRoomMember.isPinned`, `archivedEventSeq`, `filterEnumId` (built) |
| A network account | `moqui.chat.ChatBridge` (new types `CbtSignal`, `CbtNotification`; `CbtTelegram` exists) |
| Calls, legs, quality, step changes | `moqui.call.CallSession`, `CallLeg` (`qualityJson`; a new leg type for the carrier leg) |
| Numbers, trunk, fallback, caller ID | `moqui.call.PhoneNumber`, `VoiceTrunk`, `CallHandlingSetting.ringMobile`, `PhoneNumberUser` |
| Call-through access and handoff tokens | new `moqui.call.CallThroughAccess` (access number, allowed SIM numbers, PIN hash); a handoff token per call leg, kept hashed and short-lived |
| Push target per app | `WebPushSubscription.appId` (built) |
| MLS groups and key packages | new entities in the S1 phase's design |

## 7. Checks and the judge

**Who judges.** A separate agent run, in its own context, that never sees the builder's notes.

1. **Before the build**, the judge writes the phase's test scenarios in `hemp/scenario/` from the stories and the
   rows below. The builder makes them pass; it does not write or change them.
2. **After the build**, the judge runs every row of the phase, records each result with its command and output in
   `hemp/review/<Phase>.xml`, and reads the code against the stories.

**The verdict has three levels.** A row is *lab* (the judge runs it), *phone* (the emulator, which the judge drives
through the T3 device tools, or a real phone, which the person runs) or *field* (a live number or the mountains, which
the person runs). For rows the person runs, the judge writes the steps and what to record, then reads the evidence
the person brings back (logs, `qualityJson`, recordings) and decides. "Not run" is never a pass. Each row names its
suite: a Rust or spec regression test (under 15 s), an acceptance test (`test/acceptance/client`), or a slow test marked
`slow` that runs only with the person's permission.

| Phase level | Needs |
| --- | --- |
| Lab passed | Every lab row passes. The phase may merge |
| Phone passed | Also every phone row, on the emulator (`scripts/android-phone.sh`, `android-md6.sh`) and on a real phone where the row says so |
| Proven | Also every field row. Only "proven" is called working |

| Check | Level | Pass |
| --- | --- | --- |
| Specs | lab | `moqui test mr-phone` and the touched components pass; access cases follow [Practices-App-Dev](../../../../../docs/dev/Practices-App-Dev.md) (per rule, with a denied user for each rule) |
| HEMP | lab | `moqui check --hemp` reports no broken link. Each activity has an overlap (with an `existing` link where a screen, form, transition, service or REST path covers it; entities and Rust code are named in its text) or a gap with code tagged to it (`moqui refs --hemp`) |
| Walk | lab | One client walk per app (`moqui test-client`): list, open, send, react, search, call, card |
| Encryption label | lab | A spec per room kind (encrypted, plain, bridged, SMS): the lock and the "who can read" line match the room's real state |
| Fallback rule | lab | For each adapter, a spec sends each feature of §5.2 and gets the declared result or the fallback, never a silent drop |
| Audio under loss | lab: counts are a Rust regression; the score is an acceptance test, marked slow if over 30 s | A new harness on the `crates/moqui-rtc` testnet with an adaptive client model (it changes Opus bitrate as the phone will), a fake trunk and a fake SIM leg. Loss follows a Gilbert-Elliott two-state model with geometric bursts (mean 3.5 packets). The regression counts concealed frames and gaps: at 5 % random loss under 2 % concealed; at 20 % burst loss on step 2, a plain call (FEC and RED) has no gap over 200 ms, and an end-to-end encrypted call (FEC only: RED is left out of SFrame calls) recovers frames by FEC and has no gap longer than its longest loss run. A loss run over 200 ms is an outage, not loss a codec can hide: no audio can come back for it, so it counts toward the ladder (the no-media rule and step 3), not against this row. Later: redundancy inside the SFrame payload, so encrypted calls get RED's cover too. The acceptance test decodes the audio and scores it against the clean source with ViSQOL (Apache-2.0, a separate tool, not a Rust dependency): at 5 % loss within 0.3 of the clean call; at 20 % burst loss above the G.711 baseline |
| Ladder | lab (Rust regression) | In the harness: a drop to 16 kbit/s moves to step 2 within 4 s; a Wi-Fi to data change (new address, ICE restart, join again) does **not** start step 3; total data loss starts step 3 within 13 s by either end and keeps one CallSession; data back moves to step 1; an end-to-end encrypted call gets no carrier leg unless D8's setting is on, and then both sides get the "Encrypted to the server only" notice |
| Spoofing | lab (Rust regression and a Kotlin unit test of the phone's rules) | Server side: a handoff or call-through leg with a wrong or replayed code joins nothing. Phone side: a call from the trunk's number with no valid proof text is not auto-answered; a proof text with a wrong HMAC or an old time arms nothing |
| Spoofing on a phone | phone (emulator by the judge: `adb emu sms send` and `gsm call` are network events, not UI input) | A proof text then a call from the trunk's number: answered at once. A call from the trunk's number with no text: rings normally. A text with a wrong proof then a call: rings normally |
| Contacts | lab and phone | Specs for import with merge, merge of two cards, favorites and groups; on the emulator, favorites and groups in the phone's Contacts after a sync, and the card's name on a ring and a text |
| SIM texts | phone (real, by the person) | Under choice A: the step 3 proof text received with mobile data off; a GIF and a voice note sent to an SMS contact arrive as MMS within the carrier's limit |
| Apps on the phone | phone (emulator by the judge) | Two APKs: a call link opens MR Phone with no chooser; a ring reaches MR Phone only; one sign-in serves both; the default roles; the notification bridge reads and replies to a test app |
| Calls in | phone (emulator, then real) | A call rings MR Phone with the app swiped away, in Doze, and after a reboot, over FCM and over UnifiedPush: 50 calls, every one rings within 3 s or rings the SIM line; no call is missed without a missed-call entry |
| Handover | phone (real, by the person) | Wi-Fi to mobile data and back during a call: no drop, under 1 s of lost audio |
| Live trunk | field (by the person) | On a new Telnyx number, not the ported one: registration, a call each way, TLS and SRTP, the codecs, DTMF, call-through and both handoffs; then `'telnyx'` verified in `Voice.js` |
| Adapters live | field (by the person) | For each network built (Signal, Telegram, Meta, RCS): the fallback rule's sends against the real network, with the result per feature recorded |
| Field test | field (by the person) | 30 calls made and 30 taken, in at least two places with weak data: no call drops while the carrier has voice; each call's `qualityJson`, step changes and gaps recorded, beside a carrier call at the same place as the baseline; the score per call no worse than that baseline. In `plans/field-tests.md` |

Slow tests and live checks run only with the person's permission for that check.

## 8. Phases

| Phase | Scope | Where |
| --- | --- | --- |
| P0 | (this change) The component, this plan, the HEMP set and the icon options | mr-phone |
| P1 | Two APKs on one phone: a link scheme per app package, the push app id per build, one sign-in through AccountManager, and an app root's own favicon and manifest icon | mr-moqui |
| P2 | Live trunk on a new Telnyx number (not the person's main number): the profile check and the 10DLC setup notice. The port of the main number waits until P5 is phone passed | mr-moqui, mr-phone |
| P3 | MR Phone's conversation list, the person view across networks and the conversation screen like Google Messages, on BasicComms; on-device search in encrypted rooms | mr-phone, mr-moqui |
| P4 | Calls that hold, part 1: the step 2 spike, the audio harness, adaptive Opus bitrate, RTCP on SIP legs, step 2 | mr-moqui |
| P5 | Calls that hold, part 2: step 3 with handoff keys and both handoffs, the encrypted-call rule and D8's setting, back up, call-through, press 1 on the mobile leg; then the person ports the main number | mr-moqui |
| P6 | MR Contacts: list, card, edit, merge, import, vCard share, favorites and groups over CardDAV, caller names in MR Phone | mr-phone, mr-mantle |
| P7 | The feature fallback rule for SMS and MMS, and GIF search through the server | mr-moqui, mr-phone |
| P8 | Business and personal numbers: caller ID per contact, the list filter, per-number hours and voicemail | mr-phone |
| P9 | The notification bridge for apps with no API (spike on Hinge first) | mr-moqui |
| P10 | The bridge path compared (the Matrix appservice API vs one adapter per network, §5.3), then Signal and Telegram on the chosen path | mr-moqui |
| P11 | WhatsApp, Instagram and Messenger: business APIs, then the experimental personal bridges | mr-moqui |
| P12 | Personal RCS through the Google Messages web bridge, only under choice B or C | mr-moqui |
| S1a | Spike: openmls with the X-Wing suite in the WebView and the desktop, a 3-device group, an SFrame key from MLS (D1) | mr-moqui |
| S1b | Only if S1a passes: MLS replaces the client encryption SDK for new rooms, with the migration | mr-moqui |
| F1 | The field test and the review of every story | mr-phone |
| Later | Matrix (C6); smart replies; iOS (CallKit, PushKit) | mr-moqui |

## 9. Decisions

| # | Question | Default (recommended) |
| --- | --- | --- |
| D0 | Where the main number lives | A: ported to Telnyx, SIM line kept for data, step 3 and emergency (§5.0) |
| D1 | The message protocol | MLS with the X-Wing suite, after the S1a spike; Olm and Megolm until then (§5.4) |
| D2 | Personal RCS | Follows D0: none under A; the bridge under B or C |
| D3 | GIF provider | Use the bundled catalog by default. Keep search on the user's server. |
| D4 | VoIP provider | Telnyx |
| D5 | The MR Contacts icon | The person chooses from `icons/` (E selected for this build) |
| D6 | Personal bridges against a network's terms | Experimental, off by default; the operator turns each on |
| D7 | One device key shared by MR Phone and MR Contacts | No: each APK signs in and keeps its own key; the sign-in offers the other APK's account (§5.1) |
| D8 | The cellular fallback in end-to-end encrypted calls | Off by default (the call ends after the reconnect grace); the Owner may turn on "allow the cellular fallback", which lowers the call to "Encrypted to the server only" with a notice to both sides (§5.5) |
