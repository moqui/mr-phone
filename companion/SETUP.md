# Set up the Beeper Desktop Companion

This optional companion runs on a desktop computer beside Beeper Desktop.
It lets MR Phone read and reply to existing Google Messages threads over a private Tailscale Serve HTTPS route.
Google Messages and Beeper Desktop keep automatic RCS and SMS routing on each thread.

## Requirements

- Python 3.11 or later (stdlib only, no third-party packages).
- Android phone with an active SIM and Google Messages set as the default SMS app.
- Beeper Desktop running locally on the desktop computer.
- Tailscale installed on the desktop computer and the Android phone, with HTTPS enabled in your tailnet.

## Security rules

- The companion binds to loopback only (`127.0.0.1`, `::1`, or `localhost`). It rejects public or LAN bind addresses.
- The companion talks to Beeper Desktop over loopback HTTP only (`http://127.0.0.1:23373` by default). It disables HTTP proxies and rejects redirects.
- The companion enforces two separate bearer tokens. Never reuse the Beeper Desktop token in MR Phone.
- The companion exposes only connected Google Messages accounts and their existing threads. Other Beeper networks stay hidden.
- The companion does not retry failed or timed-out sends.
- The companion does not log secrets, chat IDs, chat titles, or message bodies.

## 1. Pair Google Messages in Beeper Desktop

Follow the [Beeper Google Messages getting started guide](https://help.beeper.com/en_US/chat-networks/google-messages-getting-started-guide):

1. Open Google Messages on your Android phone. Turn on RCS chats and wait for **Connected**.
2. In Google Messages, open **Messages settings → Device pairing** and enable Google Account pairing.
3. In Beeper Desktop, open **Settings → Accounts → Google Messages → Connect**. Match the emoji in Google Messages.
4. Confirm that existing Google Messages threads appear in Beeper Desktop and that the account status is connected.
5. Optional: turn off **Automatically resend as text (SMS/MMS)** in Google Messages RCS settings if you do not want silent SMS fallback.

## 2. Create a local-only Beeper Desktop API token

Follow the [Beeper Desktop API documentation](https://developers.beeper.com/desktop-api/):

1. In Beeper Desktop, open **Settings → Developers** and enable the local Beeper Desktop API.
2. Open **Settings → Integrations** and select **+** next to **Approved connections**.
3. Create a token for the companion and keep it on this desktop computer only.

## 3. Configure and start the companion

Generate a separate strong random bearer token (at least 32 visible ASCII characters) for MR Phone:

```sh
python3 -c 'import secrets; print(secrets.token_urlsafe(32))'
```

Set the required environment variables and start the server:

```sh
export MR_PHONE_COMPANION_TOKEN="<strong-random-token-for-mr-phone>"
export BEEPER_ACCESS_TOKEN="<local-beeper-desktop-token>"
python3 companion/beeper_companion.py
```

The server listens on `http://127.0.0.1:8787` by default.

### Environment variables

| Variable | Required | Default | Description |
| --- | --- | --- | --- |
| `MR_PHONE_COMPANION_TOKEN` | Yes | — | Strong random bearer token for MR Phone (minimum 32 ASCII characters, different from `BEEPER_ACCESS_TOKEN`) |
| `BEEPER_ACCESS_TOKEN` | Yes | — | Local-only bearer token from Beeper Desktop |
| `MR_PHONE_COMPANION_HOST` | No | `127.0.0.1` | Loopback bind address (`127.0.0.1`, `::1`, or `localhost`) |
| `MR_PHONE_COMPANION_PORT` | No | `8787` | Loopback TCP port (`1` to `65535`) |
| `BEEPER_API_URL` | No | `http://127.0.0.1:23373` | Loopback HTTP base URL of Beeper Desktop API |
| `BEEPER_API_TIMEOUT_SECONDS` | No | `15` | Upstream HTTP timeout in seconds (`0.5` to `60`) |
| `MR_PHONE_COMPANION_CHAT_LIMIT` | No | `100` | Maximum Google Messages chats requested from Beeper (`1` to `200`) |

## 4. Expose privately with Tailscale Serve HTTPS

Check `tailscale serve status` first. Use an unused HTTPS port. These examples use 9443.

```sh
tailscale serve --bg --https=9443 http://127.0.0.1:8787
tailscale serve status
```

Do not use `tailscale funnel`. `tailscale serve` restricts HTTPS access to authenticated devices on your private tailnet.

To stop the Tailscale Serve route later:

```sh
tailscale serve --https=9443 off
```

## 5. Configure MR Phone on Android

1. Connect the Android phone to the same tailnet.
2. Tap **Chats → ••• → Desktop companion → Link desktop**. Enter the private HTTPS URL from `tailscale serve status` (for example, `https://<desktop-node>.<tailnet>.ts.net:9443`).
3. Enter `MR_PHONE_COMPANION_TOKEN` as the bearer token. Never enter `BEEPER_ACCESS_TOKEN` on the phone.

4. Tap **Link**. Choose a conversation. Tap **Refresh** to load replies.
5. Check the delivery method in Google Messages. Beeper can use SMS when RCS is unavailable.
   **Accepted by desktop** only confirms the desktop queued the message. It does not confirm carrier delivery.
6. Tap **Unlink** to remove the saved key from the phone. Rotate the desktop key if the phone is lost.

The companion can read and send messages on all linked Google Messages accounts. Keep its key private.
Anyone with access to the desktop process can see message content. MR Phone keeps linked drafts in memory only.
Use Google Messages for notifications, new conversations, attachments and encryption indicators.

## HTTP contract

Every endpoint requires `Authorization: Bearer <MR_PHONE_COMPANION_TOKEN>`.
All other paths return `404` when authenticated and `401` when unauthenticated.

| Method and path | Request | Success response (`200 OK`) |
| --- | --- | --- |
| `GET /v1/chats` | No query parameters | `{"chats":[{"id":"string","title":"string","preview":"string"}]}` |
| `GET /v1/messages?chat=URLENCODED_ID` | Single `chat` query parameter | `{"messages":[{"id":"string","text":"string","mine":true}]}` (oldest first) |
| `POST /v1/messages` | `Content-Type: application/json`, body `{"chat":"id","text":"..."}` | `{"accepted":true}` only when Beeper accepts the send |

### Error codes

- `400`: Invalid query parameters, chat ID, JSON body, or message text.
- `401`: Missing, malformed, or invalid bearer token.
- `404`: Unknown path, missing thread, disconnected Google Messages account, or thread on another service.
- `405`: Unsupported HTTP method on a valid path.
- `411`: Missing `Content-Length` header or chunked `Transfer-Encoding` on `POST`.
- `413`: Request body exceeds 32 KiB.
- `415`: `POST` `Content-Type` is not `application/json`.
- `502`: Beeper Desktop rejected the request, returned an invalid payload, or did not confirm acceptance.
- `503`: Local Beeper Desktop API is unreachable.
- `504`: Local Beeper Desktop API timed out (no retry sent).

## Run tests

Run the fast mocked tests from the repository root:

```sh
python3 -m unittest discover -s companion -p 'test_*.py' -v
```
