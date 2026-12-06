# Releasing Glance

Android releases use the single gated flow: `.github/workflows/release-gate.yml` validates a pushed `vX.Y.Z` tag and invokes `.github/workflows/release-android.yml`. CI requires the tag to be reachable from `main`, checks it against the manifest, creates a draft, builds and signs `Glance.apk` with JDK 17 and Android SDK build-tools 34 / platform 34, then verifies the uploaded APK before publishing the release. The version comes from the tag; the package ID remains `io.glance.tv`.

## Required repository Actions secrets

Configure these under **Settings → Secrets and variables → Actions**. The keystore must be the same key used for every update so an installed version can be upgraded in place.

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded release `.keystore` file |
| `ANDROID_KEY_ALIAS` | Alias of the signing key |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_PASSWORD` | Key password |

Create the base64 value locally without line wraps: `base64 -i release.keystore | tr -d '\n'` on macOS. Never commit the keystore or passwords.

## Make and publish a release

On a clean checkout, run `scripts/release.sh [patch|minor|major|X.Y.Z]`. It increments `versionCode`, updates `versionName`, commits the change, and creates a local annotated `vX.Y.Z` tag. It prints the push command but does not push. Review the commit and tag, then run the printed `git push origin HEAD:main vX.Y.Z` command. The tag push starts CI; after the release is published, install it on your TVs with `scripts/install-tvs.sh 192.168.1.7 192.168.1.9`.

Never move an already published tag. Make a new version for fixes.

## Installing on multiple TVs

`scripts/install-tvs.sh [IP ...]` builds `Glance.apk` if no `--apk FILE` is provided, connects to the listed TVs, and installs the APK concurrently. With no IP arguments, it reads one address per line from `scripts/tvs.txt`; if that file is absent or empty, it tries `adb mdns services`. `--ips-file FILE` selects another list. Use repeatable `--uninstall PACKAGE` options to uninstall legacy packages before installing. Google TV, Android TV and Fire TV use ADB installation.

## Local builds and signing

`./build.sh` remains the local build path and creates a local `glance.keystore` on first use when none is supplied. To sign with a provided key, set `ANDROID_KEYSTORE_FILE`, `ANDROID_KEY_ALIAS`, `ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_PASSWORD`; the existing `GLANCE_*` environment names remain supported. Keep your signing key private and backed up.

The LG `.ipk` and Samsung `.wgt` have separate release procedures (see `CLAUDE.md`).
