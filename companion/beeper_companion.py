#!/usr/bin/env python3
"""Loopback-only companion for MR Phone over the local Beeper Desktop API.

Restricts access to connected Google Messages accounts and their existing
threads. Intended for private access over Tailscale Serve HTTPS.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
import hmac
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import ipaddress
import json
import math
import os
import re
import signal
import socket
import sys
from typing import Any, Mapping
import urllib.error
import urllib.parse
import urllib.request

DEFAULT_LISTEN_HOST = "127.0.0.1"
DEFAULT_LISTEN_PORT = 8787
DEFAULT_BEEPER_API_URL = "http://127.0.0.1:23373"
DEFAULT_UPSTREAM_TIMEOUT_SECONDS = 15.0
DEFAULT_CHAT_LIMIT = 100

MIN_CLIENT_TOKEN_LENGTH = 32
MAX_CHAT_ID_LENGTH = 512
MAX_MESSAGE_TEXT_LENGTH = 8000
MAX_REQUEST_BODY_BYTES = 32 * 1024
MAX_UPSTREAM_BODY_BYTES = 4 * 1024 * 1024

ENV_CLIENT_TOKEN = "MR_PHONE_COMPANION_TOKEN"
ENV_BEEPER_TOKEN = "BEEPER_ACCESS_TOKEN"
ENV_LISTEN_HOST = "MR_PHONE_COMPANION_HOST"
ENV_LISTEN_PORT = "MR_PHONE_COMPANION_PORT"
ENV_BEEPER_API_URL = "BEEPER_API_URL"
ENV_UPSTREAM_TIMEOUT = "BEEPER_API_TIMEOUT_SECONDS"
ENV_CHAT_LIMIT = "MR_PHONE_COMPANION_CHAT_LIMIT"

_GMESSAGES_BRIDGE_TYPES = frozenset(
    {
        "gmessages",
        "googlemessages",
        "google-messages",
        "google_messages",
    }
)
_GMESSAGES_BRIDGE_IDS = frozenset(
    {
        "gmessages",
        "local-gmessages",
        "googlemessages",
        "local-googlemessages",
        "google-messages",
        "local-google-messages",
    }
)
_GMESSAGES_NETWORK_NAMES = frozenset(
    {
        "google messages",
        "gmessages",
        "googlemessages",
        "google-messages",
    }
)
_GMESSAGES_PREFIXES = (
    "gmessages_",
    "gmessages-",
    "gmessages:",
    "local-gmessages_",
    "local-gmessages-",
    "local-gmessages:",
    "googlemessages_",
    "googlemessages-",
    "googlemessages:",
    "local-googlemessages_",
    "local-googlemessages-",
    "local-googlemessages:",
)
_SORT_KEY_TOKEN_RE = re.compile(r"(\d+|\D+)")


class CompanionError(Exception):
    """Base error mapped to a safe HTTP JSON error response."""

    def __init__(self, status: int, message: str) -> None:
        super().__init__(message)
        self.status = status
        self.safe_message = message


class ConfigError(ValueError):
    """Raised when companion startup configuration is invalid."""


class BadRequestError(CompanionError):
    """Raised when client input fails validation."""

    def __init__(self, message: str = "invalid request") -> None:
        super().__init__(HTTPStatus.BAD_REQUEST, message)


class ChatNotFoundError(CompanionError):
    """Raised when a chat does not exist on a connected Google Messages account."""

    def __init__(self) -> None:
        super().__init__(HTTPStatus.NOT_FOUND, "chat not found")


class UpstreamError(CompanionError):
    """Raised when Beeper Desktop API fails or returns an invalid payload."""


@dataclass(frozen=True)
class CompanionConfig:
    """Validated runtime settings for the companion server."""

    client_token: str
    beeper_token: str
    listen_host: str = DEFAULT_LISTEN_HOST
    listen_port: int = DEFAULT_LISTEN_PORT
    beeper_api_url: str = DEFAULT_BEEPER_API_URL
    upstream_timeout_seconds: float = DEFAULT_UPSTREAM_TIMEOUT_SECONDS
    chat_limit: int = DEFAULT_CHAT_LIMIT

    def __post_init__(self) -> None:
        validate_client_token(self.client_token)
        validate_beeper_token(self.beeper_token)
        if hmac.compare_digest(self.client_token, self.beeper_token):
            raise ConfigError(
                f"{ENV_CLIENT_TOKEN} and {ENV_BEEPER_TOKEN} must be different tokens"
            )
        validate_loopback_host(self.listen_host, ENV_LISTEN_HOST)
        if not isinstance(self.listen_port, int) or isinstance(self.listen_port, bool):
            raise ConfigError(f"{ENV_LISTEN_PORT} must be an integer")
        if not (0 <= self.listen_port <= 65535):
            raise ConfigError(f"{ENV_LISTEN_PORT} must be between 0 and 65535")
        normalized_url = validate_loopback_http_url(self.beeper_api_url, ENV_BEEPER_API_URL)
        object.__setattr__(self, "beeper_api_url", normalized_url)
        if (
            not isinstance(self.upstream_timeout_seconds, (int, float))
            or isinstance(self.upstream_timeout_seconds, bool)
            or not math.isfinite(self.upstream_timeout_seconds)
            or not (0.5 <= float(self.upstream_timeout_seconds) <= 60.0)
        ):
            raise ConfigError(
                f"{ENV_UPSTREAM_TIMEOUT} must be a number between 0.5 and 60"
            )
        if (
            not isinstance(self.chat_limit, int)
            or isinstance(self.chat_limit, bool)
            or not (1 <= self.chat_limit <= 200)
        ):
            raise ConfigError(f"{ENV_CHAT_LIMIT} must be an integer between 1 and 200")


def _is_printable_ascii_token(value: str) -> bool:
    return bool(value) and all(0x21 <= ord(ch) <= 0x7E for ch in value)


def validate_client_token(token: str) -> None:
    """Validate the bearer token shared with MR Phone."""
    if not isinstance(token, str) or not _is_printable_ascii_token(token):
        raise ConfigError(
            f"{ENV_CLIENT_TOKEN} must be set to a non-empty printable ASCII token"
        )
    if len(token) < MIN_CLIENT_TOKEN_LENGTH:
        raise ConfigError(
            f"{ENV_CLIENT_TOKEN} must be at least {MIN_CLIENT_TOKEN_LENGTH} characters"
        )


def validate_beeper_token(token: str) -> None:
    """Validate the local-only Beeper Desktop API bearer token."""
    if not isinstance(token, str) or not _is_printable_ascii_token(token):
        raise ConfigError(
            f"{ENV_BEEPER_TOKEN} must be set to a non-empty printable ASCII token"
        )


def is_loopback_host(host: str) -> bool:
    """Return True only for explicit loopback hostnames or loopback IP literals."""
    if not isinstance(host, str) or not host or host != host.strip():
        return False
    lowered = host.lower()
    if lowered == "localhost":
        return True
    try:
        return ipaddress.ip_address(host).is_loopback
    except ValueError:
        return False


def validate_loopback_host(host: str, setting_name: str) -> None:
    """Reject any non-loopback bind host."""
    if not is_loopback_host(host):
        raise ConfigError(f"{setting_name} must be a loopback address")


def validate_loopback_http_url(url: str, setting_name: str) -> str:
    """Validate and normalize a local loopback HTTP base URL."""
    if not isinstance(url, str) or not url or url != url.strip():
        raise ConfigError(f"{setting_name} must be a loopback http URL")
    parsed = urllib.parse.urlsplit(url)
    if parsed.scheme != "http":
        raise ConfigError(f"{setting_name} must use the http scheme on loopback")
    if parsed.username is not None or parsed.password is not None:
        raise ConfigError(f"{setting_name} must not contain credentials")
    if parsed.query or parsed.fragment:
        raise ConfigError(f"{setting_name} must not contain a query or fragment")
    if parsed.path not in ("", "/"):
        raise ConfigError(f"{setting_name} must not contain a path")
    hostname = parsed.hostname
    if not hostname or not is_loopback_host(hostname):
        raise ConfigError(f"{setting_name} host must be a loopback address")
    try:
        port = parsed.port
    except ValueError as exc:
        raise ConfigError(f"{setting_name} has an invalid port") from exc
    if port is not None and not (1 <= port <= 65535):
        raise ConfigError(f"{setting_name} port must be between 1 and 65535")
    if ":" in hostname:
        host_part = f"[{hostname}]"
    else:
        host_part = hostname
    if port is None:
        return f"http://{host_part}"
    return f"http://{host_part}:{port}"


def load_config_from_env(environ: Mapping[str, str] | None = None) -> CompanionConfig:
    """Build and validate CompanionConfig from environment variables."""
    env = os.environ if environ is None else environ
    client_token = env.get(ENV_CLIENT_TOKEN, "")
    beeper_token = env.get(ENV_BEEPER_TOKEN, "")
    listen_host = env.get(ENV_LISTEN_HOST, DEFAULT_LISTEN_HOST)
    port_raw = env.get(ENV_LISTEN_PORT, str(DEFAULT_LISTEN_PORT))
    beeper_api_url = env.get(ENV_BEEPER_API_URL, DEFAULT_BEEPER_API_URL)
    timeout_raw = env.get(ENV_UPSTREAM_TIMEOUT, str(DEFAULT_UPSTREAM_TIMEOUT_SECONDS))
    limit_raw = env.get(ENV_CHAT_LIMIT, str(DEFAULT_CHAT_LIMIT))

    try:
        listen_port = int(port_raw)
    except ValueError as exc:
        raise ConfigError(f"{ENV_LISTEN_PORT} must be an integer") from exc
    if not (1 <= listen_port <= 65535):
        raise ConfigError(f"{ENV_LISTEN_PORT} must be between 1 and 65535")

    try:
        upstream_timeout = float(timeout_raw)
    except ValueError as exc:
        raise ConfigError(f"{ENV_UPSTREAM_TIMEOUT} must be a number") from exc

    try:
        chat_limit = int(limit_raw)
    except ValueError as exc:
        raise ConfigError(f"{ENV_CHAT_LIMIT} must be an integer") from exc

    return CompanionConfig(
        client_token=client_token,
        beeper_token=beeper_token,
        listen_host=listen_host,
        listen_port=listen_port,
        beeper_api_url=beeper_api_url,
        upstream_timeout_seconds=upstream_timeout,
        chat_limit=chat_limit,
    )


def validate_chat_id(chat_id: Any) -> str:
    """Validate an existing Beeper chat ID provided by the client."""
    if not isinstance(chat_id, str):
        raise BadRequestError("invalid chat id")
    if not chat_id or len(chat_id) > MAX_CHAT_ID_LENGTH:
        raise BadRequestError("invalid chat id")
    if chat_id in (".", ".."):
        raise BadRequestError("invalid chat id")
    for ch in chat_id:
        code = ord(ch)
        if code <= 0x20 or code == 0x7F or ch in ("/", "\\"):
            raise BadRequestError("invalid chat id")
    return chat_id


def validate_message_text(text: Any) -> str:
    """Validate outgoing message text."""
    if not isinstance(text, str):
        raise BadRequestError("invalid message text")
    if not text.strip():
        raise BadRequestError("message text must not be empty")
    if len(text) > MAX_MESSAGE_TEXT_LENGTH:
        raise BadRequestError("message text is too long")
    for ch in text:
        code = ord(ch)
        if code == 0x7F or (code < 0x20 and ch not in ("\n", "\r", "\t")):
            raise BadRequestError("invalid message text")
    return text


def _matches_gmessages_identifier(value: str) -> bool:
    lowered = value.strip().lower()
    return lowered in _GMESSAGES_BRIDGE_IDS or lowered.startswith(_GMESSAGES_PREFIXES)


def _matches_gmessages_network_name(value: str) -> bool:
    return value.strip().lower() in _GMESSAGES_NETWORK_NAMES


def is_connected_google_messages_account(account: Any) -> bool:
    """Return True only when an account is a connected Google Messages account."""
    if not isinstance(account, dict):
        return False

    account_id = account.get("accountID")
    if not isinstance(account_id, str) or not account_id.strip():
        return False

    status = account.get("status")
    if not isinstance(status, str) or status.strip().lower() != "connected":
        return False

    has_metadata = False
    matched_metadata = False

    bridge = account.get("bridge")
    if bridge is not None:
        if not isinstance(bridge, dict):
            return False
        bridge_type = bridge.get("type")
        if isinstance(bridge_type, str) and bridge_type.strip():
            has_metadata = True
            if bridge_type.strip().lower() not in _GMESSAGES_BRIDGE_TYPES:
                return False
            matched_metadata = True
        bridge_id = bridge.get("id")
        if isinstance(bridge_id, str) and bridge_id.strip():
            has_metadata = True
            if not _matches_gmessages_identifier(bridge_id):
                return False
            matched_metadata = True

    network = account.get("network")
    if isinstance(network, str) and network.strip():
        has_metadata = True
        if not _matches_gmessages_network_name(network):
            return False
        matched_metadata = True

    if has_metadata:
        return matched_metadata
    return _matches_gmessages_identifier(account_id)


def _is_chat_allowed(chat: Any, allowed_account_ids: set[str]) -> bool:
    """Check whether a Beeper chat object belongs strictly to allowed Google Messages accounts."""
    if not isinstance(chat, dict):
        return False
    account_id = chat.get("accountID")
    if not isinstance(account_id, str) or account_id not in allowed_account_ids:
        return False
    network = chat.get("network")
    if isinstance(network, str) and network.strip():
        if not _matches_gmessages_network_name(network):
            return False
    if chat.get("merged") is True:
        members = chat.get("memberChats")
        if not isinstance(members, list) or not members:
            return False
        for member in members:
            if not isinstance(member, dict):
                return False
            member_account = member.get("accountID")
            if not isinstance(member_account, str) or member_account not in allowed_account_ids:
                return False
    return True


def _extract_chat_title(chat: Mapping[str, Any]) -> str:
    title = chat.get("title")
    if isinstance(title, str) and title.strip():
        return title
    participants = chat.get("participants")
    if isinstance(participants, dict):
        items = participants.get("items")
        if isinstance(items, list):
            for participant in items:
                if not isinstance(participant, dict) or participant.get("isSelf") is True:
                    continue
                for field in ("fullName", "phoneNumber", "username", "email"):
                    value = participant.get(field)
                    if isinstance(value, str) and value.strip():
                        return value
    return ""


def _extract_message_text(message: Mapping[str, Any]) -> str:
    text = message.get("text")
    if isinstance(text, str) and text != "":
        return text
    attachments = message.get("attachments")
    if isinstance(attachments, list) and attachments:
        return "[Attachment]"
    return ""


def _extract_chat_preview(chat: Mapping[str, Any]) -> str:
    preview = chat.get("preview")
    if isinstance(preview, dict):
        return _extract_message_text(preview)
    if isinstance(preview, str):
        return preview
    return ""


def _parse_iso_timestamp_us(value: Any) -> int | None:
    if not isinstance(value, str) or not value.strip():
        return None
    try:
        dt = datetime.fromisoformat(value)
    except ValueError:
        return None
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    else:
        dt = dt.astimezone(timezone.utc)
    return int(dt.timestamp() * 1_000_000)


def _natural_sort_key(value: Any) -> tuple[tuple[int, int | str], ...]:
    if not isinstance(value, str) or not value:
        return ()
    parts: list[tuple[int, int | str]] = []
    for token in _SORT_KEY_TOKEN_RE.findall(value):
        if token.isdigit():
            parts.append((0, int(token)))
        else:
            parts.append((1, token))
    return tuple(parts)


def sort_messages_oldest_first(items: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Return message objects sorted strictly oldest first."""
    if len(items) <= 1:
        return list(items)

    indexed = list(enumerate(items))
    timestamps = [_parse_iso_timestamp_us(item.get("timestamp")) for item in items]
    if all(ts is not None for ts in timestamps):
        # Detect reverse order for tie-breaking when sortKey is absent.
        descending = timestamps[0] > timestamps[-1]  # type: ignore[operator]

        def ts_key(pair: tuple[int, dict[str, Any]]) -> tuple[int, tuple[tuple[int, int | str], ...], int]:
            idx, item = pair
            ts = timestamps[idx]
            assert ts is not None
            tie_idx = -idx if descending else idx
            return (ts, _natural_sort_key(item.get("sortKey")), tie_idx)

        return [item for _, item in sorted(indexed, key=ts_key)]

    sort_keys = [_natural_sort_key(item.get("sortKey")) for item in items]
    if all(bool(sk) for sk in sort_keys):
        return [
            item
            for _, item in sorted(indexed, key=lambda pair: (sort_keys[pair[0]], pair[0]))
        ]

    return list(items)


class _NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    """Block HTTP redirects so the local Beeper token cannot be forwarded elsewhere."""

    def redirect_request(  # type: ignore[override]
        self, req: Any, fp: Any, code: int, msg: str, headers: Any, newurl: str
    ) -> None:
        try:
            if fp is not None:
                fp.close()
        except Exception:
            pass
        raise UpstreamError(HTTPStatus.BAD_GATEWAY, "upstream redirect rejected")


class BeeperClient:
    """Minimal no-retry HTTP client for the local Beeper Desktop API."""

    def __init__(
        self,
        base_url: str,
        access_token: str,
        timeout_seconds: float = DEFAULT_UPSTREAM_TIMEOUT_SECONDS,
    ) -> None:
        self._base_url = validate_loopback_http_url(base_url, ENV_BEEPER_API_URL)
        validate_beeper_token(access_token)
        self._access_token = access_token
        self._timeout_seconds = float(timeout_seconds)
        # Disable proxies and redirects so tokens never leave loopback.
        self._opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({}),
            _NoRedirectHandler(),
        )

    def _request_json(
        self,
        method: str,
        path: str,
        query: list[tuple[str, str]] | None = None,
        body: dict[str, Any] | None = None,
        allow_404: bool = False,
    ) -> tuple[int, Any]:
        url = f"{self._base_url}{path}"
        if query:
            url = f"{url}?{urllib.parse.urlencode(query, doseq=True)}"

        data: bytes | None = None
        headers = {
            "Authorization": f"Bearer {self._access_token}",
            "Accept": "application/json",
        }
        if body is not None:
            data = json.dumps(body, separators=(",", ":")).encode("utf-8")
            headers["Content-Type"] = "application/json; charset=utf-8"

        request = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with self._opener.open(request, timeout=self._timeout_seconds) as response:
                status = response.status
                raw = response.read(MAX_UPSTREAM_BODY_BYTES + 1)
        except UpstreamError:
            raise
        except urllib.error.HTTPError as exc:
            status = exc.code
            try:
                exc.close()
            except Exception:
                pass
            if allow_404 and status == HTTPStatus.NOT_FOUND:
                return status, None
            if status in (HTTPStatus.UNAUTHORIZED, HTTPStatus.FORBIDDEN):
                raise UpstreamError(
                    HTTPStatus.BAD_GATEWAY, "upstream authentication failed"
                ) from None
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "upstream request failed") from None
        except TimeoutError:
            raise UpstreamError(HTTPStatus.GATEWAY_TIMEOUT, "upstream timeout") from None
        except urllib.error.URLError as exc:
            if isinstance(exc.reason, TimeoutError):
                raise UpstreamError(HTTPStatus.GATEWAY_TIMEOUT, "upstream timeout") from None
            raise UpstreamError(
                HTTPStatus.SERVICE_UNAVAILABLE, "upstream unavailable"
            ) from None
        except OSError:
            raise UpstreamError(
                HTTPStatus.SERVICE_UNAVAILABLE, "upstream unavailable"
            ) from None

        if len(raw) > MAX_UPSTREAM_BODY_BYTES:
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "upstream response too large")

        try:
            parsed = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "invalid upstream response") from None
        return status, parsed

    def list_accounts(self) -> list[dict[str, Any]]:
        status, payload = self._request_json("GET", "/v1/accounts")
        if status != HTTPStatus.OK:
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "upstream accounts error")
        if isinstance(payload, list):
            items = payload
        elif isinstance(payload, dict) and isinstance(payload.get("items"), list):
            items = payload["items"]
        else:
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "invalid accounts response")
        return [item for item in items if isinstance(item, dict)]

    def list_chats(self, account_ids: list[str], limit: int) -> list[dict[str, Any]]:
        query: list[tuple[str, str]] = [("accountIDs", aid) for aid in sorted(account_ids)]
        query.append(("limit", str(limit)))
        status, payload = self._request_json("GET", "/v1/chats", query=query)
        if status != HTTPStatus.OK or not isinstance(payload, dict):
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "upstream chats error")
        items = payload.get("items")
        if not isinstance(items, list):
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "invalid chats response")
        return [item for item in items if isinstance(item, dict)]

    def get_chat(self, chat_id: str) -> dict[str, Any] | None:
        encoded = urllib.parse.quote(chat_id, safe="")
        status, payload = self._request_json(
            "GET", f"/v1/chats/{encoded}", allow_404=True
        )
        if status == HTTPStatus.NOT_FOUND:
            return None
        if status != HTTPStatus.OK or not isinstance(payload, dict):
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "upstream chat lookup failed")
        return payload

    def list_messages(self, chat_id: str) -> list[dict[str, Any]]:
        encoded = urllib.parse.quote(chat_id, safe="")
        status, payload = self._request_json(
            "GET", f"/v1/chats/{encoded}/messages", allow_404=True
        )
        if status == HTTPStatus.NOT_FOUND:
            raise ChatNotFoundError()
        if status != HTTPStatus.OK or not isinstance(payload, dict):
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "upstream messages error")
        items = payload.get("items")
        if not isinstance(items, list):
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "invalid messages response")
        return [item for item in items if isinstance(item, dict)]

    def send_message(self, chat_id: str, text: str) -> tuple[int, Any]:
        """Send one message upstream without any retry."""
        encoded = urllib.parse.quote(chat_id, safe="")
        return self._request_json(
            "POST",
            f"/v1/chats/{encoded}/messages",
            body={"text": text},
            allow_404=True,
        )


class CompanionService:
    """Enforces Google Messages scoping and maps Beeper payloads to MR Phone contract."""

    def __init__(self, client: BeeperClient, chat_limit: int = DEFAULT_CHAT_LIMIT) -> None:
        self._client = client
        self._chat_limit = chat_limit

    def _connected_gmessages_account_ids(self) -> set[str]:
        accounts = self._client.list_accounts()
        return {
            account["accountID"]
            for account in accounts
            if is_connected_google_messages_account(account)
        }

    def _require_existing_gmessages_chat(self, chat_id: str) -> set[str]:
        allowed_accounts = self._connected_gmessages_account_ids()
        if not allowed_accounts:
            raise ChatNotFoundError()
        chat = self._client.get_chat(chat_id)
        if chat is None or not _is_chat_allowed(chat, allowed_accounts):
            raise ChatNotFoundError()
        returned_id = chat.get("id")
        if returned_id is not None and returned_id != chat_id:
            raise ChatNotFoundError()
        return allowed_accounts

    def list_chats(self) -> dict[str, list[dict[str, str]]]:
        allowed_accounts = self._connected_gmessages_account_ids()
        if not allowed_accounts:
            return {"chats": []}
        raw_chats = self._client.list_chats(sorted(allowed_accounts), self._chat_limit)
        chats: list[dict[str, str]] = []
        for chat in raw_chats:
            if not _is_chat_allowed(chat, allowed_accounts):
                continue
            chat_id = chat.get("id")
            try:
                validated_id = validate_chat_id(chat_id)
            except BadRequestError:
                continue
            chats.append(
                {
                    "id": validated_id,
                    "title": _extract_chat_title(chat),
                    "preview": _extract_chat_preview(chat),
                }
            )
        return {"chats": chats}

    def list_messages(self, chat_id: str) -> dict[str, list[dict[str, Any]]]:
        validated_chat_id = validate_chat_id(chat_id)
        allowed_accounts = self._require_existing_gmessages_chat(validated_chat_id)
        raw_messages = self._client.list_messages(validated_chat_id)

        filtered: list[dict[str, Any]] = []
        for msg in raw_messages:
            msg_id = msg.get("id")
            if not isinstance(msg_id, str) or not msg_id:
                continue
            msg_account = msg.get("accountID")
            if msg_account is not None and msg_account not in allowed_accounts:
                continue
            msg_chat = msg.get("chatID")
            if msg_chat is not None and msg_chat != validated_chat_id:
                continue
            filtered.append(msg)

        ordered = sort_messages_oldest_first(filtered)
        messages = [
            {
                "id": msg["id"],
                "text": _extract_message_text(msg),
                "mine": msg.get("isSender") is True,
            }
            for msg in ordered
        ]
        return {"messages": messages}

    def send_message(self, chat_id: str, text: str) -> dict[str, bool]:
        validated_chat_id = validate_chat_id(chat_id)
        validated_text = validate_message_text(text)
        self._require_existing_gmessages_chat(validated_chat_id)

        status, payload = self._client.send_message(validated_chat_id, validated_text)
        if status == HTTPStatus.NOT_FOUND:
            raise ChatNotFoundError()
        if status not in (HTTPStatus.OK, HTTPStatus.CREATED, HTTPStatus.ACCEPTED):
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "upstream send not accepted")
        if not isinstance(payload, dict):
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "upstream send not accepted")

        pending_id = payload.get("pendingMessageID")
        if not isinstance(pending_id, str) or not pending_id.strip():
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "upstream send not accepted")

        routed_chat_id = payload.get("chatID")
        if routed_chat_id is not None and routed_chat_id != validated_chat_id:
            raise UpstreamError(HTTPStatus.BAD_GATEWAY, "upstream send target mismatch")

        return {"accepted": True}


class CompanionHTTPServer(ThreadingHTTPServer):
    """Loopback-only threaded HTTP server without traceback or secret logging."""

    allow_reuse_address = True
    daemon_threads = True

    def __init__(self, config: CompanionConfig, service: CompanionService | None = None) -> None:
        validate_loopback_host(config.listen_host, ENV_LISTEN_HOST)
        try:
            if ipaddress.ip_address(config.listen_host).version == 6:
                self.address_family = socket.AF_INET6
        except ValueError:
            pass
        self.config = config
        if service is None:
            client = BeeperClient(
                base_url=config.beeper_api_url,
                access_token=config.beeper_token,
                timeout_seconds=config.upstream_timeout_seconds,
            )
            service = CompanionService(client=client, chat_limit=config.chat_limit)
        self.service = service
        super().__init__((config.listen_host, config.listen_port), CompanionRequestHandler)

    def handle_error(self, request: Any, client_address: Any) -> None:
        """Suppress stack traces so secrets or message bodies never print to stderr."""
        return


class CompanionRequestHandler(BaseHTTPRequestHandler):
    """Strict bearer-authenticated handler for MR Phone companion routes."""

    protocol_version = "HTTP/1.1"
    server: CompanionHTTPServer

    def log_message(self, format: str, *args: Any) -> None:
        """Disable default access logging to prevent leaking chat IDs or metadata."""
        return

    def log_error(self, format: str, *args: Any) -> None:
        """Disable default error logging to prevent leaking secrets or message text."""
        return

    def send_error(
        self, code: int, message: str | None = None, explain: str | None = None
    ) -> None:
        """Return safe JSON errors instead of stdlib HTML error pages."""
        if code == HTTPStatus.NOT_IMPLEMENTED and not self._check_bearer_auth():
            self._send_json(
                HTTPStatus.UNAUTHORIZED,
                {"error": "unauthorized"},
                extra_headers={"WWW-Authenticate": "Bearer"},
            )
            return
        self.close_connection = True
        self._send_json(code, {"error": "request error"}, extra_headers={"Connection": "close"})

    def _send_json(
        self,
        status: int,
        payload: Mapping[str, Any],
        extra_headers: Mapping[str, str] | None = None,
    ) -> None:
        body = json.dumps(payload, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        if extra_headers:
            for key, value in extra_headers.items():
                self.send_header(key, value)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _check_bearer_auth(self) -> bool:
        auth_headers = self.headers.get_all("Authorization")
        if not auth_headers or len(auth_headers) != 1:
            return False
        parts = auth_headers[0].split(" ")
        if len(parts) != 2 or parts[0] != "Bearer" or not parts[1]:
            return False
        return hmac.compare_digest(parts[1], self.server.config.client_token)

    def _parse_chat_query(self, raw_query: str) -> str:
        if not raw_query:
            raise BadRequestError("missing chat parameter")
        try:
            params = urllib.parse.parse_qs(
                raw_query, keep_blank_values=True, strict_parsing=True
            )
        except ValueError:
            raise BadRequestError("invalid query string") from None
        if set(params.keys()) != {"chat"} or len(params["chat"]) != 1:
            raise BadRequestError("invalid query parameters")
        return validate_chat_id(params["chat"][0])

    def _read_json_body(self) -> dict[str, Any]:
        content_type = self.headers.get("Content-Type", "")
        media_type = content_type.split(";", 1)[0].strip().lower()
        if media_type != "application/json":
            self.close_connection = True
            raise CompanionError(
                HTTPStatus.UNSUPPORTED_MEDIA_TYPE,
                "content-type must be application/json",
            )

        if self.headers.get("Transfer-Encoding"):
            self.close_connection = True
            raise CompanionError(
                HTTPStatus.LENGTH_REQUIRED, "content-length header is required"
            )

        length_raw = self.headers.get("Content-Length")
        if length_raw is None:
            self.close_connection = True
            raise CompanionError(
                HTTPStatus.LENGTH_REQUIRED, "content-length header is required"
            )
        try:
            content_length = int(length_raw)
        except ValueError:
            self.close_connection = True
            raise BadRequestError("invalid content-length") from None
        if content_length < 0:
            self.close_connection = True
            raise BadRequestError("invalid content-length")
        if content_length > MAX_REQUEST_BODY_BYTES:
            self.close_connection = True
            raise CompanionError(
                HTTPStatus.REQUEST_ENTITY_TOO_LARGE, "request body too large"
            )

        raw = self.rfile.read(content_length)
        if len(raw) != content_length:
            self.close_connection = True
            raise BadRequestError("incomplete request body")

        try:
            payload = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            raise BadRequestError("invalid json body") from None

        if not isinstance(payload, dict):
            raise BadRequestError("json body must be an object")
        return payload

    def _dispatch(self, method: str) -> None:
        if not self._check_bearer_auth():
            self._send_json(
                HTTPStatus.UNAUTHORIZED,
                {"error": "unauthorized"},
                extra_headers={"WWW-Authenticate": "Bearer"},
            )
            return

        parsed = urllib.parse.urlsplit(self.path)
        path = parsed.path

        try:
            if path == "/v1/chats":
                if method != "GET":
                    self._send_json(
                        HTTPStatus.METHOD_NOT_ALLOWED,
                        {"error": "method not allowed"},
                        extra_headers={"Allow": "GET"},
                    )
                    return
                if parsed.query:
                    raise BadRequestError("unexpected query parameters")
                result = self.server.service.list_chats()
                self._send_json(HTTPStatus.OK, result)
                return

            if path == "/v1/messages":
                if method == "GET":
                    chat_id = self._parse_chat_query(parsed.query)
                    result = self.server.service.list_messages(chat_id)
                    self._send_json(HTTPStatus.OK, result)
                    return
                if method == "POST":
                    if parsed.query:
                        raise BadRequestError("unexpected query parameters")
                    body = self._read_json_body()
                    if set(body.keys()) != {"chat", "text"}:
                        raise BadRequestError("body must contain only chat and text")
                    result = self.server.service.send_message(body["chat"], body["text"])
                    self._send_json(HTTPStatus.OK, result)
                    return
                self._send_json(
                    HTTPStatus.METHOD_NOT_ALLOWED,
                    {"error": "method not allowed"},
                    extra_headers={"Allow": "GET, POST"},
                )
                return

            self._send_json(HTTPStatus.NOT_FOUND, {"error": "not found"})
        except CompanionError as exc:
            headers = {"Connection": "close"} if self.close_connection else None
            self._send_json(exc.status, {"error": exc.safe_message}, extra_headers=headers)
        except Exception:
            self.close_connection = True
            self._send_json(
                HTTPStatus.INTERNAL_SERVER_ERROR,
                {"error": "internal error"},
                extra_headers={"Connection": "close"},
            )

    def do_GET(self) -> None:
        self._dispatch("GET")

    def do_POST(self) -> None:
        self._dispatch("POST")

    def do_PUT(self) -> None:
        self._dispatch("PUT")

    def do_PATCH(self) -> None:
        self._dispatch("PATCH")

    def do_DELETE(self) -> None:
        self._dispatch("DELETE")

    def do_HEAD(self) -> None:
        self._dispatch("HEAD")

    def do_OPTIONS(self) -> None:
        self._dispatch("OPTIONS")

    def do_TRACE(self) -> None:
        self._dispatch("TRACE")

    def do_CONNECT(self) -> None:
        self._dispatch("CONNECT")


def main(argv: list[str] | None = None) -> int:
    """CLI entrypoint for the MR Phone Beeper Desktop companion."""
    args = sys.argv[1:] if argv is None else argv
    if args in (["-h"], ["--help"]):
        sys.stdout.write(
            "MR Phone Beeper Desktop companion (loopback-only).\n"
            f"Required env vars: {ENV_CLIENT_TOKEN} (>= {MIN_CLIENT_TOKEN_LENGTH} chars), "
            f"{ENV_BEEPER_TOKEN} (separate local Beeper Desktop token).\n"
            f"Optional env vars: {ENV_LISTEN_HOST} ({DEFAULT_LISTEN_HOST}), "
            f"{ENV_LISTEN_PORT} ({DEFAULT_LISTEN_PORT}), "
            f"{ENV_BEEPER_API_URL} ({DEFAULT_BEEPER_API_URL}), "
            f"{ENV_UPSTREAM_TIMEOUT} ({DEFAULT_UPSTREAM_TIMEOUT_SECONDS}), "
            f"{ENV_CHAT_LIMIT} ({DEFAULT_CHAT_LIMIT}).\n"
        )
        return 0
    if args:
        sys.stderr.write("error: unexpected arguments; configure via environment variables\n")
        return 2

    try:
        config = load_config_from_env()
    except ConfigError as exc:
        sys.stderr.write(f"configuration error: {exc}\n")
        return 2

    server = CompanionHTTPServer(config)

    def _handle_stop(signum: int, frame: Any) -> None:
        raise KeyboardInterrupt()

    signal.signal(signal.SIGTERM, _handle_stop)

    host, port = server.server_address[:2]
    sys.stderr.write(
        f"MR Phone companion listening on http://{host}:{port} (loopback only)\n"
    )
    sys.stderr.flush()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
