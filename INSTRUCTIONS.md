# Release signing setup (Windows)

This guide configures the permanent signing key for Juni VPN. Perform these steps on your own Windows PC. **Never send the keystore file or any password to ChatGPT, commit them to Git, or upload them as ordinary repository files.**

The signing key is the long-term identity of the Android app. Keep at least two secure backups of the final `juni-release.p12` file and retain its password. If the key is lost, future APKs cannot update installations signed with it.

## 1. Create the keystore

Open PowerShell.

Check whether Java's `keytool` is available:

```powershell
keytool -help
```

If PowerShell says the command was not found, install a JDK (JDK 17 is suitable) or use the `keytool.exe` bundled with Android Studio. For example, Microsoft Build of OpenJDK 17 is available from [Microsoft's OpenJDK download page](https://learn.microsoft.com/java/openjdk/download). Android Studio's usual bundled location is:

```powershell
& "$env:LOCALAPPDATA\Programs\Android Studio\jbr\bin\keytool.exe" -help
```

The Android Studio path can differ if you installed it elsewhere.

Create an initial keystore in your Windows user folder:

```powershell
keytool -genkeypair -v `
  -keystore "$HOME\juni-release.jks" `
  -storetype JKS `
  -keyalg RSA `
  -keysize 4096 `
  -validity 10000 `
  -alias juni-release
```

If you are using the full path to Android Studio's `keytool.exe`, replace `keytool` at the beginning with that full path.

- Choose a strong keystore password when prompted.
- Choose a key password when prompted. It may be the same as the keystore password; record the password(s).
- The identity/name prompts are certificate metadata; do not enter any actual password there.
- For the two-letter country code, use the appropriate ISO country code (for example, `RU`).

Verify that the key exists:

```powershell
keytool -list -v -keystore "$HOME\juni-release.jks" -alias juni-release
```

The command should display an entry for alias `juni-release`. It will prompt for the keystore password.

## 2. Convert the keystore to PKCS12

The JKS format works, but PKCS12 is the more widely supported standard format. Convert the keystore before configuring GitHub Actions:

```powershell
keytool -importkeystore `
  -srckeystore "$HOME\juni-release.jks" `
  -srcstoretype JKS `
  -destkeystore "$HOME\juni-release.p12" `
  -deststoretype PKCS12 `
  -srcalias juni-release `
  -destalias juni-release
```

When prompted, enter the source keystore password, then choose a password for the new PKCS12 keystore. PKCS12 commonly uses the same password for the keystore and private key; use and record that password for both GitHub secrets `JUNI_RELEASE_STORE_PASSWORD` and `JUNI_RELEASE_KEY_PASSWORD`. If prompted for the source key password, enter the key password chosen in step 1.

Verify the converted file:

```powershell
keytool -list -v -storetype PKCS12 -keystore "$HOME\juni-release.p12" -alias juni-release
```

Confirm that alias `juni-release` is present. Keep the original JKS file until the PKCS12 file has been verified and backed up. Then make at least two secure backups of `$HOME\juni-release.p12` (for example, an encrypted backup drive and a reputable encrypted password/backup vault). Do not put it in a cloud folder unless that storage is appropriately encrypted and protected.

## 3. Convert the keystore to Base64

Run this in PowerShell:

```powershell
[Convert]::ToBase64String(
    [IO.File]::ReadAllBytes("$HOME\juni-release.p12")
) | Set-Clipboard
```

This copies the Base64 representation to the clipboard. It is still a sensitive copy of the signing key. Paste it only into the GitHub secret in the next step, then clear the clipboard.

## 4. Add four GitHub Actions secrets

Open the repository's [Actions secrets settings](https://github.com/deadnecron-create/juni-vpn-android/settings/secrets/actions).

Choose **New repository secret** and create these four secrets (names must match exactly):

| Secret name | Value |
|---|---|
| `JUNI_RELEASE_KEYSTORE_BASE64` | Paste the Base64 text copied in step 3 |
| `JUNI_RELEASE_STORE_PASSWORD` | PKCS12 keystore password |
| `JUNI_RELEASE_KEY_ALIAS` | `juni-release` |
| `JUNI_RELEASE_KEY_PASSWORD` | Private-key password (normally the same as the PKCS12 keystore password) |

Save each secret. GitHub will not show the stored value afterwards. Do not put passwords in workflow files, commits, issues, or chat messages.

After saving, clear the clipboard:

```powershell
Set-Clipboard -Value ""
```

## 5. Build the first signed APK

After the `Build signed release APK` workflow is available on `main`:

1. Open [GitHub Actions](https://github.com/deadnecron-create/juni-vpn-android/actions).
2. Select **Build signed release APK**.
3. Choose **Run workflow**, with branch `main`.
4. Enter:
   - `version_code`: `6`
   - `version_name`: `0.6.0`
5. Start the workflow and wait for it to finish successfully.
6. Download the `JuniVPN-release-apk` artifact ZIP and extract `app-release.apk`.

The workflow checks that the APK signature verifies before uploading the artifact. If the workflow fails, inspect the failed step; do not share passwords or the keystore.

## 6. Install the first signed build

**The first permanent-signature APK cannot update the current CI debug-signed installation.** Android will reject the update because the signing certificates differ.

Before uninstalling the current Juni VPN debug app:

- Copy any VLESS profile JSON you want to keep to a secure location. The current app does not have a profile export feature; uninstalling the app deletes its local encrypted profiles and Android Keystore key.
- Treat the copied JSON as a password: it contains connection credentials. Do not send it to chat or store it unencrypted in a shared folder.

Then:

1. Uninstall the current debug build from the phone.
2. Install `app-release.apk`.
3. Open Juni VPN and import/save the profile JSON again.
4. Confirm the app starts and the profile remains after closing and reopening the app.

From this point onward, every release must use **the exact same PKCS12 keystore and key alias** and a strictly higher `version_code`. Do not regenerate the key for routine releases. Android can then install later signed APKs as updates without uninstalling the app.

## 7. Future release versioning

For every subsequent signed release, increase the integer `version_code` (for example, 7, 8, 9...) and set an appropriate human-readable `version_name` (for example, `0.7.0`, `0.8.0`). Never reuse a lower or equal version code for an update.

## Security checklist

- [ ] Keystore created locally and alias verified.
- [ ] Converted PKCS12 keystore verified.
- [ ] Two secure backups of the final PKCS12 keystore stored separately.
- [ ] Store and key passwords safely recorded.
- [ ] Four repository Actions secrets added.
- [ ] Clipboard cleared after adding secrets.
- [ ] First signed Release workflow succeeded and APK signature verified.
- [ ] Needed profile JSON backed up securely before uninstalling debug build.
- [ ] Signed APK installed and profile restored.
- [ ] Future releases retain the same key and increase `version_code`.
