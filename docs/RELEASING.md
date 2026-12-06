# Publishing Luo Apps updates

The Android client checks the latest **published, non-draft, non-prerelease** GitHub Release.

## One-time signing setup

Create a private Android release keystore. Never commit it to this repository. Add these repository Actions secrets:

- LUO_KEYSTORE_BASE64 — base64-encoded keystore file
- LUO_KEYSTORE_PASSWORD
- LUO_KEY_ALIAS
- LUO_KEY_PASSWORD

Keep a secure offline backup of the keystore. Every future update must use the exact same signing identity or Android will refuse the in-place update.

## Publish a version

1. Update app code and merge it to main.
2. Confirm app/build.gradle.kts uses the intended version scheme.
3. Create and push a version tag, for example v1.0.1.
4. The Publish Luo Apps APK workflow builds a signed release APK and attaches app-release.apk to the GitHub Release.
5. The installed app detects a newer tag and offers Update Luo Apps / No thanks. Installation is always handed to Android's package installer after the user's approval.

The Android versionCode is derived from the first three numeric version segments. Use increasing numeric versions such as 1.0.1, 1.1.0, and 2.0.0.

## Security

The updater checks that the downloaded file is a valid Android package for com.luo.apps, checks the signing certificate against the installed app, and verifies the SHA-256 digest when GitHub provides one. It does not silently install updates.
