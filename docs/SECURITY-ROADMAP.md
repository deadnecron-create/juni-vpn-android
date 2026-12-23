# Juni VPN — Security and censorship-resistance roadmap

Status: design requirements; not a claim that these protections are implemented.
Last reviewed: 2026-12-24.

## Product security goals

1. Prevent accidental traffic escape when the tunnel is starting, stopping, reconnecting, or failing.
2. Keep DNS, IPv4, and IPv6 behavior explicit and testable.
3. Protect Xray's own sockets from being routed back into its TUN.
4. Store imported credentials safely and never expose them in logs, crash reports, analytics, screenshots, or exported diagnostics.
5. Offer transparent per-app routing controls.
6. Make censorship resistance configurable and measurable without promising undetectability.
7. Make platform limitations visible to the user instead of silently claiming "100% leak protection".

## Threat model

We consider:
- passive observers on Wi-Fi/mobile networks and the access ISP;
- network operators applying IP/port blocking, DNS interference, TLS/DPI classification, throttling, and connection resets;
- hostile local-network peers;
- malicious or privacy-invasive apps on the same Android device;
- accidental failures: process death, native engine crash, network handover, sleep/resume, DNS resolver changes, IPv6 availability changes, malformed imported configuration.

Out of scope for a normal, non-root Android app:
- hiding Android's system VPN indicator or making the OS report that no VPN transport exists;
- defeating a compromised Android kernel, rooted device, malicious firmware, or an app with privileged/system access;
- guaranteeing anonymity against endpoint account identifiers, cookies, app telemetry, browser fingerprinting, or a destination that already knows the user;
- guaranteeing that a server IP or a censorship-resistant transport will never be blocked.

## Findings that materially affect the design

### Android routing and leak risks

- Android documents that a VPN app must read packets from the TUN descriptor and write decrypted inbound packets back, and must use strong encryption. The VPN service is a privileged network boundary and must be treated as security-critical.
- Android supports Always-on VPN and a system "Block connections without VPN" / lockdown setting. The OS owns this setting; the app must guide the user to enable it and must not imply it can silently force it.
- Android VPN reconfiguration can have brief leak windows. Mullvad documents possible leaks during reconnect/reconfigure/force-stop, including app traffic, native `getaddrinfo`, Private DNS and OS connectivity checks; it reports no reliable app-side mitigation for some of these OS behaviors.
- Android broadcast/multicast traffic to the local LAN may bypass VPN routing.
- Mullvad documents Android 16+ UDP leak behavior involving `ConnectivityManager.registerQuicConnectionClosePayload`, and a separate NAT-traversal keep-alive leak class. These are OS-level limitations, not something a normal VPN app can fully repair.
- Android may expose the VPN interface address to a same-LAN peer via ARP behavior. This is not equivalent to exposing the public ISP address, but it can reveal VPN use or a stable tunnel address.
- Independent 2026 MVPNalyzer research found significant DNS/browser traffic leaks, unencrypted traffic, weak hardening, and device identifier exfiltration among a sample of popular Android VPN apps. Juni must not reproduce those anti-patterns.

### Protocol identification and censorship

- Blocking does not require breaking encryption. A censor can classify connection metadata, destination IP/port, TLS ClientHello characteristics, packet lengths/directions/timing, connection behavior, or active-probe responses.
- Recent CenKL research reports that several popular obfuscated protocols remain distinguishable from ordinary TLS, sometimes from the first post-handshake packet. Making only SNI/handshake contents look ordinary is not sufficient.
- OpenVPN and WireGuard have published fingerprinting research; TLS-like transports are harder to block without collateral damage, but are not undetectable.
- Xray REALITY is a TLS-like camouflage mechanism. It improves the handshake appearance when correctly configured, but it does not make the destination IP invisible, erase traffic-shape fingerprints, defeat all DPI, or prevent blocking of the server IP.
- Our existing VLESS + REALITY + Vision profile is a useful first supported profile, not a universal anti-censorship guarantee. Do not silently rewrite user-supplied serverName, fingerprint, publicKey, shortId, flow, or endpoint.

## Required implementation controls

### A. TUN lifecycle and fail-closed behavior

- Establish TUN only after Android VPN consent and after validating the configuration.
- Pass the TUN file descriptor through the documented libXray config environment field `env.xray.tun.fd` before calling `runXray`; do not create a TUN that has no active packet consumer.
- Treat startup as a transaction: prepare builder/routes/DNS, establish descriptor, start engine, verify `getXrayState`, then report Connected. On any failure, stop engine, close descriptor, restore DNS state and report Disconnected/Error.
- On stop/revoke, stop Xray first, then reset process DNS and close the TUN descriptor. Make cleanup idempotent and safe under concurrent callbacks.
- Handle process death, Android service revoke, Wi-Fi↔cellular handover, airplane mode, IPv4/IPv6 changes, sleep/resume, and repeated start/stop.
- No "Connected" state until the engine is running and a real traffic probe succeeds.

### B. Socket protection and DNS

- Register libXray dialer and listener controllers and implement each with Android `VpnService.protect(fd)`. A failed protect is a hard connection-start failure, not a warning.
- Configure libXray `setDNS(controller, numericDnsEndpoint)` before `runXray`; call `resetDNS()` after Xray has stopped. Avoid hostname resolution to bootstrap the DNS server.
- Decide DNS policy explicitly: tunnel DNS by default; optional user-selected resolver; no silent fallback to the physical network.
- Test DNS A and AAAA, DNS-over-TLS/Private DNS interaction, native resolver calls, browser DoH, app-specific DNS, and DNS behavior during reconnect. Explain that apps using their own DoH can still select their own resolver unless policy blocks/routes it.
- Never claim that setting a VPN DNS server guarantees every Android system DNS path is leak-proof during OS reconfiguration.

### C. IPv4, IPv6 and routes

- Do not use an IPv4-only tunnel while leaving IPv6 unhandled. Either route IPv4 and IPv6 through a working dual-stack tunnel, or explicitly exclude/block IPv6 in the VPN interface and verify no IPv6 packet escapes.
- Configure explicit routes and DNS addresses; avoid accidental default-route gaps and overly broad LAN bypasses.
- Test IPv4-only, IPv6-only, dual-stack, NAT64/464XLAT, Wi-Fi, mobile data, and network handover.
- WebRTC and browser IP tests are useful diagnostics, but they do not prove that every app's traffic is tunneled.

### D. Kill switch and recovery

- Provide clear setup guidance for Android Always-on VPN + Block connections without VPN (Lockdown).
- Show whether the user has enabled system lockdown only where it can be reliably determined; otherwise say "check Android VPN settings".
- Do not implement a fake in-app kill switch that only changes UI state. Explain the difference between system lockdown and app-level reconnect behavior.
- Add a "pause/stop" confirmation when lockdown may cut all connectivity.
- Test engine crash, service crash, force-stop, reboot, update, permission revoke, invalid config, no server reachability, and reconnect loops.

### E. Per-app routing and privacy controls

- Provide two mutually exclusive, understandable modes: include only selected apps in VPN, or exclude selected apps from VPN.
- Persist package names, not transient list positions. Handle app uninstall/reinstall and missing packages.
- Use Android's per-app VPN builder allow/disallow application API for coarse routing. Do not mix allowlist and denylist in one builder.
- If using libXray's `registerProcessFinder` and `setTunFlowAdmission`, resolve UID correctly and default to deny on unknown UID when a restrictive policy is enabled. Never use an ambiguous UID result to silently bypass the tunnel.
- Explain that excluded VK/Mail.ru traffic will use the normal network and reveal the ISP-facing IP to those apps. Included apps may detect VPN transport/system state; a normal app cannot hide the OS VPN indicator.
- Do not promise to hide VPN usage from apps or defeat app-side VPN detection.

### F. Configuration and secret handling

- Treat imported JSON, VLESS UUIDs, public keys, subscription URLs, and future credentials as secrets or security-sensitive input.
- Store secrets with Android Keystore-backed encryption; keep key material out of plaintext preferences, logs, analytics, crash breadcrumbs, clipboard history where controllable, and exported debug bundles.
- Redact UUIDs, URLs with tokens, server names if user requests, and all key fields in diagnostics.
- Validate JSON size, structure, supported outbound and required REALITY fields before invoking native code. Reject unknown or unsupported config instead of silently weakening security.
- Do not fetch remote config or update endpoints without authenticated transport and integrity checks.
- Pin libXray release version and SHA-256; review upstream changes and security advisories before upgrades. Keep native dependencies minimal and do not load a second independent Go runtime into the same process.

### G. Censorship-resistance strategy

- Keep protocol/transport choice separate from routing and leak-protection logic.
- First support the user's known VLESS + REALITY + Vision config faithfully.
- Add diagnostics for handshake failure, timeout, reset, DNS failure, route failure and engine error without logging secrets.
- Future alternative transports should be added only when supported by upstream Xray and tested against realistic networks. Do not invent a "stealth" toggle that merely changes labels or randomizes fields.
- Measure protocol distinguishability using controlled test captures: handshake, first application packets, packet-size/direction/timing distributions, reconnect behavior, and server response to invalid handshakes. Compare against real browser TLS traffic. Do not claim undetectability from a successful connection test.
- Keep server IP rotation, fallback endpoints, and transport fallback as explicit user/provider configuration; fallback must not downgrade encryption or silently switch to a plaintext proxy.
- Do not use domain fronting or third-party domains as cover unless the operator owns/has permission to use the destination and the upstream protocol explicitly supports it.

## Acceptance test matrix before calling Juni a secure daily-use VPN

1. Verify the public IPv4 and IPv6 address from at least two independent test endpoints.
2. Verify DNS resolver and DNS egress while connected, during connect/disconnect, and during network handover.
3. Capture traffic on the physical interface: only protected tunnel packets and explicitly documented system exceptions should be visible; no destination browsing/DNS traffic should escape in normal operation.
4. Repeat with IPv6 enabled, Private DNS enabled, browser DoH, and at least one app with its own networking stack.
5. Kill the app process and crash/stop the native engine; verify lockdown behavior and record any OS-level exceptions.
6. Switch Wi-Fi↔mobile, toggle airplane mode, reboot, lock/unlock, and resume from sleep.
7. Test allowlist and denylist with real packages; verify actual egress IP per app and DNS behavior.
8. Test invalid/malformed configs, wrong REALITY credentials, unreachable endpoint, server reset, timeout and stale config.
9. Confirm no secrets in Logcat, crash reports, app files, Git history, CI logs or diagnostic export.
10. Run tests on the user's actual Android/OnePlus build; emulator-only success is insufficient.

## Delivery order

P0 — before real traffic:
- exact libXray ABI integration;
- TUN FD lifecycle and service state machine;
- protect dialer/listener sockets;
- explicit DNS setup/cleanup;
- dual-stack routing or explicit IPv6 blocking;
- fail-closed error handling and no false Connected state.

P1 — before daily use:
- Always-on/Lockdown instructions;
- network-change/reconnect lifecycle;
- configuration secret storage and redacted diagnostics;
- IPv4/IPv6/DNS leak test suite.

P2 — privacy and censorship options:
- per-app allowlist/denylist;
- transparent VPN detection caveat;
- protocol diagnostics and controlled traffic-shape evaluation;
- alternative upstream-supported transports/fallbacks.

## References

- Android VPN developer guide: https://developer.android.com/develop/connectivity/vpn
- Android VpnService API / protect(): https://developer.android.com/reference/android/net/VpnService
- Mullvad Android and platform known issues: https://github.com/mullvad/mullvadvpn-app/blob/main/docs/known-issues.md
- Mullvad DNS leak analysis: https://mullvad.net/en/blog/dns-traffic-can-leak-outside-the-vpn-tunnel-on-android
- University of Michigan MVPNalyzer summary (NDSS 2026): https://news.engin.umich.edu/2026/07/mobile-vpn-security-is-not-as-strong-as-advertised/
- MVPNalyzer paper: https://www.ndss-symposium.org/wp-content/uploads/2026-s1573-paper.pdf
- CenKL traffic-shape analysis: https://censoredplanet.org/papers/cenkl.pdf
- Xray REALITY documentation: https://github.com/XTLS/Xray-docs-next/blob/main/docs/en/config/transports/reality.md
- XTLS/libXray API and Android wrapper: https://github.com/XTLS/libXray/tree/v26.12.22
