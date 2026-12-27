# Releasing ADieu

## 1. One stable signing key
Android only installs an update over an existing app when both are signed with the same key, and Google's developer registration is tied to that key. GitHub's runners create a new debug key every build, so builds from them can't update each other.

1. Run `scripts/make-keystore.sh` (needs a JDK for `keytool`).
2. **Back up the `.jks` file and its password.** Losing them means every user must uninstall before updating. Never commit it (`.gitignore` already excludes `*.jks`).
3. In your GitHub repository add the four secrets the script prints: `ADIEU_KEYSTORE_BASE64`, `ADIEU_KEYSTORE_PASSWORD`, `ADIEU_KEY_ALIAS`, `ADIEU_KEY_PASSWORD`.
4. Push. The workflow builds a signed release APK and uploads it as the `ADieu-apk` artifact. Without the secrets it still builds, with a warning, using a throwaway key.

Local signed build: export the `ADIEU_KEYSTORE_FILE`, `ADIEU_KEYSTORE_PASSWORD`, `ADIEU_KEY_ALIAS`, `ADIEU_KEY_PASSWORD` variables, then run `./gradlew assembleRelease`.

## 2. Developer verification
Google is requiring apps on certified Android devices to come from registered developers: enforced since 30 Sep 2026 in Brazil, Indonesia, Singapore and Thailand, and planned for everywhere in 2027. For friends and testers there is a free **limited distribution** account (email only, up to 20 devices). Register in the Android Developer Console with:
- package name `com.gameadshield`
- the SHA-256 fingerprint of your release key (printed by `make-keystore.sh`)

Check Google's current instructions, since the programme is still rolling out:
https://developer.android.com/developer-verification

## 3. Where to publish
- **Direct APK (GitHub Releases):** works, with the prompts in docs/INSTALL.md.
- **Google Play:** probably not an option. Google's policies have restricted VPN apps from interfering with other apps' ads. Read the current policy before investing in it; I have not verified the exact wording.
- **F-Droid / IzzyOnDroid:** accept open-source apps and are installer-based, which also avoids the restricted-settings step for users. Worth a look if the repo is public under a free licence.
