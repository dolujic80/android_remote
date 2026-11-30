# Play Console declarations: suggested answers

These are drafts. Answer them truthfully in your own words; the wording of the forms is Google's.

## Accessibility service declaration (App content → Accessibility)
Source: Google Play "Use of the AccessibilityService API" policy.

- **Is the app an accessibility tool?** No. (Do not set `isAccessibilityTool`: its purpose is not to help
  people with disabilities.) → the in-app prominent disclosure + consent is required, and it is built in
  (`MainActivity.showAccessibilityDisclosure`, shown on first launch and before enabling the service).
- **Why does the app use the Accessibility API?** App functionality: letting a person the owner connects from
  another device operate the phone (tap, swipe, back/home, type), wake the screen and enter a lock-screen
  pattern/PIN the controller sends; restarting screen sharing after reboot in unattended mode.
- **Does it collect or share personal or sensitive data through the API?** Suggested: **No.** The service reads
  window content only to find on-screen controls and the focused field's text to edit it; none of that is stored
  or transmitted. (The screen video is captured with MediaProjection, not through the Accessibility API.)
- **Autonomy:** the app takes no action on its own judgement. Every action is sent by the connected person or is a
  fixed rule (restart sharing). That is deterministic, user-directed automation, which the policy allows.
- **Video:** link to a short video (unlisted YouTube) that must show: how a user reaches the disclosure, the full
  disclosure text (scroll slowly), tapping "I agree", enabling the service, a remote tap working; and the
  "No thanks" path, including how to bring the disclosure up again (button "Allow remote control").
  The service description in settings cannot replace the in-app disclosure.

## Foreground service types (App content → Foreground service permissions)
- **mediaProjection** (ScreenShareService): live screen sharing the user starts and can stop from the
  notification. Video: tap "Start sharing", accept the system screen-capture prompt, show the notification.
- **dataSync** (AdbSetupService): short, user-started one-time setup (notification asks for a pairing code);
  ends when done. Video: tap "Set up on this phone", show the notification and the result.

## Data safety (App content → Data safety)
Suggested: the developer collects no data. Data is processed on the device and transmitted, encrypted, directly
between the user's own devices; none reaches the developer or any third party. Where the form asks about data in
transit between devices, describe it as user-initiated, encrypted, not retained. Choose the options that match
this; if unsure, ask in the Play Console help.

## Other
- **Target audience:** adults (18+); not designed for children.
- **Ads:** none. **App access:** all functions available; it needs a second phone to connect to.
- **Restricted permissions:** none (the battery-optimisation request permission was removed on purpose).
- **Privacy policy:** needs a public URL: host `PRIVACY_POLICY.md` as a public GitHub Gist, GitHub Pages
  (public repository) or a Google Sites page, and put your contact email in it.

## Honest risk note
Some features may be read by Google as bypassing consent: the one-time setup that grants the app screen-capture
approval and switches on its own accessibility service through Android's Wireless debugging / USB debugging, the
start of screen capture at boot without a prompt, and entering lock credentials for another person. They are
user-initiated and disclosed, but Google decides. Internal testing is not a public release and has lighter checks,
but is not exempt: a policy decision can still block a release or suspend the app. If that happens, the fallback is
a "store" build without those features, or going back to installing the APK directly.
