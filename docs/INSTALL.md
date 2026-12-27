# Installing ADieu (tester guide)

ADieu is installed from a downloaded file, not from an app store, so recent Android versions add a few extra prompts. All of them are normal. None of them require turning off Play Protect.

## 1. Get the file
- If you downloaded from GitHub Actions, the download is a **.zip**. Unzip it first; the installable file is the `.apk` inside.
- If you already have an older ADieu, and the new one refuses to install ("App not installed", "conflicts with an existing package"), uninstall the old one first. This only happens once: builds signed with the project's release key update over each other.
- Android 8 (API 26) or newer is required.

## 2. Install
1. Open the APK. If Android says the browser or file manager "can't install unknown apps", tap **Settings** and allow it for that one app.
2. Play Protect may say the app is unknown or offer to scan it. Tap **More details > Install anyway** (or **Scan app**, then install). Leave Play Protect on.
3. Some regions require developer verification for apps installed from files (see docs/RELEASING.md). If you see "App not installed as the developer isn't verified", the developer must register the app, or the tester must use Android's advanced flow in Developer options.

## 3. Set up inside ADieu
The first time you open ADieu, a short tutorial walks you through everything below. You can reopen it with the **?** button on the home screen.

| Step | Required? | What happens | If it doesn't work |
|---|---|---|---|
| VPN connection | Yes | Tap OK on Android's VPN prompt | Only one VPN can run at a time. Turn off other VPN apps |
| Apps to protect | Yes | Tick the apps to protect | |
| Floating button (Display over other apps) | No | Toggle ADieu on | Greyed out or "restricted setting": see below |
| Show it only in your apps (Usage access) | No | Toggle ADieu on | Same |
| Notifications | No | Allow | If you tapped "Don't allow" twice, the Allow button opens notification settings |

Blocking works with only the first two. Without the floating button, use the Quick Settings tile (add "ADieu" in the tile editor) or the notification buttons to switch ads on and off. Without Usage access the floating button stays on screen all the time instead of only in your chosen apps.

### Restricted settings (Android 13 and later, strictest on 15+)
Apps installed from a file can't be given overlay or usage access until you allow it:
1. Long-press the ADieu icon > **App info** (or tap **Open app info** in ADieu).
2. Tap the **⋮** menu at the top right.
3. Tap **Allow restricted settings** and confirm with PIN or fingerprint.
4. Return to ADieu and tap **Grant** again.

The menu item may only appear after you have tried to grant a permission once and been blocked, so try first.

## 4. Keep it running
On Xiaomi, Oppo, Vivo, Realme, Infinix/Tecno (Transsion) and Samsung phones, set ADieu's battery usage to **Unrestricted** and enable **Autostart** if the phone has that setting, otherwise the system may stop the shield.
