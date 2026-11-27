# Android Remote

View and control one Android device from another, like scrcpy but phone-to-phone. It's one APK: install it on both devices, and each one can **share** its own screen or **control** another.

- Live H.264 screen streaming (hardware encode and decode, about 50–150 ms on Wi-Fi)
- Touch control: tap, long-press, swipe, scroll, pinch and other multi-touch gestures, long-press-and-drag
- Back / Home / Recents buttons, plus notifications, quick settings, volume, wake, lock, power menu and screenshot
- Typing into the focused text field on the remote device, from the soft keyboard or a hardware keyboard
- Finds nearby devices automatically (mDNS), or you can add any address by hand (VPN, port forward)
- Encrypted and password-protected: AES-256-GCM, with keys derived from the password through PBKDF2
- Follows the remote device's rotation, and lets one device be viewed by several controllers at once
- No root, no ADB, no PC needed. Android 8.0+ (API 26)

## Install

Get the APK from the **Build APK** GitHub Actions run (artifact `AndroidRemote-apk`), or build it yourself (see below). Install it on every device involved and allow "install unknown apps" when Android asks.

## Set up the device to be controlled (host)

1. Open **Android Remote** → **Share this device**.
2. Note the **password** (tap **New** or **Edit** to change it).
3. Tap **Allow remote control** and turn on **Android Remote control** under Accessibility.
   On Android 13+, if it is greyed out ("restricted setting"): *Settings → Apps → Android Remote → ⋮ → Allow restricted settings*, then try again.
   Without this, controllers can only watch.
4. Tap **Start sharing** and accept the screen-capture prompt. On Android 14+, choose **share entire screen**.

A notification stays up while sharing, and it has a **Stop** button.

### Unattended mode (no prompt, starts by itself)

Android normally asks for approval every time screen capture starts. You can approve it permanently **once**, over ADB:

1. On the host, turn on *Developer options → USB debugging* and connect it to a PC with [platform-tools](https://developer.android.com/tools/releases/platform-tools).
2. Run this (the app's **Copy ADB command** button copies it):
   ```
   adb shell appops set com.androidremote PROJECT_MEDIA allow
   ```
   The grant survives reboots. You can turn USB debugging off afterwards.
   No PC? On Android 11+ you can do it from another phone with an ADB app over *Wireless debugging*.
3. In the app, make sure **Allow remote control** is on. The accessibility service is also what lets the app start sharing in the background.
4. Tap **Battery settings** and let the app run unrestricted.
5. Tick **Share automatically, without anyone at this device**.

From then on, sharing starts at boot, restarts within about 30 seconds if it stops, and never shows a prompt. Stopping it yourself (notification **Stop** or the app's button) pauses it until you start it again or reboot.

- A phone locked with a PIN, pattern or password must be **unlocked once after each reboot**. Android keeps apps' storage encrypted until then. After that, it works with the screen locked: wake it with **⋮ → Wake screen** and enter the PIN by tapping the remote keypad.
- The ADB grant is an AOSP mechanism that works on Android 8–13. It is expected, but not yet confirmed, to work on 14+ and on every manufacturer's Android version. The app shows a ✓ when the grant is active.

## Control it (controller)

1. Open **Android Remote** on the other device.
2. The host appears under **Nearby** when both are on the same network. Tap it and enter the password.
   Otherwise use **Add by address** with the IP and port shown on the host (default `27183`).
3. Use the remote screen directly. The bottom bar has **Back, Home, Recents, Keyboard and ⋮ (more)**.
   Your device's Back button is sent to the remote. To leave, use **⋮ → Disconnect**.

Saved devices reconnect with one tap. Long-press one to edit or delete it.

### Over the internet

Put both devices on the same VPN (Tailscale, ZeroTier or WireGuard all work well) and add the host by its VPN address. You can forward TCP port 27183 on your router instead, but a VPN is safer.

## Limitations (Android platform rules)

- Without the one-time ADB grant (see *Unattended mode*), the screen-capture prompt must be accepted on the host each time sharing starts.
- Gestures are replayed when the finger lifts, so a long drag shows up on the host as soon as you release. Taps and swipes feel immediate.
- Apps that block screenshots (banking, DRM video) show as black.
- If the host's screen turns off, the stream is black. Use **⋮ → Wake screen**. If the host has a secure lock screen, it has to be unlocked to be controlled.
- No audio forwarding yet.

## Security

- Every connection needs the host's password. Both sides prove they know it without sending it, and then all traffic is encrypted and authenticated (AES-256-GCM, a separate key per direction and session).
- Wrong passwords are slowed down. Use the generated 10-character password, or something at least that strong, if the host can be reached from the internet.
- Saved passwords are stored in the controller's private app storage.
- APKs are signed with `app/androidremote-shared.keystore`. That key is **public on purpose**, so that builds from anywhere can update each other. If you distribute the app, sign it with your own key.

## Build

Requires JDK 17+ and the Android SDK (platform 35).

```sh
./gradlew testDebugUnitTest assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

## How it works

| Host (shared device) | Controller |
|---|---|
| `MediaProjection` → `VirtualDisplay` → `MediaCodec` H.264 encoder | `MediaCodec` decoder → `SurfaceView` |
| `StreamServer` (TCP, mDNS advertised) | `RemoteConnection`, `Discovery` (NSD) |
| `RemoteInputService` (AccessibilityService) injects gestures via `dispatchGesture`, keys and text via node actions | `GestureRecorder` records normalised multi-touch strokes |

Protocol details are in `net/Protocol.kt` and `net/SecureChannel.kt`.
