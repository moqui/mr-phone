#!/usr/bin/env python3
"""Fast mocked tests for the MR Phone Beeper Desktop companion."""

from __future__ import annotations

import contextlib
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import io
import json
import os
import sys
import threading
import unittest
import urllib.parse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import beeper_companion as companion

CLIENT_TOKEN = "mrphone_client_token_0123456789_abcdef_XYZ"
BEEPER_TOKEN = "beeper_local_desktop_token_9876543210_secret"

GM_ACCOUNT_ID = "local-gmessages_ba_111"
GM_DISCONNECTED_ID = "local-gmessages_ba_222"
WA_ACCOUNT_ID = "local-whatsapp_ba_333"

GM_CHAT_ID = "!gm_room_alpha:beeper.local"
GM_CHAT_2_ID = "!gm_room_beta:beeper.local"
GM_DISCONNECTED_CHAT_ID = "!gm_room_offline:beeper.local"
WA_CHAT_ID = "!wa_room_private:beeper.local"
MERGED_CHAT_ID = "!merged_room_1:beeper.local"
MISSING_CHAT_ID = "!nonexistent_room:beeper.local"


class _MockBeeperState:
    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.requests: list[dict[str, object]] = []
        self.accounts_payload: object = [
            {
                "accountID": GM_ACCOUNT_ID,
                "bridge": {
                    "id": "local-gmessages",
                    "provider": "local",
                    "type": "gmessages",
                },
                "status": "connected",
            },
            {
                "accountID": GM_DISCONNECTED_ID,
                "bridge": {
                    "id": "local-gmessages",
                    "provider": "local",
                    "type": "gmessages",
                },
                "status": "reconnect_required",
            },
            {
                "accountID": WA_ACCOUNT_ID,
                "bridge": {
                    "id": "local-whatsapp",
                    "provider": "local",
                    "type": "whatsapp",
                },
                "status": "connected",
            },
        ]
        self.chats_items: list[dict[str, object]] = [
            {
                "id": GM_CHAT_ID,
                "accountID": GM_ACCOUNT_ID,
                "title": "Alex Rivera",
                "preview": {
                    "id": "m2",
                    "text": "See you at 5",
                    "timestamp": "2026-03-01T12:05:00Z",
                },
            },
            {
                "id": WA_CHAT_ID,
                "accountID": WA_ACCOUNT_ID,
                "network": "WhatsApp",
                "title": "WhatsApp Secret Group",
                "preview": {"id": "w1", "text": "Do not leak me"},
            },
            {
                "id": GM_DISCONNECTED_CHAT_ID,
                "accountID": GM_DISCONNECTED_ID,
                "title": "Offline Thread",
                "preview": {"id": "o1", "text": "Old offline message"},
            },
            {
                "id": GM_CHAT_2_ID,
                "accountID": GM_ACCOUNT_ID,
                "title": "",
                "participants": {
                    "items": [
                        {"id": "self", "fullName": "Me", "isSelf": True},
                        {"id": "other", "fullName": "Jordan Lee", "isSelf": False},
                    ]
                },
                "preview": {"id": "m9", "attachments": [{"type": "image"}]},
            },
        ]
        self.chats_by_id: dict[str, dict[str, object]] = {
            GM_CHAT_ID: {
                "id": GM_CHAT_ID,
                "accountID": GM_ACCOUNT_ID,
                "title": "Alex Rivera",
            },
            GM_CHAT_2_ID: {
                "id": GM_CHAT_2_ID,
                "accountID": GM_ACCOUNT_ID,
                "title": "Jordan Lee",
            },
            GM_DISCONNECTED_CHAT_ID: {
                "id": GM_DISCONNECTED_CHAT_ID,
                "accountID": GM_DISCONNECTED_ID,
                "title": "Offline Thread",
            },
            WA_CHAT_ID: {
                "id": WA_CHAT_ID,
                "accountID": WA_ACCOUNT_ID,
                "network": "WhatsApp",
                "title": "WhatsApp Secret Group",
            },
            MERGED_CHAT_ID: {
                "id": MERGED_CHAT_ID,
                "accountID": GM_ACCOUNT_ID,
                "merged": True,
                "memberChats": [
                    {"id": GM_CHAT_ID, "accountID": GM_ACCOUNT_ID},
                    {"id": WA_CHAT_ID, "accountID": WA_ACCOUNT_ID},
                ],
                "title": "Merged Chat",
            },
        }
        # Deliberately returned newest-first to verify oldest-first normalization.
        self.messages_by_chat: dict[str, list[dict[str, object]]] = {
            GM_CHAT_ID: [
                {
                    "id": "m3",
                    "accountID": GM_ACCOUNT_ID,
                    "chatID": GM_CHAT_ID,
                    "text": "On my way",
                    "isSender": True,
                    "timestamp": "2026-03-01T12:05:00Z",
                    "sortKey": "1772366700000_2",
                },
                {
                    "id": "m2",
                    "accountID": GM_ACCOUNT_ID,
                    "chatID": GM_CHAT_ID,
                    "text": "Still on for coffee?",
                    "isSender": False,
                    "timestamp": "2026-03-01T12:05:00Z",
                    "sortKey": "1772366700000_1",
                },
                {
                    "id": "m1",
                    "accountID": GM_ACCOUNT_ID,
                    "chatID": GM_CHAT_ID,
                    "text": "Morning!",
                    "isSender": False,
                    "timestamp": "2026-03-01T12:00:00Z",
                    "sortKey": "1772366400000_0",
                },
            ]
        }
        self.send_status: int = 200
        self.send_payload: object | None = None
        self.send_block_event: threading.Event | None = None
        self.redirect_accounts_to: str | None = None

    def record(self, entry: dict[str, object]) -> None:
        with self.lock:
            self.requests.append(entry)

    def post_send_count(self) -> int:
        with self.lock:
            return sum(
                1
                for req in self.requests
                if req["method"] == "POST" and str(req["path"]).endswith("/messages")
            )


class _MockBeeperServer(ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True

    def __init__(self, state: _MockBeeperState) -> None:
        self.state = state
        super().__init__(("127.0.0.1", 0), _MockBeeperHandler)

    def handle_error(self, request: object, client_address: object) -> None:
        return


class _MockBeeperHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server: _MockBeeperServer

    def log_message(self, format: str, *args: object) -> None:
        return

    def _reply(
        self, status: int, payload: object, extra_headers: dict[str, str] | None = None
    ) -> None:
        body = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        if extra_headers:
            for key, value in extra_headers.items():
                self.send_header(key, value)
        self.end_headers()
        self.wfile.write(body)

    def _authorized(self) -> bool:
        return self.headers.get("Authorization") == f"Bearer {BEEPER_TOKEN}"

    def do_GET(self) -> None:
        parsed = urllib.parse.urlsplit(self.path)
        self.server.state.record(
            {
                "method": "GET",
                "path": parsed.path,
                "query": parsed.query,
                "auth": self.headers.get("Authorization"),
            }
        )
        if not self._authorized():
            self._reply(401, {"error": "unauthorized"})
            return

        if parsed.path == "/v1/accounts":
            if self.server.state.redirect_accounts_to:
                self._reply(
                    302,
                    {"error": "moved"},
                    extra_headers={"Location": self.server.state.redirect_accounts_to},
                )
                return
            self._reply(200, self.server.state.accounts_payload)
            return

        if parsed.path == "/v1/chats":
            self._reply(200, {"hasMore": False, "items": self.server.state.chats_items})
            return

        if parsed.path.startswith("/v1/chats/"):
            rest = parsed.path[len("/v1/chats/") :]
            if rest.endswith("/messages"):
                chat_id = urllib.parse.unquote(rest[: -len("/messages")])
                if chat_id not in self.server.state.chats_by_id:
                    self._reply(404, {"error": "not found"})
                    return
                items = self.server.state.messages_by_chat.get(chat_id, [])
                self._reply(200, {"hasMore": False, "items": items})
                return
            chat_id = urllib.parse.unquote(rest)
            chat = self.server.state.chats_by_id.get(chat_id)
            if chat is None:
                self._reply(404, {"error": "not found"})
                return
            self._reply(200, chat)
            return

        self._reply(404, {"error": "not found"})

    def do_POST(self) -> None:
        parsed = urllib.parse.urlsplit(self.path)
        length = int(self.headers.get("Content-Length", "0"))
        raw = self.rfile.read(length)
        body = json.loads(raw.decode("utf-8")) if raw else None
        self.server.state.record(
            {
                "method": "POST",
                "path": parsed.path,
                "body": body,
                "auth": self.headers.get("Authorization"),
            }
        )
        if not self._authorized():
            self._reply(401, {"error": "unauthorized"})
            return

        if self.server.state.send_block_event is not None:
            self.server.state.send_block_event.wait(timeout=5.0)
            return

        if parsed.path.startswith("/v1/chats/") and parsed.path.endswith("/messages"):
            chat_id = urllib.parse.unquote(
                parsed.path[len("/v1/chats/") : -len("/messages")]
            )
            if chat_id not in self.server.state.chats_by_id:
                self._reply(404, {"error": "not found"})
                return
            status = self.server.state.send_status
            payload = self.server.state.send_payload
            if payload is None:
                payload = {"chatID": chat_id, "pendingMessageID": "pending_msg_1"}
            self._reply(status, payload)
            return

        self._reply(404, {"error": "not found"})


class ConfigAndAccountUnitTests(unittest.TestCase):
    def test_load_config_valid_and_loopback_defaults(self) -> None:
        cfg = companion.load_config_from_env(
            {
                companion.ENV_CLIENT_TOKEN: CLIENT_TOKEN,
                companion.ENV_BEEPER_TOKEN: BEEPER_TOKEN,
            }
        )
        self.assertEqual(cfg.listen_host, "127.0.0.1")
        self.assertEqual(cfg.listen_port, 8787)
        self.assertEqual(cfg.beeper_api_url, "http://127.0.0.1:23373")

    def test_rejects_weak_missing_or_reused_tokens(self) -> None:
        with self.assertRaises(companion.ConfigError):
            companion.load_config_from_env({companion.ENV_BEEPER_TOKEN: BEEPER_TOKEN})
        with self.assertRaises(companion.ConfigError):
            companion.load_config_from_env(
                {
                    companion.ENV_CLIENT_TOKEN: "short_token",
                    companion.ENV_BEEPER_TOKEN: BEEPER_TOKEN,
                }
            )
        with self.assertRaises(companion.ConfigError):
            companion.load_config_from_env(
                {
                    companion.ENV_CLIENT_TOKEN: CLIENT_TOKEN,
                    companion.ENV_BEEPER_TOKEN: CLIENT_TOKEN,
                }
            )
        with self.assertRaises(companion.ConfigError):
            companion.load_config_from_env(
                {
                    companion.ENV_CLIENT_TOKEN: CLIENT_TOKEN + " with space",
                    companion.ENV_BEEPER_TOKEN: BEEPER_TOKEN,
                }
            )

    def test_rejects_non_loopback_listen_host_and_beeper_url(self) -> None:
        for bad_host in ("0.0.0.0", "::", "192.168.1.20", "example.com", ""):
            with self.assertRaises(companion.ConfigError):
                companion.CompanionConfig(
                    client_token=CLIENT_TOKEN,
                    beeper_token=BEEPER_TOKEN,
                    listen_host=bad_host,
                )

        for good_host in ("127.0.0.1", "::1", "localhost"):
            cfg = companion.CompanionConfig(
                client_token=CLIENT_TOKEN,
                beeper_token=BEEPER_TOKEN,
                listen_host=good_host,
            )
            self.assertEqual(cfg.listen_host, good_host)

        for bad_url in (
            "https://127.0.0.1:23373",
            "http://10.0.0.10:23373",
            "http://beeper.example:23373",
            "http://user:pass@127.0.0.1:23373",
            "http://127.0.0.1:23373/v1",
            "http://127.0.0.1:23373?x=1",
        ):
            with self.assertRaises(companion.ConfigError):
                companion.CompanionConfig(
                    client_token=CLIENT_TOKEN,
                    beeper_token=BEEPER_TOKEN,
                    beeper_api_url=bad_url,
                )

        for good_url in (
            "http://127.0.0.1:23373",
            "http://localhost:23373/",
            "http://[::1]:23373",
        ):
            cfg = companion.CompanionConfig(
                client_token=CLIENT_TOKEN,
                beeper_token=BEEPER_TOKEN,
                beeper_api_url=good_url,
            )
            self.assertTrue(cfg.beeper_api_url.startswith("http://"))

    def test_google_messages_account_filter(self) -> None:
        self.assertTrue(
            companion.is_connected_google_messages_account(
                {
                    "accountID": "local-gmessages_ba_1",
                    "bridge": {"id": "local-gmessages", "type": "gmessages"},
                    "status": "connected",
                }
            )
        )
        self.assertTrue(
            companion.is_connected_google_messages_account(
                {
                    "accountID": "gmessages",
                    "network": "Google Messages",
                    "status": "connected",
                }
            )
        )
        self.assertTrue(
            companion.is_connected_google_messages_account(
                {
                    "accountID": "local-gmessages_ba_legacy",
                    "status": "connected",
                }
            )
        )

        # Disconnected, other services, or spoofed metadata must be rejected.
        rejected_cases = [
            {
                "accountID": "local-gmessages_ba_1",
                "bridge": {"id": "local-gmessages", "type": "gmessages"},
                "status": "disconnected",
            },
            {
                "accountID": "local-gmessages_ba_1",
                "bridge": {"id": "local-gmessages", "type": "gmessages"},
                "status": "backfilling",
            },
            {
                "accountID": "local-gmessages_ba_1",
                "bridge": {"id": "local-gmessages", "type": "gmessages"},
            },
            {
                "accountID": "local-whatsapp_ba_1",
                "bridge": {"id": "local-whatsapp", "type": "whatsapp"},
                "status": "connected",
            },
            {
                "accountID": "androidsms",
                "bridge": {"id": "androidsms", "type": "androidsms"},
                "network": "Android SMS",
                "status": "connected",
            },
            {
                "accountID": "gmessages",
                "bridge": {"id": "local-whatsapp", "type": "whatsapp"},
                "status": "connected",
            },
            {
                "accountID": "matrix",
                "network": "Matrix",
                "status": "connected",
            },
        ]
        for account in rejected_cases:
            self.assertFalse(
                companion.is_connected_google_messages_account(account),
                msg=f"Account should be rejected: {account}",
            )


class CompanionEndToEndTests(unittest.TestCase):
    def setUp(self) -> None:
        self.beeper_state = _MockBeeperState()
        self.beeper_server = _MockBeeperServer(self.beeper_state)
        self.beeper_thread = threading.Thread(
            target=self.beeper_server.serve_forever,
            kwargs={"poll_interval": 0.01},
            daemon=True,
        )
        self.beeper_thread.start()
        beeper_port = self.beeper_server.server_address[1]

        self.config = companion.CompanionConfig(
            client_token=CLIENT_TOKEN,
            beeper_token=BEEPER_TOKEN,
            listen_host="127.0.0.1",
            listen_port=0,
            beeper_api_url=f"http://127.0.0.1:{beeper_port}",
            upstream_timeout_seconds=0.5,
        )
        self.server = companion.CompanionHTTPServer(self.config)
        self.server_thread = threading.Thread(
            target=self.server.serve_forever,
            kwargs={"poll_interval": 0.01},
            daemon=True,
        )
        self.server_thread.start()
        self.port = self.server.server_address[1]

    def tearDown(self) -> None:
        if self.beeper_state.send_block_event is not None:
            self.beeper_state.send_block_event.set()
        self.server.shutdown()
        self.server.server_close()
        self.beeper_server.shutdown()
        self.beeper_server.server_close()

    def _request(
        self,
        method: str,
        path: str,
        *,
        token: str | None = CLIENT_TOKEN,
        body: bytes | None = None,
        headers: dict[str, str] | None = None,
    ) -> tuple[int, dict[str, str], dict[str, object]]:
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=3.0)
        req_headers: dict[str, str] = {}
        if token is not None:
            req_headers["Authorization"] = f"Bearer {token}"
        if headers:
            req_headers.update(headers)
        try:
            conn.request(method, path, body=body, headers=req_headers)
            resp = conn.getresponse()
            raw = resp.read()
            resp_headers = {k.lower(): v for k, v in resp.getheaders()}
            parsed = json.loads(raw.decode("utf-8")) if raw else {}
            return resp.status, resp_headers, parsed
        finally:
            conn.close()

    def test_requires_bearer_auth_on_all_paths_and_methods(self) -> None:
        # Missing auth, wrong token, and Beeper token must all fail with 401.
        for path in ("/v1/chats", "/v1/messages?chat=abc", "/v1/accounts", "/unknown"):
            status, headers, _ = self._request("GET", path, token=None)
            self.assertEqual(status, 401)
            self.assertEqual(headers.get("www-authenticate"), "Bearer")

        status, _, _ = self._request("GET", "/v1/chats", token=BEEPER_TOKEN)
        self.assertEqual(status, 401)

        status, _, _ = self._request(
            "GET", "/v1/chats", token=None, headers={"Authorization": f"Basic {CLIENT_TOKEN}"}
        )
        self.assertEqual(status, 401)

        # Unauthenticated unknown HTTP verb must also return 401.
        status, _, _ = self._request("PROPFIND", "/v1/chats", token=None)
        self.assertEqual(status, 401)

        # Zero upstream calls should have been made while unauthenticated.
        self.assertEqual(self.beeper_state.requests, [])

    def test_rejects_disallowed_paths_and_methods(self) -> None:
        for disallowed_path in (
            "/",
            "/v1/accounts",
            "/v1/chats/search",
            f"/v1/chats/{urllib.parse.quote(GM_CHAT_ID, safe='')}/messages",
            "/v1/info",
        ):
            status, _, _ = self._request("GET", disallowed_path)
            self.assertEqual(status, 404)

        status, headers, _ = self._request("POST", "/v1/chats", body=b"{}")
        self.assertEqual(status, 405)
        self.assertEqual(headers.get("allow"), "GET")

        status, headers, _ = self._request("DELETE", "/v1/messages")
        self.assertEqual(status, 405)
        self.assertEqual(headers.get("allow"), "GET, POST")

    def test_list_chats_returns_only_connected_google_messages_contract(self) -> None:
        status, headers, data = self._request("GET", "/v1/chats")
        self.assertEqual(status, 200)
        self.assertEqual(headers.get("cache-control"), "no-store")
        self.assertEqual(
            data,
            {
                "chats": [
                    {
                        "id": GM_CHAT_ID,
                        "title": "Alex Rivera",
                        "preview": "See you at 5",
                    },
                    {
                        "id": GM_CHAT_2_ID,
                        "title": "Jordan Lee",
                        "preview": "[Attachment]",
                    },
                ]
            },
        )
        # Verify Beeper received only the local Beeper token and accountIDs scope.
        self.assertTrue(self.beeper_state.requests)
        for req in self.beeper_state.requests:
            self.assertEqual(req["auth"], f"Bearer {BEEPER_TOKEN}")
        chats_req = [r for r in self.beeper_state.requests if r["path"] == "/v1/chats"][0]
        self.assertIn(f"accountIDs={urllib.parse.quote(GM_ACCOUNT_ID)}", str(chats_req["query"]))
        self.assertNotIn(WA_ACCOUNT_ID, str(chats_req["query"]))

    def test_list_chats_rejects_query_params_and_handles_no_gm_account(self) -> None:
        status, _, _ = self._request("GET", "/v1/chats?accountIDs=local-whatsapp_ba_333")
        self.assertEqual(status, 400)

        self.beeper_state.accounts_payload = [
            {
                "accountID": WA_ACCOUNT_ID,
                "bridge": {"id": "local-whatsapp", "type": "whatsapp"},
                "status": "connected",
            }
        ]
        status, _, data = self._request("GET", "/v1/chats")
        self.assertEqual(status, 200)
        self.assertEqual(data, {"chats": []})

    def test_get_messages_oldest_first_and_restricts_to_existing_gm_threads(self) -> None:
        encoded = urllib.parse.quote(GM_CHAT_ID, safe="")
        status, _, data = self._request("GET", f"/v1/messages?chat={encoded}")
        self.assertEqual(status, 200)
        self.assertEqual(
            data,
            {
                "messages": [
                    {"id": "m1", "text": "Morning!", "mine": False},
                    {"id": "m2", "text": "Still on for coffee?", "mine": False},
                    {"id": "m3", "text": "On my way", "mine": True},
                ]
            },
        )

        # Other networks, disconnected accounts, merged chats, and missing threads -> 404.
        for blocked_chat in (
            WA_CHAT_ID,
            GM_DISCONNECTED_CHAT_ID,
            MERGED_CHAT_ID,
            MISSING_CHAT_ID,
        ):
            blocked_encoded = urllib.parse.quote(blocked_chat, safe="")
            status, _, _ = self._request("GET", f"/v1/messages?chat={blocked_encoded}")
            self.assertEqual(status, 404)

        # Ensure upstream /messages was never fetched for blocked chats.
        fetched_paths = [str(r["path"]) for r in self.beeper_state.requests]
        for blocked_chat in (WA_CHAT_ID, GM_DISCONNECTED_CHAT_ID, MERGED_CHAT_ID):
            self.assertNotIn(
                f"/v1/chats/{urllib.parse.quote(blocked_chat, safe='')}/messages",
                fetched_paths,
            )

    def test_get_messages_input_validation(self) -> None:
        for bad_query in (
            "/v1/messages",
            "/v1/messages?chat=",
            f"/v1/messages?chat={urllib.parse.quote(GM_CHAT_ID, safe='')}&extra=1",
            "/v1/messages?chat=..%2Faccounts",
            "/v1/messages?chat=abc%0Adef",
            "/v1/messages?chat=..",
        ):
            status, _, _ = self._request("GET", bad_query)
            self.assertEqual(status, 400, msg=f"Expected 400 for {bad_query}")

    def test_post_message_accepted_only_when_beeper_accepts(self) -> None:
        payload = json.dumps({"chat": GM_CHAT_ID, "text": "Hello over RCS/SMS"}).encode(
            "utf-8"
        )
        status, _, data = self._request(
            "POST",
            "/v1/messages",
            body=payload,
            headers={"Content-Type": "application/json; charset=utf-8"},
        )
        self.assertEqual(status, 200)
        self.assertEqual(data, {"accepted": True})
        self.assertEqual(self.beeper_state.post_send_count(), 1)

        # Missing pendingMessageID must not be reported as accepted.
        self.beeper_state.send_payload = {"chatID": GM_CHAT_ID}
        status, _, data = self._request(
            "POST",
            "/v1/messages",
            body=payload,
            headers={"Content-Type": "application/json"},
        )
        self.assertEqual(status, 502)
        self.assertNotIn("accepted", data)

        # Routed chatID mismatch must not be reported as accepted.
        self.beeper_state.send_payload = {
            "chatID": WA_CHAT_ID,
            "pendingMessageID": "pending_wrong_target",
        }
        status, _, data = self._request(
            "POST",
            "/v1/messages",
            body=payload,
            headers={"Content-Type": "application/json"},
        )
        self.assertEqual(status, 502)
        self.assertNotIn("accepted", data)

    def test_post_message_blocks_non_gm_and_missing_threads_without_sending(self) -> None:
        for blocked_chat in (
            WA_CHAT_ID,
            GM_DISCONNECTED_CHAT_ID,
            MERGED_CHAT_ID,
            MISSING_CHAT_ID,
        ):
            payload = json.dumps({"chat": blocked_chat, "text": "Blocked"}).encode("utf-8")
            status, _, data = self._request(
                "POST",
                "/v1/messages",
                body=payload,
                headers={"Content-Type": "application/json"},
            )
            self.assertEqual(status, 404)
            self.assertNotIn("accepted", data)
        self.assertEqual(self.beeper_state.post_send_count(), 0)

    def test_post_message_does_not_retry_on_upstream_failure_or_timeout(self) -> None:
        payload = json.dumps({"chat": GM_CHAT_ID, "text": "No retry please"}).encode(
            "utf-8"
        )
        self.beeper_state.send_status = 500
        self.beeper_state.send_payload = {"error": "bridge failure"}
        status, _, data = self._request(
            "POST",
            "/v1/messages",
            body=payload,
            headers={"Content-Type": "application/json"},
        )
        self.assertEqual(status, 502)
        self.assertNotIn("accepted", data)
        self.assertEqual(self.beeper_state.post_send_count(), 1)

        # Upstream timeout must return 504 with exactly one send attempt (total becomes 2).
        self.beeper_state.send_status = 200
        self.beeper_state.send_payload = None
        self.beeper_state.send_block_event = threading.Event()
        status, _, data = self._request(
            "POST",
            "/v1/messages",
            body=payload,
            headers={"Content-Type": "application/json"},
        )
        self.beeper_state.send_block_event.set()
        self.assertEqual(status, 504)
        self.assertNotIn("accepted", data)
        self.assertEqual(self.beeper_state.post_send_count(), 2)

    def test_post_message_input_validation(self) -> None:
        valid_body = json.dumps({"chat": GM_CHAT_ID, "text": "Hi"}).encode("utf-8")

        status, _, _ = self._request(
            "POST",
            "/v1/messages",
            body=valid_body,
            headers={"Content-Type": "text/plain"},
        )
        self.assertEqual(status, 415)

        oversized = b'{"chat":"a","text":"' + (b"x" * companion.MAX_REQUEST_BODY_BYTES) + b'"}'
        status, _, _ = self._request(
            "POST",
            "/v1/messages",
            body=oversized,
            headers={"Content-Type": "application/json"},
        )
        self.assertEqual(status, 413)

        bad_bodies = [
            b"not-json",
            b'["not-an-object"]',
            json.dumps({"chat": GM_CHAT_ID, "text": "   "}).encode("utf-8"),
            json.dumps({"chat": GM_CHAT_ID, "text": "bad\x00null"}).encode("utf-8"),
            json.dumps({"chat": GM_CHAT_ID, "text": "ok", "extra": True}).encode("utf-8"),
            json.dumps({"chat": "../accounts", "text": "ok"}).encode("utf-8"),
            json.dumps({"chat": GM_CHAT_ID, "text": 123}).encode("utf-8"),
        ]
        for body in bad_bodies:
            status, _, _ = self._request(
                "POST",
                "/v1/messages",
                body=body,
                headers={"Content-Type": "application/json"},
            )
            self.assertEqual(status, 400)

        self.assertEqual(self.beeper_state.post_send_count(), 0)

    def test_upstream_redirect_is_rejected(self) -> None:
        self.beeper_state.redirect_accounts_to = "http://127.0.0.1:1/steal"
        status, _, _ = self._request("GET", "/v1/chats")
        self.assertEqual(status, 502)

    def test_no_secrets_or_messages_logged_to_stdout_or_stderr(self) -> None:
        secret_message = "TOP_SECRET_MESSAGE_BODY_998877"
        stdout_buf = io.StringIO()
        stderr_buf = io.StringIO()
        with (
            contextlib.redirect_stdout(stdout_buf),
            contextlib.redirect_stderr(stderr_buf),
        ):
            self._request("GET", "/v1/chats", token="wrong_token_value_123456")
            self._request("GET", "/v1/chats")
            encoded = urllib.parse.quote(GM_CHAT_ID, safe="")
            self._request("GET", f"/v1/messages?chat={encoded}")
            self._request(
                "POST",
                "/v1/messages",
                body=json.dumps({"chat": GM_CHAT_ID, "text": secret_message}).encode(
                    "utf-8"
                ),
                headers={"Content-Type": "application/json"},
            )

        combined = stdout_buf.getvalue() + stderr_buf.getvalue()
        for sensitive in (
            CLIENT_TOKEN,
            BEEPER_TOKEN,
            "wrong_token_value_123456",
            GM_CHAT_ID,
            "Alex Rivera",
            "See you at 5",
            "Still on for coffee?",
            secret_message,
        ):
            self.assertNotIn(sensitive, combined)


if __name__ == "__main__":
    unittest.main()
