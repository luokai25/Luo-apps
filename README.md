# Luo Apps

Luo Apps is a modular Android app hub by Luo's Creations.

## First release
- Luo Gallery
- Luo Editor
- Luo Camera
- Luo Music
- Luo Settings

## Experience
A cinematic startup animation assembles app symbols into a compact circular launcher. The interface uses a dark, silver Liquid Glass visual language with touch-friendly navigation.

## Updates
The app checks the GitHub Releases endpoint for a newer signed APK. It only downloads after explicit user approval and hands installation to Android's package installer. Users can always choose No thanks.

## Build
Open this repository in Android Studio with JDK 17 and Android SDK installed, then run the app configuration.

- Application ID: com.luo.apps
- Minimum Android: API 26
- Target Android: API 35

The release APK must be signed with the same signing key for in-place updates to work.


## The Luo Apps collection

Luo Apps brings five purpose-built experiences together in one Android app:

- **Luo Gallery** — device media library, photo/video filters, full-screen previews, video playback and shared media handoff.
- **Luo Editor** — image looks, light/color controls, rotation, aspect-ratio crop presets, undo/redo and high-quality export.
- **Luo Camera** — native CameraX photo and video capture, tap-to-focus, flash/torch, zoom, exposure, timer and composition grid.
- **Luo Music** — in-app local audio playback with seek, pause/resume and skip controls.
- **Luo Settings** — app information and consent-based update controls.

Opening an app enters its own full-screen workspace. A shared app dock connects the collection; the launcher is only the entry point, not the app experience.

## Automatic GitHub Releases

Every push to `main` starts the **Build and Publish Luo Apps Release** workflow. It builds a release APK signed with the persistent Luo Apps upload key, then publishes a versioned APK and SHA-256 checksum to GitHub Releases. Release versions are generated automatically as `1.0.<GitHub workflow run number>`. Pull requests run a separate debug build and do not publish releases.

### One-time signing setup

Android requires every update of the installed app to be signed by the same certificate. Keep the release keystore backed up securely and never regenerate it for later builds.

Create the keystore once on a trusted computer with JDK 17:

```bash
keytool -genkeypair -v -keystore luo-release.jks -keyalg RSA -keysize 4096 -validity 10000 -alias luo-release
```

Add these four values under **GitHub repository → Settings → Secrets and variables → Actions → New repository secret**:

| Secret name | Value |
|---|---|
| `LUO_KEYSTORE_BASE64` | Base64 encoding of the complete `luo-release.jks` file |
| `LUO_KEYSTORE_PASSWORD` | Keystore password chosen when creating it |
| `LUO_KEY_ALIAS` | `luo-release` (or the alias you chose) |
| `LUO_KEY_PASSWORD` | Password for that key |

On Windows PowerShell, copy the Base64 value without printing it to the terminal:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes(".\luo-release.jks")) | Set-Clipboard
```

Paste that clipboard value directly into the `LUO_KEYSTORE_BASE64` secret. Do not commit or share the keystore or its passwords. Back up the keystore offline: losing it prevents signing compatible updates for this app ID.

**Important:** the automatic release workflow intentionally fails rather than publishing an unsigned or inconsistently signed APK until all four secrets exist. The existing debug APK is for testing only and is not a substitute for the permanent release signing key. Because earlier debug builds use a different signing certificate, uninstall any previously installed debug build before installing the first signed GitHub Release. After that first signed install, future releases will update in place.
