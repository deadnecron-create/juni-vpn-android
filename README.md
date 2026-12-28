# Juni VPN — Android

Juni VPN is an Android VPN client under active development. The current source integrates the pinned XTLS/libXray runtime with Android `VpnService` for an initial VLESS + REALITY path. The app also contains an IKEv2/IPsec tab, but **IKEv2 connection support is not implemented yet**.

> **Development status:** a successful CI build proves that the APK compiles. Profile storage, reload after app restart, editing and deletion have been manually checked on a OnePlus 15. This does not prove that traffic is correctly tunneled, that DNS/IPv6 cannot leak, or that the app is safe for daily use; end-to-end VPN and leak testing remain outstanding.

## Current implementation

- Android application written in Kotlin.
- VLESS + REALITY configuration input, structural validation, and multi-profile management.
- VLESS profiles are persisted as AES-256-GCM ciphertext using an Android Keystore-backed key; profile JSON is not stored as plaintext in preferences.
- Profile names are suggested from the first VLESS outbound server address and can be edited before saving. Profiles can be selected, renamed, deleted, and marked as the default.
- libXray Android AAR downloaded during CI from a pinned upstream release and checked against a SHA-256 digest.
- Android `VpnService` TUN integration and socket-protection callbacks.
- Explicit IPv4 and IPv6 default routes and a configured DNS endpoint.
- Separate VLESS + REALITY and IKEv2/IPsec tabs.
- Persisted preferred startup tab.
- IKEv2 tab is currently a UI placeholder; it does not establish an IKEv2 tunnel.
- Security requirements and outstanding test work are tracked in [SECURITY-ROADMAP.md](docs/SECURITY-ROADMAP.md).

## Build

For the one-time Windows release-signing setup and first signed installation, see [INSTRUCTIONS.md](INSTRUCTIONS.md).

### GitHub Actions

1. Open **Actions** in the repository.
2. Run **Build Juni VPN APK**, or use the latest successful push/PR run.
3. Download the `JuniVPN-debug-apk` artifact.
4. Extract the artifact ZIP and install `app-debug.apk` on an Android device.

The current integration branch uses JDK 17, Gradle 9.6.0, Android SDK Platform 37 and Android Gradle Plugin 9.5.3.

### Local build

Requirements:
- JDK 17
- Gradle 9.6.0
- Android SDK Platform 37 and Build Tools 36.0.0

From the repository root, run:

```bash
gradle --no-daemon assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## VLESS + REALITY JSON format

Juni VPN currently accepts a VLESS + REALITY configuration in the Xray JSON format. The example below shows the structure expected by the app. The values are illustrative placeholders and **will not connect to a real server**.

```json
{
  "outbounds": [
    {
      "protocol": "vless",
      "settings": {
        "vnext": [
          {
            "address": "vpn.example.net",
            "port": 443,
            "users": [
              {
                "id": "11111111-2222-4333-8444-555555555555",
                "encryption": "none",
                "flow": "xtls-rprx-vision"
              }
            ]
          }
        ]
      },
      "streamSettings": {
        "network": "tcp",
        "security": "reality",
        "realitySettings": {
          "serverName": "www.example.com",
          "fingerprint": "chrome",
          "publicKey": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
          "shortId": "0123abcd"
        }
      }
    }
  ]
}
```

You can also use the repository file [config.example.json](config.example.json) as a starting point.

### What the fields mean

| Field | Description |
|---|---|
| `outbounds` | Outgoing connection definitions. The example contains one VLESS outbound. |
| `protocol` | Protocol name. For this configuration, use `vless`. |
| `address` | Domain name or IP address of your VPN server. |
| `port` | Port on which the server accepts connections, commonly `443` but use the value supplied by your provider. |
| `id` | Your VLESS user UUID. This is an individual credential. |
| `encryption` | VLESS encryption setting; the usual value is `none`. |
| `flow` | VLESS flow. Use `xtls-rprx-vision` only when it is configured on the server for your user. |
| `network` | Transport network. This example uses `tcp`. |
| `security` | Transport security. This example uses `reality`. |
| `serverName` | REALITY server name (SNI) supplied by the server administrator. |
| `fingerprint` | Client TLS fingerprint. The example uses `chrome`; use the server/provider instructions if they specify another value. |
| `publicKey` | REALITY public key from the server configuration or provider. This is not the server's private key. |
| `shortId` | REALITY short ID allowed by the server. Copy it exactly, including leading zeroes. |

### Where to get the values

Ask your VPN server administrator or provider for a VLESS + REALITY connection link or configuration. The values must match the server configuration. A typical VLESS link contains the server address, port, UUID, flow, SNI, fingerprint, public key and short ID. Do not guess these values: a syntactically correct JSON file cannot connect if its credentials or REALITY parameters do not match the server.

To use the example, replace every illustrative value with the corresponding values from your own configuration. Keep the JSON syntax valid: use double quotes around strings, commas between properties, and do not add comments to the JSON file.

### Security notes

- Never publish a real UUID, private key, subscription URL, password or complete personal connection profile.
- The REALITY `publicKey` is intended to be shared with clients; never put the server's REALITY private key in a client configuration.
- Treat a complete connection configuration as sensitive even if it does not contain a password.
- The sample values use the reserved `example.net` / `example.com` domains and dummy credentials. They are documentation examples, not a public VPN endpoint.

## Configuration and secrets

- Do not commit real VLESS UUIDs, subscription URLs, passwords, private keys or production server details.
- Use `config.example.json` only as a template with illustrative values.
- Do not paste credentials into public issues or CI logs.
- Profile data is encrypted at rest with an Android Keystore AES-GCM key. Clearing app data or uninstalling the app removes the encrypted profiles; loss or invalidation of the Keystore key makes the stored profiles unreadable.
- This is not a production credential vault certification. Device-level compromise and runtime memory exposure remain outside this storage guarantee.

## Security scanning

- Dependabot is configured for Gradle and GitHub Actions dependency updates.
- CodeQL analysis is configured for Kotlin source.
- CI verifies the SHA-256 of the downloaded libXray archive.
- These checks complement, but do not replace, a full runtime dependency/SBOM audit and physical-device leak testing.

See [SECURITY-ROADMAP.md](docs/SECURITY-ROADMAP.md) for the threat model, known limitations and acceptance criteria.
