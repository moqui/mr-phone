# MR Phone and MR Contacts

> **In development, and not ready for production.** The full notice is at the top of the
> [mr-moqui README](https://github.com/moqui/mr-moqui#readme).

Two Android apps for [MR Moqui](https://github.com/moqui/mr-moqui):

- **MR Phone** lists conversations from connected accounts. Open a chat to add media, voice notes, a contact card or a GIF.
  Search 12 local animations by name or mood. Tap Send to send the draft.
  Use **Write in another app** to share new text through the device chooser. The other app controls delivery.
- **MR Contacts** manages the user's default personal address book. Search for duplicates and review both cards before merging.
  Tap a phone number to open the dialer. Confirm the call in MR Phone.

Personal RCS and direct connections to every planned network are incomplete.
Live calls require a configured provider. Test call quality and carrier fallback on the target phone before relying on them.

It builds on the framework's BasicComms (chat, calls, SMS, SIP, encrypted rooms) and on
[Mantle](https://github.com/moqui/mr-mantle).

## Contents

| Path | What |
| --- | --- |
| `MoquiConf.xml` | The two app roots under `/apps`: `phone` and `contacts`, each with its own icon and name; the public icons at `/mr-phone/` |
| `screen/Phone.xml`, `screen/Phone/` | MR Phone: the conversation list of every network with who can read each (`Conversations`), one person's thread across networks (`Person`), the search of messages by person, words, kind and date (`Search`), and BasicComms' Chat, its terminal twin and its settings mounted under the app for the conversation itself |
| `screen/Contacts.xml` | Search, contact cards, favorites, groups and import in the user’s default Mantle book |
| `service/mr/phone/` | The list, the "who can read" rule, the person thread and its send, and the message search, over `org.moqui.chat` |
| `data/` | The `MR_PHONE` artifact group, granted to `MR_PHONE_USERS` and `ADMIN` |
| `icons.xml`, [`icons/`](icons/) | The launcher icons, served to anyone; open `icons/index.html` to compare them |
| [`plans/`](plans/README.md) | The design and its phases |
| [`hemp/`](hemp/) | The HEMP set: business case, actors, requirements, stories, each phase's analysis, the screen and process outlines |
| `test/` | Server specs; `test/acceptance/client/` the golden-path browser walk, with its users from `PhoneClientFixtures` |

## Build from source

The Android clients share the MR Moqui mobile crate. The files in `source/` supply changes to the pinned upstream sources.
Apply both patches before building. Keep the two upstream checkouts side by side.

Start in an empty directory with Git, ImageMagick and the [Android build prerequisites](https://github.com/moqui/mr-moqui/blob/79cee8f4e414a0d9d31162d1907aeb7a8da0bf7f/docs/Build-Test.md#android-app).

```sh
git clone https://github.com/moqui/mr-moqui.git
git -C mr-moqui checkout 79cee8f4e414a0d9d31162d1907aeb7a8da0bf7f
git clone https://github.com/algesten/str0m.git
git -C str0m checkout 5f2183ce7c67117cd1960dfeb11bed11fc188b66
addons="$PWD/mr-moqui/runtime/components/addon"
git clone https://github.com/moqui/mr-mantle.git "$addons/mr-mantle"
git -C "$addons/mr-mantle" checkout 236601f3b962e681cf2f867af2a897d95d62aa78
git clone --branch android-apps https://github.com/moqui/mr-phone.git "$addons/mr-phone"
git -C str0m apply "$addons/mr-phone/source/str0m.patch"
git -C mr-moqui apply "$addons/mr-phone/source/mr-moqui.patch"
cd "$addons/mr-phone"
android/build phone --target aarch64 --apk
# Copy the APK from the printed path before building the second app.
android/build contacts --target aarch64 --apk
```

## Server checks

Build the server from the patched framework. Run the following commands from its runtime directory.

```sh
../target/release/moqui check --hemp components/addon/mr-phone   # the HEMP set's links and ids
../target/release/moqui test mr-phone                            # the server specs
../target/release/moqui test-client mr-phone --acceptance --serve  # the walk, in Chromium
```

A user opens MR Phone once in the `MR_PHONE_USERS` group.

## Android

From this component, use `android/build phone` or `android/build contacts` for the two builds.
The signed-in start pages are `/phone` and `/contacts`. Keep both signing keys the same.
The build uses ImageMagick to package the app icon. Set `MOQUI_ANDROID_RES` to use other launcher resources.
For SSO, include both `org.moqui.phone:/sso` and `org.moqui.contacts:/sso` in the server's allowed redirect URIs.
Load the component's seed-initial data after adding the screens to an existing installation.
See [the Android build guide](../../../../crates/moqui-mobile/README.md#another-app).

### Obtainium

Use a release keystore for both apps. Keep an offline backup of the keystore and password.
Run each build with `--release --target aarch64 --apk`. Save the first APK before the second build replaces it.
Use Python 3.11 or later to stage the two files.

```sh
android/obtainium phone.apk contacts.apk /path/to/updates --tools "$ANDROID_HOME/build-tools/36.0.0"
```

Upload both APKs, `obtainium.json` and `SHA256SUMS` to one GitHub release in `moqui/mr-phone`.
Use the mobile version with a leading `v` for the tag. Keep `releases.json` locally for the next signing and version checks.
Increase the mobile crate version for each release. Reuse the same output directory.

On Android, download `obtainium.json`. Import it from Obtainium’s Import/Export screen.
Each app tracks the same repository with its own [APK filename filter](https://wiki.obtainium.imranr.dev/sources/).
