# MR Phone

> **In development, and not ready for production.** The full notice is at the top of the
> [mr-moqui README](https://github.com/moqui/mr-moqui#readme).

MR Phone brings calls, messages and contacts together in one polished Android app.
Use your SIM for calls and texts, make internet calls through SIP, or message people through any chat provider your [MR Moqui](https://github.com/moqui/mr-moqui) server supports.
Open local calls, the keypad and device contacts without signing in.
[Set up your server, SIM, Google Messages and JMP](SETUP.md).

The app opens on **Chats**. The tabs run left to right in this order.

- **Chats** reads SMS and MMS conversations directly from Android after permission. Search by name, number, text or MMS filename.
  Tap search to filter photos, videos, audio, files and links. Open an attachment with an Android viewer.
  Use **Start chat** or select **Send message** from a contact. The SMS composer sends through your default SMS SIM.
  Hold a message to react, reply or copy. Reactions use quoted text so other clients can read them.
  After carrier setup, eligible phone numbers use direct RCS first. Choose SMS explicitly to switch.
  RCS history stays encrypted on the phone. Chats, search, contacts and SIM calling work without a server account.
  Google Messages notification previews are optional.
  Chats reads RCS copies available in Android’s shared message store. Private history stays in the original app.
  See [messaging workflows and limits](android/WORKFLOWS.md) for group MMS, attachments and message actions.
  For an optional server copy of SIM SMS and MMS, see [server sync](SETUP.md#texts-on-the-server).
  Changing the default SMS app can turn off Google Messages RCS.
- **Chats → Chat options → Settings → Google Messages previews → Connect Google Messages** shows active notification previews on this phone.
  Reply inside MR Phone when Google Messages provides a Reply action. No desktop or server is required.
  Google Messages controls RCS and SMS. Open Google Messages for full history and new recipients.
- **Contacts** reads your Android phone book after permission. Search names and numbers locally.
- **Calls** offers the Android default phone role, recent and missed calls, and SIM selection.
  Tap the information icon for up to eight recent connected calls. Tap Clear to erase the records.
  Each entry shows available disconnect details and whether the call screen or notification requested End.
  Android can also report Wi-Fi calling changes and app exits. An exit near a call does not prove it caused the disconnect.
  These local records exclude phone numbers, names and audio. The app skips recognized emergency calls.
- **Keypad** works without the server. Hold 0 for + and hold Delete to clear.

- **Chats → Chat options → Settings → Desktop companion** opens an optional [desktop connection](companion/) for existing Google Messages threads.
  The desktop and phone must be online. Beeper can send SMS when RCS is unavailable.
  Tap **Refresh** to fetch new messages. Linked chats have no background notifications in MR Phone.

Open **Chats → Chat options → Settings → MR chats** for the signed-in server features.

- **Chats** lists conversations from connected accounts. Open a chat to add media, voice notes, a contact card or a GIF.
  Use **Text** for the default Android messaging app or a connected number. Open **Device chats** from the filters for SIM history.
  Search 12 local animations by name or mood. Tap Send to send the draft.
  Use **Write in another app** to share new text through the device chooser. The other app controls delivery.
- **Calls** shows recent and missed calls. Open the dial pad, voicemail or recordings from this tab.
- **Contacts** manages the user's default personal address book. Search for duplicates and review both cards before merging.
  Tap a phone number to open the dialer. Confirm the call in MR Phone.

Builds with `--rcs` include a separate experimental carrier client. See [carrier setup](SETUP.md#experimental-carrier-rcs). The optional desktop connection does not confirm RCS delivery or encryption.
SIM calls use your carrier. Internet calls require a configured provider. Test call quality and carrier fallback on the target phone before relying on them.

It builds on the framework's BasicComms (chat, calls, SMS, SIP, encrypted rooms) and on
[Mantle](https://github.com/moqui/mr-mantle).

[Android guide](docs/Android.md) · Installation, first use and troubleshooting

## Contents

| Path | What |
| --- | --- |
| [android/native/](android/native/) | Android launcher, local contacts, carrier calls and linked conversations |
| `MoquiConf.xml` | MR Phone and its contact routes, including existing address book links |
| `screen/Phone.xml`, `screen/Phone/` | MR Phone: the conversation list of every network with who can read each (`Conversations`), one person's thread across networks (`Person`), the search of messages by person, words, kind and date (`Search`), and BasicComms' Chat, its terminal twin and its settings mounted under the app for the conversation itself |
| `screen/Contacts.xml` | Search, contact cards, favorites, groups and import in the user’s default Mantle book |
| `service/mr/phone/` | The list, the "who can read" rule, the person thread and its send, and the message search, over `org.moqui.chat` |
| `data/` | The `MR_PHONE` artifact group, granted to `MR_PHONE_USERS` and `ADMIN` |
| `icons.xml`, [`icons/`](icons/) | The launcher icons, served to anyone; open `icons/index.html` to compare them |
| [`plans/`](plans/README.md) | The design and its phases |
| [`hemp/`](hemp/) | The HEMP set: business case, actors, requirements, stories, each phase's analysis, the screen and process outlines |
| `test/` | Server specs; `test/acceptance/client/` the golden-path browser walk, with its users from `PhoneClientFixtures` |

## Build from source

The Android app uses the MR Moqui mobile crate. The files in `source/` supply changes to the pinned upstream sources.
Apply the patches below in order. They include the phone launcher and bundled account screens. Keep the two upstream checkouts side by side.

Start in an empty directory with Git, ImageMagick and the [Android build prerequisites](https://github.com/moqui/mr-moqui/blob/79cee8f4e414a0d9d31162d1907aeb7a8da0bf7f/docs/Build-Test.md#android-app).

```sh
git clone https://github.com/moqui/mr-moqui.git
git -C mr-moqui checkout 79cee8f4e414a0d9d31162d1907aeb7a8da0bf7f
git clone https://github.com/algesten/str0m.git
git -C str0m checkout 5f2183ce7c67117cd1960dfeb11bed11fc188b66
addons="$PWD/mr-moqui/runtime/components/addon"
git clone https://github.com/moqui/mr-mantle.git "$addons/mr-mantle"
git -C "$addons/mr-mantle" checkout 236601f3b962e681cf2f867af2a897d95d62aa78
git clone --branch v0.1.33 https://github.com/moqui/mr-phone.git "$addons/mr-phone"
git -C str0m apply "$addons/mr-phone/source/str0m.patch"
git -C mr-moqui apply "$addons/mr-phone/source/mr-moqui.patch"
git -C mr-moqui apply "$addons/mr-phone/source/native.patch"
git -C mr-moqui apply "$addons/mr-phone/android-release/framework.patch"
cd "$addons/mr-phone"
android/build --target aarch64 --apk
```

To include the optional native GSMA RCS client (`rust-rcs-client`, Apache-2.0, gated behind Cargo feature `rcs`), pass `--rcs` (or set `MOQUI_ANDROID_RCS=1`):

```sh
android/build --rcs --target aarch64 --apk
```

After an RCS build, run `android/checks/carrier-profiles` to check profile matching and message handling without a SIM.

## Server checks

Build the server from the patched framework. Run the following commands from its runtime directory.

```sh
../target/release/moqui check --hemp components/addon/mr-phone   # the HEMP set's links and ids
../target/release/moqui test mr-phone                            # the server specs
../target/release/moqui test-client mr-phone --acceptance --serve  # the walk, in Chromium
```

A user opens MR Phone once in the `MR_PHONE_USERS` group.

## Android

Use the `/phone` start page and the `org.moqui.phone:/sso` redirect URI.
Install the updated component on the server for the new tab layout.
Load seed-initial data after adding screens to an existing server.
Keep the old Contacts redirect enabled while users finish syncing their address books.

### Obtainium

Add `https://github.com/moqui/mr-phone` once in Obtainium. Alternatively, import `obtainium.json` from the latest release.
Existing MR Phone installations can update in place. Remove the separate Contacts entry from Obtainium if present.
Before uninstalling the old Contacts APK, verify synced contacts in MR Phone. Export any unsynced contacts first.
Android keeps each package’s local data separate.

### Release

Use the existing Phone keystore. Keep a secure offline backup.
Increase the mobile crate version for each release. Stage the APK with Python 3.11 or later.

```sh
android/build --release --target aarch64 --apk
android/obtainium phone.apk /path/to/updates --tools "$ANDROID_HOME/build-tools/36.0.0"
```

Replace `phone.apk` with the APK path from the build.
Reuse the output directory for signing and version checks. Keep `releases.json` local.
Upload only the APK listed in `SHA256SUMS`, the checksum file and `obtainium.json`.
Tag the matching source commit with the mobile version prefixed by `v`.

### Fast routing checks

Run these from the component root with GJS and Python 3.11+. The simulated checks send no messages.

```sh
gjs android/checks/mobile.js
gjs android/checks/services.js
python3 -B android/checks/device_messages.py
python3 -B -m unittest discover -s companion
# After assembling a release APK
python3 android/checks/apk.py phone.apk --tools "$ANDROID_HOME/build-tools/36.0.0"
```

### Launcher packaging for v0.1.2

The published v0.1.2 APK received its adaptive launcher after compilation and before final signing.
New builds generate these resources directly with [android/launcher](android/launcher).

[The replay tool](android/release-0.1.2/replay.py) documents that one-time step.
It needs the original build intermediates, which are local build outputs.
Use Python 3.11+, JDK 21 and the Gradle cache from the build.
The tool checks the input hashes, verifies the published signature and compares each unsigned payload entry.

```sh
python3 android/release-0.1.2/replay.py original.apk resources-universal-release-optimize.ap_ \
    linked-resources-proto-format-universalRelease.ap_ mr-phone-0.1.2-arm64.apk \
    --tools "$ANDROID_HOME/build-tools/36.0.0"
```
