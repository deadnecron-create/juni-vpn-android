# Juni VPN — Android

Juni VPN is an Android VPN client under active development. The current source integrates the pinned XTLS/libXray runtime with Android `VpnService` for an initial VLESS + REALITY path. The app also contains an IKEv2/IPsec tab, but **IKEv2 connection support is not implemented yet**.

> **Development status:** a successful CI build proves that the APK compiles. It does not prove that traffic is correctly tunneled, that DNS/IPv6 cannot leak, or that the app is safe for daily use. The current runtime has not yet passed end-to-end testing on a physical device.

## Current implementation

- Android application written in Kotlin.
- VLESS + REALITY configuration input and structural validation.
- libXray Android AAR downloaded during CI from a pinned upstream release and checked against a SHA-256 digest.
- Android `VpnService` TUN integration and socket-protection callbacks.
- Explicit IPv4 and IPv6 default routes and a configured DNS endpoint.
- Separate VLESS + REALITY and IKEv2/IPsec tabs.
- Persisted preferred startup tab.
- IKEv2 tab is currently a UI placeholder; it does not establish an IKEv2 tunnel.
- Security requirements and outstanding test work are tracked in [SECURITY-ROADMAP.md](docs/SECURITY-ROADMAP.md).

## Build

### GitHub Actions

1. Open **Actions** in the repository.
2. Run **Build Juni VPN APK**, or use the latest successful push/PR run.
3. Download the `JuniVPN-debug-apk` artifact.
4. Extract the artifact ZIP and install `app-debug.apk` on an Android device.

The CI build uses JDK 17, Gradle 8.13, Android SDK Platform 35 and Android Gradle Plugin 8.13.2.

### Local build

Requirements:
- JDK 17
- Gradle 8.13
- Android SDK Platform 35 and Build Tools 35.0.0

From the repository root, run:

```bash
gradle --no-daemon assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Configuration and secrets

- Do not commit real VLESS UUIDs, subscription URLs, passwords, private keys or production server details.
- Use `config.example.json` only as a template with placeholders.
- Do not paste credentials into public issues or CI logs.
- The current app does not yet provide encrypted profile persistence; avoid treating it as a production credential vault.

## Security scanning

- Dependabot is configured for Gradle and GitHub Actions dependency updates.
- CodeQL analysis is configured for Kotlin source.
- CI verifies the SHA-256 of the downloaded libXray archive.
- These checks complement, but do not replace, a full runtime dependency/SBOM audit and physical-device leak testing.

See [SECURITY-ROADMAP.md](docs/SECURITY-ROADMAP.md) for the threat model, known limitations and acceptance criteria.
