# MR Phone Beeper Desktop Companion

Optional Python 3 stdlib loopback proxy between MR Phone and the local Beeper Desktop API.
It exposes only connected Google Messages accounts and their existing threads for two-way RCS/SMS messaging.

## Contents

| Path | What |
| --- | --- |
| `beeper_companion.py` | Loopback-only HTTP server using Python 3 stdlib |
| `test_beeper_companion.py` | Fast mocked unit and HTTP contract tests |
| `SETUP.md` | Full setup guide, environment variables, Tailscale Serve, and API contract |

## Run

Follow [SETUP.md](SETUP.md) to pair Google Messages, start the companion and link MR Phone.

## Test

Run the mocked test suite from the repository root. It makes no live network calls and accesses no real accounts.

```sh
python3 -m unittest discover -s companion -p 'test_*.py' -v
```
