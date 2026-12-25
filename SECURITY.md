# Security policy

## Dependency provenance

- Android native core is the official XTLS/libXray Android AAR, pinned to release `v26.12.22`.
- The archive SHA-256 is checked before the AAR is used by CI.
- The matching upstream `go.mod` and `go.sum` are mirrored under `security/libxray/` so Dependabot and OSV-Scanner can inspect the Go dependency graph that is otherwise hidden inside the AAR.
- Do not replace the pinned artifact without updating the version, checksum, mirrored Go manifests and the generated gomobile API inspection.

## Known Xray-core advisory

GitHub Advisory `GHSA-5wf9-h793-w73c` describes a high-severity certificate-name verification issue involving `pinnedPeerCertSha256`. The affected Xray-core range ends before `1.260327.1-0.20260710210335-64fada32b5b9`. The Xray-core revision pinned by libXray `v26.12.22` is `1.260327.1-0.20261222153708-cb0b20ee851d`, which is newer than the patched revision.

The advisory has no CVE identifier; it is tracked by its GHSA ID. This version check is not a substitute for ongoing vulnerability scanning.

## QUIC and UDP/443

- TUN must carry both TCP and UDP.
- For VLESS `xtls-rprx-vision`, the client policy changes the runtime copy to `xtls-rprx-vision-udp443`; standard Vision intercepts UDP/443 and can prevent QUIC.
- If VLESS Mux is enabled, `xudpProxyUDP443` is set to `skip` when its value would otherwise reject QUIC, so UDP/443 uses the same outbound without Mux.
- Imported profile data is not rewritten on disk; the policy is applied to a runtime copy and logged.
- A successful outbound HTTP probe does not prove QUIC. QUIC must be tested separately with UDP/443 traffic and application-level checks.

## Operational safeguards

- Never log profile JSON, UUIDs, REALITY private material, passwords, tokens or packet payloads.
- Keep profile data encrypted with Android Keystore-backed AES-GCM.
- Keep TUN and proxy-core lifecycle ownership in the foreground VPN service.
- Run dependency scanning on pushes and weekly; review and update the pinned libXray release when advisories affect its dependency graph.
