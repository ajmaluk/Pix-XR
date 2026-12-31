# Pix Bridge auto-setup — maximum legal automation
Goal: user only Pix. Reality: Android does not give shell privilege to normal app. Embedding Shizuku code != privilege. Pairing code is shown to user by Android; Pix cannot secretly read it. USB debugging pairing/start needs computer adb or root or wireless-debugging pairing by user.
Build maximum:
- Pix Setup Wizard: detect Shizuku installed/running/permission, ARCore, camera, developer/wireless debugging state where readable.
- One-tap deep links: install/open Shizuku, open Developer options / Wireless debugging settings, pairing instructions with pictures, code entry field in Pix if embedded ADB client feasible (user types 6-digit code once, Pix pairs via localhost mDNS/adb protocol research), then start bridge service, remember pairing, auto-reconnect/start after reboot where Android allows, clear recovery screen.
- Embedded ADB client spike: pair with user-entered code, run only restricted Pix bridge start command, no unrestricted shell UI, credentials in Keystore, revoke button.
- Fallbacks: existing Shizuku app, computer adb one command, root if present. Never claim full system access; restricted ops only virtual displays/launch/input own displays.
- Acceptance: fresh A54 setup timed, reboot recovery test, wrong code, revoked pairing, One UI differences.
