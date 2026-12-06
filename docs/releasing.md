# Releasing Free My TV

Android releases are built from pushed `vX.Y.Z` tags by `.github/workflows/release.yml`. The workflow sets APK `versionName` from the tag, builds with JDK 17 and Android SDK build-tools 34 / platform 34, signs the APK, and attaches `FreeMyTV.apk` to a GitHub Release with automatically generated release notes. It does not alter the package ID `io.freemytv`.

## Required repository Actions secrets

Configure these under **Settings → Secrets and variables → Actions**. The keystore must be the same key used for every update so an installed version can be upgraded in place.

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded release `.keystore` file |
| `ANDROID_KEY_ALIAS` | Alias of the signing key |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_PASSWORD` | Key password |

To create the base64 value locally: `base64 < release.keystore` (macOS also accepts `base64 -i release.keystore`). Never commit the keystore or passwords.

## Make and publish a release

On a clean checkout, run `scripts/release.sh [patch|minor|major|X.Y.Z]`. It increments `versionCode`, updates `versionName`, commits the change, and creates a local annotated `vX.Y.Z` tag. It prints the push command but does not push. Review the commit/tag and workflow changes, then run the printed `git push origin HEAD:main vX.Y.Z` command when ready. The tag push starts the release workflow.

Never move an already published tag. Make a new version for fixes.

## Installing on multiple TVs

`scripts/install-tvs.sh [IP ...]` builds `FreeMyTV.apk` if no `--apk FILE` is provided, connects to the listed TVs, and installs the APK concurrently. With no IP arguments, it reads one address per line from `scripts/tvs.txt`; if that file is absent or empty, it tries `adb mdns services`. `--ips-file FILE` selects another list. Use repeatable `--uninstall PACKAGE` options to uninstall legacy packages before installing. Google TV, Android TV and Fire TV use ADB installation.

## Local builds and signing

`./build.sh` remains the local build path and creates a local `freemytv.keystore` on first use when none is supplied. To sign with a provided key, set `ANDROID_KEYSTORE_FILE`, `ANDROID_KEY_ALIAS`, `ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_PASSWORD`; the existing `FREEMYTVO_*` environment names remain supported. Keep your signing key private and backed up.

The LG `.ipk` and Samsung `.wgt` have separate release procedures (see `CLAUDE.md`).
