# Android Remote

View and control one Android device from another, like scrcpy but phone-to-phone. It's one APK: install it on both devices, and each one can **share** its own screen or **control** another.

- Live H.264 screen streaming (hardware encode and decode, about 50–150 ms on Wi-Fi)
- Touch control: tap, long-press, swipe, scroll, pinch and other multi-touch gestures, long-press-and-drag
- Back / Home / Recents buttons, plus notifications, quick settings, volume, wake, lock, power menu and screenshot
- Unattended mode: starts at boot without the capture prompt, set up on the phone itself with no PC needed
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

Android normally asks for approval every time screen capture starts. ADB can approve it permanently, and the app can do that for you **without a PC** (Android 11+):

1. Connect the host to Wi-Fi and turn on Developer options (*Settings → About phone →* tap *Build number* 7 times).
2. In the app, tap **Set up on this phone (no PC needed)** → **Start**. Developer options opens.
3. Turn on **Wireless debugging**, tap it, then **Pair device with pairing code**.
4. Leave the code on screen, pull down the **Android Remote setup** notification, tap **Enter pairing code** and type it.
5. When the notification says **Done**, turn Wireless debugging off again.

In one go, this grants screen capture without the prompt, turns on the remote-control accessibility service (no "restricted setting" hurdle), removes battery restrictions and enables unattended mode.

**From another phone over a USB cable (any Android 8+, no PC, no Wireless debugging):** this is the route for older phones.
1. On the phone to be set up: turn on Developer options and **USB debugging**. Android Remote doesn't need to be installed there. It is installed (or updated) over the cable from the second phone.
2. On the second phone (any phone with Android Remote and USB host support): plug an **OTG adapter** into it, then connect the first phone's USB cable to the adapter.
3. On the second phone open Android Remote → **Set up ANOTHER phone by USB cable (OTG)**. When it finds the phone, tap the button and allow USB access.
4. On the first phone tap **Allow** on "Allow USB debugging?" (tick *Always allow*).
5. It installs Android Remote if missing, then grants the permissions. When it says **Done**, unplug. The first phone now starts sharing by itself, with remote control on and no battery limits.

This does the same as the one-off ADB command, from your second phone. If the install is refused you'll see why: Xiaomi/Oppo/Vivo need “Install via USB” turned on in Developer options, and Samsung's Auto Blocker must be off.

**With a PC instead (any Android 8+):** turn on USB debugging, then run the command below (**Copy ADB command** copies it). After that, turn on **Allow remote control**, open **Battery settings** and allow unrestricted use, then tick **Share automatically, without anyone at this device**.
```
adb shell appops set io.github.dolujic80.androidremote PROJECT_MEDIA allow
```

From then on, sharing starts at boot, restarts within about 30 seconds if it stops, and never shows a prompt. Stopping it yourself (notification **Stop** or the app's button) pauses it until you start it again or reboot.

- **A PIN/pattern/password lock screen cannot be unlocked remotely.** Android treats the unlock screen as protected content and hides it from screen sharing, so you see black (the same happens in AnyDesk and similar apps). For a phone that should be reachable without anyone present, set its lock to **Swipe** (*Settings → Lock screen → Screen lock type*), or use **Smart Lock** (trusted place or Bluetooth device) so it stays unlocked. Then **⋮ → Wake screen** followed by a swipe up on the remote screen gets you in.
- **Unlock from the controller (best effort):** in the remote screen use **⋮ → Set unlock pattern/PIN…**, draw or type the remote phone's lock, and later **⋮ → Unlock phone**. The controller sends it (encrypted, never stored on the remote phone), and the remote phone enters it blind through its accessibility service: it wakes, swipes up and draws the pattern or taps the PIN keys. Many phones (Samsung included) hide the unlock screen from accessibility too, so the pattern grid's position has to be told: use **⋮ → Calibrate unlock…** with the remote phone in front of you. The host draws a short 3-dot line (never counted as a wrong attempt), and you move the sliders until the line follows the dots; then Save. If it still doesn't work you get a message saying what was found on that phone's unlock screen. Some phones block input on the lock screen, so this isn't guaranteed. The saved lock stays on the controller phone only.
- **Keep it from locking while plugged in:** *Developer options → Stay awake* keeps the screen on while charging, so the lock screen never appears.
- **Why the unlock/lock-change screens are black, and the test:** Android marks them as protected, so no ordinary app can capture them. Apps running with ADB (shell) privileges, like scrcpy, sometimes can. *Test: can protected screens be captured?* (Android 11+, Wireless debugging on) takes one screenshot of the phone as the shell user while you show a protected screen, and says whether it came out black. The picture is saved to Gallery → Pictures/AndroidRemote.
- A phone with any screen lock must also be **unlocked by hand once after each reboot**, because Android keeps apps' storage encrypted until then.
- Phones that are far apart, or without an OTG adapter, can use the PC route below.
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

## Private distribution through Google Play (Internal testing)

For phones that can use Google Play, a private Internal testing track avoids the "unknown source" install flow
(Samsung's Auto Blocker, Play Protect warnings) and gives automatic updates, without making the app public.
See `play/` for the privacy policy, store texts, declaration answers and step-by-step instructions
(`play/KORACI.md`). The Play upload key is **never** in this repository; build the bundle with it supplied
through the environment:

```sh
UPLOAD_KEYSTORE_FILE=/path/upload-keystore.jks UPLOAD_KEYSTORE_PASSWORD=... UPLOAD_KEY_PASSWORD=... \
  ./gradlew bundleRelease          # app/build/outputs/bundle/release/app-release.aab
```

GitHub Actions can build the signed bundle too: with the four secrets described in `play/CI_TAJNE.md` the workflow
produces the artifact `AndroidRemote-play-bundle`; without them, only the APK is built. Gradle refuses
`bundleRelease` without the upload key.

Without those variables, release builds are signed with the shared key in `app/` (fine for installing directly,
not for Play). The app's installed id is `io.github.dolujic80.androidremote` (override with `-PappId=`).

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
| `usbadb/` — ADB host over USB (OTG) used to set up another phone | |
| `RemoteInputService` (AccessibilityService) injects gestures via `dispatchGesture`, keys and text via node actions | `GestureRecorder` records normalised multi-touch strokes |

Protocol details are in `net/Protocol.kt` and `net/SecureChannel.kt`.
