# Privacy policy — Android Remote

_Last updated: 30 November 2026_

Android Remote lets you view and control your own Android phones from another phone. This policy explains
what the app does with data. In short: **the developer collects nothing**. There is no server, no account,
no analytics and no advertising.

## What stays on your phone
- The access password you set (or the one generated for you), the list of devices you connected to
  (name, address, port, password), and — only if you choose "Remember on this phone" — an unlock pattern or
  PIN for a remote phone. These are stored in the app's private storage and are never uploaded.
- A private key the app creates for Android's "Wireless debugging" setup (used only on the same phone).

## What is sent, and where
When you connect two of your phones, they talk **directly to each other** over your network (or your VPN):
- the screen of the phone being controlled, as live video,
- the taps, swipes, typed text, button presses and unlock pattern/PIN that you send from the controller.

All of this is encrypted (AES-256-GCM, keyed from the shared password) and goes only between the two devices.
It does not pass through the developer or any third party, and it is not recorded or stored by the app.

## Permissions and why
- **Screen capture (MediaProjection)** — to show the screen to the device you connect. Android asks every time
  sharing starts, unless you set up unattended access (see below).
- **Accessibility service** — to let the connected person operate the phone (tap, swipe, press Back/Home, type,
  wake the screen, enter the unlock pattern or PIN you send). It can read what is on the screen and the text of the
  field being typed into, only to carry out those actions. Nothing it reads is stored or shared. The app asks for
  your explicit agreement before this is used.
- **Notifications and foreground service** — to show that sharing is active and let you stop it.
- **Network, local network discovery** — to connect to your other phone and find it on your Wi-Fi.
- **Start at boot, wake lock** — to resume sharing after a restart and keep the screen on while connected.
- **USB** — optionally, to set up another of your phones over a cable.

## Optional unattended access
You can use Android's Wireless debugging (on the same phone) or a USB cable from another of your phones, once,
to pre-approve screen capture so sharing can start without a prompt. This is done only when you start it, and
only on phones you control.

## Children
The app is not directed at children.

## Your control
You can stop sharing at any time (notification "Stop"), turn off the accessibility service in Android settings,
or uninstall the app, which deletes everything it stored.

## Contact
[YOUR CONTACT EMAIL HERE]
