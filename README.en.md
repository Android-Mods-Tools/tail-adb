# Tail ADB

[日本語](README.md) · English · [한국어](docs/README.ko.md) · [简体中文](docs/README.zh-CN.md) · [繁體中文](docs/README.zh-TW.md) · [Русский](docs/README.ru.md) · [Português (Brasil)](docs/README.pt-BR.md) · [Bahasa Indonesia](docs/README.id.md) · [Türkçe](docs/README.tr.md) · [Español](docs/README.es.md)

Tail ADB creates **an independent ADB listener reachable only over Tailscale** on a rooted Android device. It works over Wi-Fi or mobile data with Android's **Wireless debugging** turned off.

Tail ADB verifies the selected Android user's Tailscale VPN and binds its listener to that interface and the device's Tailscale IPv4 address. This keeps the listener off the LAN.

## Requirements

- **Android 11 (API 30) through Android 18+ (API 38+), ARM64 (`arm64-v8a`) only**. Tail ADB checks the device's ADB daemon and authentication library for compatibility at startup.
- KernelSU with `su --ksu-no-new-privs` support to prevent privilege re-escalation. Device testing used version codes `32664` and `32680`.
- Tailscale installed on both the Android device and PC, with the device reachable from the PC in the same tailnet.
- Android Platform Tools (`adb`) on the PC.

No Xposed, LSPosed, or Vector scopes are required. Tail ADB does not unlock the bootloader, root the device, or sign in to Tailscale for you.

## Installation and updates

- Download and install the APK from [GitHub Releases](https://github.com/Android-Mods-Tools/tail-adb/releases). Distribution APKs are signed with a dedicated release key.
- On Android 15 or later, you can also install and update Tail ADB through [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager).

If you already have an ADB connection from your PC, you can also use the command below to install or update the app.

```sh
adb install -r TailAdb-<version>-release.apk
```

Tail ADB requests root access automatically on first launch. If you deny the request, tap the error to see instructions under **Details**. Grant Tail ADB root access in your root manager, return to the app, and tap **Start ADB**.

## Your first connection

1. Connect the Android device and PC to Tailscale.
2. Tail ADB uses the current Android user by default. If Tailscale runs under a different user, such as a work profile, select it under **Settings → Tailscale VPN user**.
3. On **Connection**, tap **Start ADB**. The port defaults to `5555`. While the listener is stopped, you can change it to any port from `1024` to `65535`.
4. Tap **Copy command** and run the command on your PC. The example below uses a sample address and port. Use the values shown in your app.

```sh
adb connect 100.64.0.10:5555
```

Tail ADB immediately closes connections from unapproved hosts. When no other host is connected, the app shows the PC's Tailscale IP and **waiting for shell approval**. Verify the IP, enable **Allow ADB shell**, then repeat the command after the listener restarts. To add another PC, disconnect the active hosts first so the new IP can appear.

The listener stays active without a persistent notification when you close the app's UI. Tap **Stop** to shut it down.

### Save battery when ADB is idle (recommended)

If you leave your PC connected to an Android device over network ADB, the PC may keep sending traffic even when you’re not using ADB. This is especially common on Windows and can keep the device awake, draining its battery.

Install [ADB Idle Guard](https://github.com/Android-Mods-Tools/adb-idle-guard) on your PC (macOS, Debian, Ubuntu, or Windows) and keep using your usual `adb` commands. It saves battery by automatically disconnecting only when ADB is idle and reconnecting the next time you run a command.

On your phone, tap **Connection → Copy link** in Tail ADB to copy the GitHub link and send it to your PC.

## Host permissions and authentication

Granting root to Tail ADB does not grant shell access to unapproved hosts. Every ADB session starts as Android's `shell` user (UID 2000), even on a PC approved for root elevation.

```text
uid=2000(shell) ... context=u:r:shell:s0
```

Network operations inside ADB shell run in a separate network namespace, isolated from regular app traffic.

Review and change permissions for each source Tailscale IP under **Settings → Authorized hosts**. You can register up to 32 hosts. Changing permissions restarts the listener and disconnects all hosts. **A new shell can use `su` only if every connected host has root permission.** If a shell-only host disconnects, open a new shell to use the updated permissions.

| Action | Result |
| --- | --- |
| Enable **Allow root elevation** and confirm the prompt | This grants both shell access and permission to request root. |
| Disable **Allow root elevation** | Shell access stays enabled. |
| Disable **Allow ADB shell** | Root access is also revoked. |

By default, Tail ADB checks host approval by source Tailscale IP. To also require an ADB key already registered with Android, stop the listener and enable **Settings → Also require an Android-approved ADB key**.

To pair using a code or QR code, go to **Diagnostics → Open Android settings** and select **Wireless debugging** in Developer options. Android manages the stock connection and its permissions separately.

## Android wireless debugging

To save battery, Tail ADB turns off Android wireless debugging once when its listener starts or resumes. **This disconnects Android's built-in Wi-Fi ADB sessions.** To keep both running, turn off automatic disabling in **Settings** before starting Tail ADB. Changing this preference restarts an active listener. After updating from an earlier version, stop and start the existing listener once.

Use **Connection → Wireless debugging** to check the setting or turn it on or off. If you turn it on manually, Tail ADB leaves it on during the same listening session. With automatic disabling enabled, the next listener restart or recovery after a Tailscale disconnection turns it off again. Stopping or disconnecting Tail ADB never turns it back on.

From a PC already connected to Tail ADB with **root elevation allowed**, run one of the following commands with Python 3.10 or later. Replace the example endpoint with the one shown in the app.

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555 --wireless-adb-status
python3 tailadb_watch.py --device 100.64.0.10:5555 --enable-wireless-adb
python3 tailadb_watch.py --device 100.64.0.10:5555 --disable-wireless-adb
```

If you use the dedicated recovery server, add `--server-port <displayed-port>`. Each request runs over the authenticated ADB connection and reports the current `adb_wifi_enabled` value and the Android TLS port when available. Android may ask you to approve the Wi-Fi network on the device.

## Compatibility checks and diagnostics

At startup, Tail ADB checks the active Mainline or factory ADB daemon (`adbd`) together with its authentication library (`libadbd_auth.so`). **Diagnostics → Run diagnostics** shows both SHA-256 hashes, root access, the selected Tailscale connection, listener status, and any failure reason without restarting the listener.

### What allows a normal start

Tail ADB gives priority to a fixed profile when both SHA-256 hashes and the device's API level match. Verified examples include the [arrows We2 Plus M08](docs/compatibility/arrows-m08.md) on Android 16 (`W1VH36H.80-34-2-2-1-12-4`) and Mainline ADB `373041180` and `373041560` on the SM-S948Q running Android 17.

If the pair is unregistered or the API level falls outside its profile, Tail ADB runs the same two checks on API 30 and later, including API 38+.

1. **Dynamic ELF64 authentication ABI audit** — Tail ADB checks that both files are valid ELF64 binaries for the device and that `adbd` depends on `libadbd_auth.so` and `libc.so`. The daemon must import the 6 required functions, and every `adbd_auth_*` import must be among the 16 functions intercepted by `libtailadb_policy.so`.
2. **Isolated version check** — Only after the dynamic audit passes does Tail ADB run `adbd --version` as UID/GID 2000 with socket creation blocked. Retrieving the version within 1.5 seconds allows a normal start. The diagnostic result is `ABI_AUDITED`. The screen shows a message confirming both checks passed and a profile name such as `API 38 / Mainline ABI audited`.

**The ELF audit and version check alone cannot verify function argument types or guarantee a connection on a physical device.** Support through Android 18 Beta 1 is based on analysis of official ARM64 images. Tail ADB separately checks process isolation and authentication when starting the listener.

### Framework notifications on newer ADB versions

On releases such as Android 17.2, Canary, and Android 18 Beta 1, `libadbd_auth.so` exports `adbd_auth_send_message`. Tail ADB's `libtailadb_policy.so` intercepts both global and weak references to this function. In the isolated listener, it checks the calling process, the authentication context, and whether the data pointer is consistent with the length, then discards the one-way framework notification. This keeps Tail ADB's custom authentication context out of the real `libadbd_auth.so`. [Compatibility and device testing (Japanese)](docs/compatibility/android17.md)

### Start ignoring warning

If startup fails with a compatibility error or diagnostics warn about an unverified daemon and library pair, you can try **Connection → Start ignoring warning**. **Authentication may fail or the daemon may crash.** The attempt proceeds only if you select **Start anyway** in the confirmation dialog. This option is unavailable if either file cannot be read (`READ_FAILED`).

Tailscale-only binding, UID 2000 shell isolation, and host restrictions remain in effect. Approval applies only to this session, including listener restarts to apply host permission changes. Stopping the listener, starting normally, or ending the app process clears it. It never carries over to automatic startup after boot.

## Automatic startup and connection recovery

**Settings → Start automatically** defaults to on and preserves a saved off setting. When enabled, Tail ADB attempts to start with the saved settings and permissions after a normal boot or soft reboot. If root is unavailable, it displays an error and stops without repeatedly requesting access in the background.

- **Connection → Check selected user's Tailscale connection** distinguishes a connection under another user only, no connection, and a failed check. It leaves the destination and permissions unchanged. If multiple VPN candidates appear, check the selected user. Disconnect extra VPNs if several belong to that user.
- Approved hosts can use up to eight concurrent ADB sessions. Additional connections wait for a free slot. Connections from the phone's own Tailscale IP are rejected.
- While connected or disconnected in a stable state, Tail ADB backs off periodic VPN and status checks (`dumpsys`) up to 5 minutes to save battery. Network changes trigger an earlier VPN check. The listener stays active across network changes as long as the same Tailscale connection remains valid.
- If Tail ADB can no longer verify the selected user's VPN, it closes the listener and retries at increasing intervals. It recreates the listener once it verifies the connection again. Commands running during an outage may be interrupted.

### Optional PC-side recovery

If TCP connects but ADB stops responding, you can run `tailadb_watch.py` on the PC. It requires Python 3.10 or later and recent Android Platform Tools.

1. Save `tailadb_watch.py` to the PC from the release assets or from `tools/tailadb_watch.py` in the source tree.
2. Disconnect the regular ADB server from this device.
3. Choose **Connection → Copy PC recovery command** and run the copied command in the directory where you saved the script.

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555
```

The script starts a dedicated local ADB server and displays the `adb -P <port> -s <device>` prefix to use. It compares device-reported status with ADB responsiveness and restarts only its dedicated server if reconnecting fails to resolve the problem. Use the newly displayed port after a restart. The script never stops the regular ADB server. Press Ctrl+C to exit.

The status TCP port is one above the ADB port, or `65534` when ADB uses `65535`. Only shell-approved hosts can read it over Tailscale. If this port cannot be opened, ADB remains available but the PC recovery command is disabled.

## Supported languages and appearance

Tail ADB supports all 10 languages. You can follow the system language or choose a language for Tail ADB alone using **both the in-app language picker** (**Settings → App language**) and **Android 13+ OS per-app language settings** (`android:localeConfig`):

- 日本語 (`ja`)
- English (`en`)
- 한국어 (`ko`)
- 简体中文 (`zh-CN`)
- 繁體中文 (`zh-TW`)
- Русский (`ru`)
- Português (Brasil) (`pt-BR`)
- Bahasa Indonesia (`id`)
- Türkçe (`tr`)
- Español (`es`)

Enable **Settings → Material You** to match the Material 3 interface to your wallpaper using Dynamic Color. The app uses its standard blue theme when the switch is off or the device lacks support.

## Licenses and development

Tail ADB is released under the [MIT License](LICENSE). It is not an official Tailscale app.

**Settings → Licenses** lists this app and its open-source libraries together. Search by name, license, or ID, then open an entry to view and copy the license text and any attribution notices. Dependency information is also available in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

To reduce APK size, release builds use R8 optimization and resource shrinking, include native libraries only for `arm64-v8a`, and keep only the 10 supported locales (`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`).

[Developer guide (Japanese)](docs/development.md) · [Build environment](docs/build-environment.md) · [Source style (Japanese)](docs/source-style.md)

## Support development

If this project helps you, consider supporting my work on [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Support development](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
