# TaptapPing APK

Standalone Android app that checks a list of IPs/domains as proxy
addresses — the successor to the TaptapPing Magisk module (v1.6.4,
retired). No Magisk, no flash, no reboot: install the APK and check.

## What it does

- Reads a list of IPs/domains (bundled: 249 Cloudflare IPs from
  `ips.yaml` snapshot 2026-11-06, plus the 16 bug domains).
- Tests each entry as the address of one proxy account
  (VMess/VLESS/Trojan/Shadowsocks, WS/TLS) using the in-app engine
  copied from TaptapNG v1.0.32 — a full probe dial (protocol header
  + probe body, response header verified). **No primer is ever
  invoked, so a green result is honest.**
- Modes WS / Onering / SNI — same semantics as the Magisk module:
  - **WS:** the list item IS the address.
  - **Onering:** the item is the bug domain (hidden in TLS ext
    `0xff00`); address + SNI stay the real domain.
  - **SNI:** the item is the TLS SNI; address stays the real domain.
- Shows per-item latency + working/failed status (failure stage:
  `DNS gagal` / `TCP gagal` / `TLS gagal` / `WS gagal` /
  `VMess gagal` …).
- Results are copyable: **Salin yang jalan (ms)** copies
  `<entry> <ms>ms <proto>` lines (fastest first, same as the
  module's `proxy-ok.txt`); **Salin IP jalan** copies bare entries
  one per line (pasteable into Daftar IP); **tap one row** to copy
  that entry.
- Import Link (`vmess://` / `vless://` / `trojan://` / `ss://`)
  sets the account; the link's address is the real domain — the
  test address always comes from the list.
- Dials go direct: if another VPN is active, sockets are bound to
  the physical (non-VPN) network; otherwise plain direct dial.

## How to test

1. Import your account link (the same one the Magisk module used).
2. Load the bundled 249-IP list (first run does this automatically).
3. Start the check. Control: **104.17.3.81 must pass**; a dead IP
   must fail. If many time out at once, lower the parallelism
   (the server is single-login — the module waited 5 s between
   entries for the same reason).
4. Copy the working list with **Salin IP jalan**.

## Caveats

- VMess/VLESS "OK" = full authenticated handshake. Trojan/SS "OK"
  only means the transport is up and the header was written — those
  protocols have no response handshake, so a wrong password still
  reports OK (shown as `…ms (transport)`).
- SlowDNS is NOT included (the engine's SlowDNS ladder was rewired
  to plain `Transport.open`); SSH is not checked.
- The check dials each candidate as the entry itself — it does not
  fetch a test URL through the proxy (unlike the Magisk module's
  curl probe). The probe response header is the verdict.

## Build

Android (Kotlin, Views, no Compose, no bundled core). Gradle is
blocked in the dev VM, so builds run on GitHub Actions CI
(`.github/workflows/build.yml`): unit tests → release APK (R8)
signed with the stable keystore from repo secrets
(`KEYSTORE_BASE64` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` /
`KEY_PASSWORD`). The keystore file lives outside the repo
(`~/workspace/build/taptapping-release.keystore`, alias
`taptapping`); its password is only in the GitHub secrets.

Engine provenance: `app/src/main/java/com/taptap/ping/engine/`
is copied from TaptapNG v1.0.32 (`Taptap56/taptapng`, branch
`v1032-from-1030`/`v1033-rx-from-1032`, package renamed
`com.taptap.ng` → `com.taptap.ping.engine`), with three surgical
changes: SlowDNS ladder rewired to `Transport.open`, Mux
`fromSettings` removed (mux stays OFF), SSH rejected in
`ProxyClientFactory`. The TaptapNG tree itself was not modified.
