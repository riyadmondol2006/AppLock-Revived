<div align="center">
  <img src="fastlane/metadata/android/en-US/images/icon.png" alt="App Lock Revived icon" width="160" />
</div>

<h1 align="center">App Lock Revived</h1>
<p align="center"><b>Open-source Android app locker, rebuilt with Material 3 Expressive</b></p>
<p align="center">A fork of <a href="https://github.com/aload0/AppLock">aload0/AppLock</a> by Pranav Purwar</p>

<p align="center">
  <a href="https://opensource.org/licenses/MIT">
    <img src="https://img.shields.io/badge/License-MIT-blue.svg" alt="License: MIT">
  </a>
  <a href="https://github.com/riyadmondol2006/AppLock-Revived/releases/latest">
    <img src="https://img.shields.io/github/v/release/riyadmondol2006/AppLock-Revived?label=Release" alt="Latest release">
  </a>
  <a href="https://github.com/riyadmondol2006/AppLock-Revived/actions/workflows/android.yml">
    <img src="https://github.com/riyadmondol2006/AppLock-Revived/actions/workflows/android.yml/badge.svg" alt="Android CI">
  </a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+">
</p>

## Screenshots

<table align="center">
  <tr>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="220" alt="Home"/><br/><sub><b>Home</b></sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="220" alt="Lock screen"/><br/><sub><b>Lock screen</b></sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="220" alt="Settings"/><br/><sub><b>Settings</b></sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="220" alt="Create a PIN"/><br/><sub><b>Create a PIN</b></sub></td>
  </tr>
  <tr>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="220" alt="Unlock history"/><br/><sub><b>Unlock history</b></sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="220" alt="About"/><br/><sub><b>About</b></sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.png" width="220" alt="Welcome"/><br/><sub><b>Welcome</b></sub></td>
  </tr>
</table>

---

## About

App Lock Revived is a maintained fork of [AppLock by Pranav Purwar (aload0)](https://github.com/aload0/AppLock).
It locks any app behind a PIN, pattern, password or biometrics. Root isn't needed, and there are no ads and no tracking.
Version 3.0 is a full redesign in Google's Material 3 Expressive style, plus security hardening,
a batch of bug fixes for long-standing upstream issues, and features users kept asking for.

Package name: `dev.riyadm.applock`. It installs alongside the original app.

## Features

**Locking**
- Lock any app with PIN, pattern or alphanumeric password
- Fingerprint / face unlock, with an automatic biometric prompt
- **Face, then fingerprint** (opt-in): the front camera first checks that it's you, with open eyes and one blink, so
  your finger alone opens nothing while you sleep
- **Fingerprint only on trusted Wi-Fi** (opt-in): anywhere else your PIN, pattern or password is needed
- **Lock method per app or per profile:** default, biometric only, PIN/pattern only, or two-step (biometric *and* PIN)
- **Lock profiles:** Home, Work, Guest and custom profiles, each with its own app list and unlock duration, plus a
  "Lock profile" Quick Settings tile
- **Trusted Wi-Fi:** optionally skip the lock on networks you trust. Two-step apps and App Lock itself always lock,
  and everything re-locks the moment you leave the network
- Four detection methods: Accessibility service, Usage stats, Shizuku, or **Root** (Magisk, KernelSU, APatch)
- Unlock duration: re-lock immediately, after a few minutes, or when the screen turns off. Turning the screen off
  always locks every app
- Lock newly installed apps automatically
- "Lock all now" Quick Settings tile, and optionally close locked apps when the screen turns off
- Anti-uninstall protection (device admin) with a safe recovery path, plus "ask before uninstalling any app"
- Profile schedules, network profiles and trusted Bluetooth devices
- Pause protection for a few minutes, with automatic resume
- Trigger exclusions (apps that never trigger a lock, such as keyboards)

**Security**
- Instant lock shield: an opaque cover is drawn before the lock screen, so app content doesn't flash
- Brute-force protection: input is blocked after repeated wrong attempts, and the cooldown doubles each time
- **Intruder selfie** (opt-in): a front-camera photo after wrong attempts, stored only on the device and deleted
  automatically
- Scrambled PIN keypad and invisible pattern options against shoulder-surfing
- Offline recovery code if you forget your PIN, pattern or password
- Protection watchdog: falls back to another detection method and warns you when protection stops
- Starts again by itself within seconds if it is stopped, and stays off Android's "Active apps" list where possible
- Screenshots and screen recording blocked on lock screens (`FLAG_SECURE`)
- Previews of locked apps covered on the Recent apps screen
- Credentials hashed with PBKDF2-HMAC-SHA256, with automatic upgrade of older formats and unit tests for every
  upgrade path
- Unlock history (opt-in) with automatic cleanup after 1, 7 or 30 days

**Design**
- Material 3 Expressive throughout: flexible app bars, segmented lists, button groups, shape morphing, wavy progress
- Fast keypad: digits register on touch, with crisp spring animations and haptics
- Google Sans Flex variable typography
- Spring-based motion, predictive back, haptics (can be turned off)
- Light / dark / system theme, dynamic color, and pure black (AMOLED) mode
- Adaptive launcher icon, including Android 13+ themed icon
- Adjustable pattern size

**Convenience**
- Backup and restore of locked apps, profiles and settings, optionally encrypted with a password
  (AES-256-GCM). Your PIN/pattern/password is never exported
- Automation actions for apps that hold the automation permission (see below)
- In-app update notice when a new release is published on GitHub
- Search, filters (locked / unlocked / system), sorting and multi-select on the app list

**Languages**

English, العربية, বাংলা, Deutsch, Español, Français, हिन्दी, Bahasa Indonesia, Polski, Português (Brasil), Русский,
Türkçe, Tiếng Việt and 简体中文. On Android 13+ you can pick the app language in **System settings → Apps →
App Lock Revived → Language**.

## What's new in 3.5

- **Face, then fingerprint:** a second check in front of the fingerprint. The front camera has to recognise you, see
  both eyes open and see you blink once; only then does the fingerprint count. A sleeping face, a photo or somebody
  else doesn't get that far. If you aren't recognised, for example in the dark or with a mask, your PIN, pattern or
  password still works. Off by default: **Settings → Lock screen & security → Face, then fingerprint**.
  - It runs on the phone alone. No photo is kept, only encrypted numbers that describe your face.
  - It is an extra check and not a bank-grade face scanner: a good video of you or a twin can get past a normal
    camera, but still needs your fingerprint.
  - Apps set to Two-step skip it, because they ask for your fingerprint and your PIN, pattern or password anyway.
  - The download grows from 5 to 16 MB, for the networks that recognise faces and the library that runs them.
- **Fingerprint only on trusted Wi-Fi:** on your saved networks the fingerprint works as usual. Anywhere else apps, and
  App Lock itself, ask for your PIN, pattern or password. It switches by itself when you come home or leave, also while
  a lock screen is up. It works with "Use trusted Wi-Fi" on or off: **Settings → Automation & trusted networks →
  Trusted networks**.

## What's new in 3.4

- **Unlock method per profile** (#13): choose for each lock profile whether its apps, and App Lock itself, open with
  biometrics, only your PIN, pattern or password, or both. For example a Night profile that ignores your fingerprint,
  or one for the train that never asks for the PIN. Profiles can switch on a schedule, and the method switches with
  them. **Lock profiles → ⋮ → How to unlock**.
- **Shizuku notices an opened app sooner** (#12): Android now tells it when an app opens, instead of it checking twice a
  second. In tests it reacted after about 0.15 seconds, before that after 0.3 to 0.5 and at times 0.8 seconds.
- **Changing the phone's clock no longer helps anyone in:**
  - The wait after too many wrong attempts can't be skipped by setting the date (#15).
  - An app whose relock time has passed doesn't open again when the clock is set back (#16).
  - A date, time or time zone set by hand no longer brings the profile of other hours. Schedules go on in real time
    until you unlock App Lock (#17).
  - Setting the date ahead no longer deletes the unlock history and intruder photos.
- **App Lock's own lock covers at once:** it no longer slides in when you reopen App Lock, takes no taps for the page
  below meanwhile, and comes back over any page that would get past it.
- **Apps that come with a keyboard can be locked** (#14): only a keyboard that is switched on is off limits now.
- **Password-protected backups can be restored again** (#12): the password dialog was lost behind App Lock's own lock
  screen.
- **Dialogs no longer remove the lock:** with the Accessibility method, a dialog of another app that opened over a
  locked app (a permission request, for example) took the lock away, and the app could be seen behind it.
- **Usage stats locks the app you are in:** "Lock all now", the end of a pause, leaving a trusted network and a profile
  switch now lock the app on screen right away, not only the next one you open. Touching a locked app's notification
  no longer brings up its lock screen over another app.
- **App Lock's own screens:** rotating the phone or switching dark mode no longer asks for your PIN again, and on
  Android 13 and newer the Recent apps screen no longer shows App Lock's app list or settings.
- **Smaller fixes:**
  - A lock screen now goes away when its app stops being locked by a profile or schedule.
  - Notifications of an app with its own relock time are hidden again as soon as the app locks.
  - A late fingerprint answer can no longer remove another app's lock.
  - With Shizuku or Root, Home on a lock screen could bring the lock screen back while the app faded out.
  - A new recovery code is no longer lost when the screen rotates, or you go back, while it is made.
  - Setup keeps the chosen detection method after a rotation.
  - Choosing Root and granting it now selects it.
  - "Reset using device password" on Android 8–10 no longer starts over.
  - No crash on phones without a Usage access or device admin screen.

## What's new in 3.3.2

- **Locked apps stay hidden in Recents on Android 13 and with other home apps:** their content could still be read on
  the Recent apps screen on phones whose launcher doesn't name its cards, such as Motorola phones with Android 13, or
  when another home app was installed (#11). This needs the accessibility service, as before.
- **Nothing shows on the way out:** when you leave a locked app without unlocking it, its lock screen now stays until
  the app is really gone, or until its preview in Recents is covered.
- **Lock could be missing after a swipe:** with the Accessibility method, a swipe up from the lock screen that ended
  back in the app could leave it open without a lock.
- **Lock left on the home screen:** pressing Home while the fingerprint prompt was showing could leave the lock screen
  standing there.

## What's new in 3.3.1

- **Can't be switched off from quick settings any more:** Android 13 and newer list running apps under "Active apps"
  with a Stop button, and stopping App Lock there left every app open.
  - With **Root** or **Shizuku** it is no longer listed and needs no permanent notification. Android now ranks it even
    higher than before, so it is less likely to be closed.
  - With **Usage stats**, turn on **Settings → Backend & advanced → Stay off the list** (uses notification access), or
    keep the accessibility service on. Anti-uninstall also removes the Stop button.
- **Comes back by itself:** if App Lock is stopped or closed anyway, it starts again within about 5 seconds and locks
  the app that is open. This needs battery optimization to be off for App Lock, which setup asks for. A force stop from
  App info still lasts.

## What's new in 3.3

- **Root detection method:** on a rooted phone, App Lock can detect apps directly, without the accessibility service
  or Shizuku. The lock screen comes up before the app has drawn anything. While it is selected, root also does what
  needed Shizuku before: force-stopping locked apps and blocking uninstalls. Pick it under **Settings → Backend &
  advanced**. Magisk asks you; in KernelSU and APatch, allow App Lock Revived in the Superuser list first. If root
  goes away, another allowed method takes over until it is back.
- **Changed settings are always applied:** since 3.1.1, turning protection off or on, pausing it or switching the
  detection method could be ignored by the running lock service until the app was restarted.
- **Shizuku method fixed:** it didn't lock anything on Android 12 and some versions of 13, and an unlocked app could
  stay unlocked after you left it.
- **No gap if the lock screen doesn't open:** when Android refuses to open it, it is opened again after half a second
  (Root and Shizuku).

## What's new in 3.2.1

- **Locked apps are hidden in Recents:** their previews on the Recent apps screen are covered until you unlock them
  (#9). On by default; needs the accessibility service. Android lets an app blank only its own preview, so a cover is
  drawn over the cards, and a preview can still show for a moment while Recents opens.
- **Crash fixed:** with Usage stats or Shizuku selected and the accessibility service on, the app could crash while
  starting.

## What's new in 3.2

- **Recovery code for a forgotten PIN, pattern or password:** a 16-character code is shown once when you set up
  your lock. "Forgot PIN?" on App Lock's own lock screen lets you set a new one; wrong codes count as failed
  attempts, and the code is never included in backups.
- **Protection watchdog:** if the chosen detection method stops (for example Shizuku dies or the accessibility
  service is turned off), another available method takes over and you get a notification. If nothing can lock,
  "Protection is off" tells you right away.
- **Pause protection for a while:** pause for 5, 15, 30 or 60 minutes from the status card, with a "Resume now"
  notification. Protection always comes back on by itself, and a reboot ends the pause.
- **Ask before uninstalling any app:** the uninstall confirmation for any app shows the lock screen first, without
  Shizuku (Accessibility method).
- **Profile schedules:** switch lock profiles by day and time, alongside network profiles.
- **Trusted Bluetooth devices:** relax locking while a paired watch, car or headset is connected over an encrypted
  link. App Lock itself and two-step apps still always lock.
- **Invisible pattern:** hide the pattern path on lock screens.

## What's new in 3.1.2 and 3.1.3

- **Settings in categories** instead of one long page.
- **Network profiles:** switch lock profile by Wi-Fi network, with a default for all other networks.
- **Hide notifications of locked apps,** with sound and pop-up kept and per-app modes.
- **Lock system components:** the system photo/file picker and the quick-settings toggles.
- **Per-app relock rules,** and the relock countdown now starts when you leave an app, not when you unlock it.
- **Gemini locks properly** (it runs inside the Google app), and system apps such as Package installer can be locked.
- **Anti-uninstall can be turned off from the app,** which also removes the device admin.
- **Reliable haptics** through the system vibrator.

## What's new in 3.1.1

- **Update notice that actually shows up:**
  - The app checks for new releases every time it comes to the front, at most once an hour.
  - A background check runs about twice a day and posts a notification.
- **Lower battery use:**
  - Usage-stats and Shizuku polling stop entirely while the screen is off, protection is off, or nothing is locked.
  - The accessibility service handles each event with in-memory checks only.
  - Lock screens and onboarding no longer redraw while idle, and the lock screen no longer keeps the display on.
- **Automatic versioning:** every release is now versioned automatically by CI.

## What's new in 3.1

- **Per-app lock methods and lock profiles:** upstream issue #221.
- **Trusted Wi-Fi and automation:** #243.
- **Intruder selfie:** #229.
- **Unlock history retention:** #214.
- **Pattern size:** #212.
- **Close locked apps on screen off:** #218.
- **Faster keypad:** digits now register on touch instead of on release.
- **Lock shield:** an opaque cover appears before the lock screen draws.
- **Encrypted backups.**
- **13 languages and a per-app language picker.**
- **Credential fix:** old passwords containing `:` were rejected after updating (#215).
- **Backup privacy:** Android's phone-to-phone transfer no longer copies credentials or history.
- **Release checks:** CI runs the unit tests, and every release ships with a SHA-256 checksum.

## What's new in 3.0

- **New UI:** every screen rebuilt with Material 3 Expressive (Compose Material3 1.5).
- **Bypass fixes from upstream issues:**
  - Cancelling the biometric prompt left apps unlocked (#228, #245, #220, #138)
  - Back + close revealed the app (#233)
  - Rapid recents switching (#190)
  - Multi-window and floating windows (#108, #61)
  - Notification-triggered locks (#150, #163)
  - Locked apps briefly visible when returning from recents
- **Reliability fixes:**
  - Crashes that disabled the accessibility service after reboot (#227, #250)
  - Service silently stopping (#178, #194)
  - Overlay re-triggering (#80)
  - Shizuku crashes (#184)
  - Prevent-uninstall lockout (#213)
  - Old passwords not accepted after updating (#215)
- **Security hardening:** PBKDF2 hashing, hashed patterns, brute-force lockout, `FLAG_SECURE`. Android
  auto-backup is disabled so credential hashes never leave the device.
- **Platform and tooling:** Android SDK 37.2, AGP 9.4, Gradle 9.8, Kotlin 2.4, Compose 1.13.

## Download

Get the latest signed APK from [GitHub Releases](https://github.com/riyadmondol2006/AppLock-Revived/releases/latest).
The app checks for new releases on its own and offers the update in a dialog. You can turn this off in
**Settings → Updates**.

> [!NOTE]
> Android 13+ blocks Accessibility for sideloaded apps by default. If the toggle is greyed out, open
> **App info → ⋮ → Allow restricted settings**, then enable the service. The app walks you through this
> during setup.

> [!CAUTION]
> Google Play Protect may warn about apps that use the overlay permission. App Lock Revived needs it to draw the
> lock screen. You can review the source code here.

## Privacy

- Everything stays on your device. There are no analytics, ads, trackers or accounts.
- The only network request is the optional update check, which reads the public
  [GitHub releases API](https://api.github.com/repos/riyadmondol2006/AppLock-Revived/releases/latest). Nothing about
  you or your apps is sent. Disable it in **Settings → Updates** and the app never goes online.
- Backups contain locked apps, profiles and settings only, never your PIN, pattern or password. Protect them with a
  password to encrypt the file.
- The face check looks at the camera only while its screen is up, on the phone itself. It keeps no pictures, only
  numbers that describe your face, encrypted with a key that can't leave the phone and never part of a backup. Delete
  them any time in **Settings → Lock screen & security**.
- Intruder photos and unlock history never leave the device, are excluded from Android backup and transfer, and are
  deleted automatically.

## Automation

Turn on **Settings → Automation → Allow automation apps**. Apps that hold the
`dev.riyadm.applock.permission.AUTOMATION` permission can then send these explicit broadcasts to `dev.riyadm.applock`:

| Action | Effect |
|---|---|
| `dev.riyadm.applock.action.LOCK_ALL_NOW` | Re-lock every app immediately |
| `dev.riyadm.applock.action.ENABLE_PROTECTION` | Turn protection on |
| `dev.riyadm.applock.action.DISABLE_PROTECTION` | Turn protection off. Only works if you also enable "Allow automation to turn protection off" |

The permission is a *dangerous* permission, so you have to grant it to the automation app yourself. Broadcasts
must target the package, for example with `-p dev.riyadm.applock`.

## Permissions

| Permission | Why |
|---|---|
| Accessibility / Usage access / Shizuku / root | Detect when a locked app opens (you pick one) |
| Display over other apps | Draw the lock screen |
| Notifications, ignore battery optimization | Keep protection running reliably |
| Camera *(optional)* | Intruder selfie and the face check, only if you turn them on |
| Precise + background location *(optional)* | Trusted Wi-Fi, because Android only reveals the Wi-Fi name with it |
| Internet | Update check only. Turn it off in Settings |

## Building

Requirements: JDK 21 and the Android SDK with platform 37.2.

```bash
git clone https://github.com/riyadmondol2006/AppLock-Revived.git
cd AppLock-Revived
./gradlew assembleDebug        # app/build/outputs/apk/debug
./gradlew assembleRelease      # signed with the debug key unless a release key is configured
```

To sign release builds locally, create an untracked `keystore.properties` in the project root:

```properties
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## Continuous integration and releases

[`.github/workflows/android.yml`](.github/workflows/android.yml) runs the unit tests and builds every push and
pull request. **Versions are bumped automatically:** on every push to `master`, CI takes the latest release tag,
raises the patch number (`v3.1.1` → `v3.1.2`), builds a **signed release APK** with that version and publishes it
as a GitHub Release with its SHA-256 checksum, so installed apps show the update popup.

| Put this in the commit message | Result |
|---|---|
| *(nothing)* | patch release, e.g. 3.1.1 → 3.1.2 |
| `[minor]` | 3.1.1 → 3.2.0 |
| `[major]` | 3.1.1 → 4.0.0 |
| `[skip release]` | build and test only, nothing published |

You can also start a release by hand from the Actions tab (**Run workflow** → choose the bump). `versionCode` is
`major × 10000 + minor × 100 + patch`, so it always increases. Release notes come from
`fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` when that file exists, otherwise they're generated
from the commit messages. Verify a download with `sha256sum -c AppLock-Revived-v<version>.apk.sha256`.

Add these repository secrets (**Settings → Secrets and variables → Actions**):

| Secret | Value |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | Your keystore, base64-encoded: `base64 -w0 release.jks` |
| `SIGNING_KEYSTORE_PASSWORD` | Keystore password |
| `SIGNING_KEY_ALIAS` | Key alias |
| `SIGNING_KEY_PASSWORD` | Key password |

To ship an update, bump `versionCode` and `versionName`, add a changelog file, and push to `master`.

## Use cases

- Shared devices and kids using your phone
- Parental controls
- Protecting work, banking, gallery and chat apps
- General privacy

## Credits

- Original app: [AppLock](https://github.com/aload0/AppLock) by **Pranav Purwar (aload0)** and contributors
- Revived and maintained by **[Riyad M](https://github.com/riyadmondol2006)**
- [Shizuku](https://github.com/RikkaApps/Shizuku), [HiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass)
- [Google Sans Flex](https://github.com/googlefonts/googlesans-flex), licensed under the SIL Open Font License 1.1 ([art/GoogleSansFlex-OFL.txt](art/GoogleSansFlex-OFL.txt))
- Face check: networks from [MediaPipe](https://ai.google.dev/edge/mediapipe/solutions/vision/face_landmarker) (Apache 2.0)
  and [MobileFaceNet](https://github.com/syaringan357/Android-MobileFaceNet-MTCNN-FaceAntiSpoofing) (MIT), run by
  [LiteRT](https://github.com/google-ai-edge/LiteRT) (Apache 2.0). Notices: [NOTICE.txt](app/src/main/assets/face/NOTICE.txt)

Found a bug or have an idea? [Open an issue](https://github.com/riyadmondol2006/AppLock-Revived/issues).

## License

MIT. See [LICENSE](LICENSE). Original work © 2023-2025 Pranav Purwar; modifications © 2026 Riyad M.
