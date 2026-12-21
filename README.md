<div align="center">
  <a href="https://github.com/immichFrame/ImmichFrame_Android">
    <img src="https://github.com/immichFrame/ImmichFrame_Desktop/blob/main/src-tauri/icons/icon.png" alt="Logo" width="200" height="200">
  </a>

  <h3 align="center">ImmichFrame Android</h3>

  <p align="center">
    Android client for <a href="https://github.com/immichFrame/ImmichFrame">ImmichFrame</a>.
    <br />
    <br />
    <a href="https://immichframe.dev">Documentation</a>
  <p>
</div>

## 📄 Documentation
You can find the documentation [here](https://immichframe.dev).

# Development
- [Android Studio](https://developer.android.com/studio/) 

## Embedded Cloudflare Tunnel (`cloudflared`)

Optionally, the app bundles [`cloudflared`](https://github.com/cloudflare/cloudflared), cross-compiled for
Android (`arm64-v8a` and `armeabi-v7a`, API 23+) by `scripts/build-cloudflared.sh`. A foreground service
(`CloudflaredService`) starts it with the app, after boot, and after app updates. It restarts processes that exit.

| Build value | Purpose |
|---|---|
| `IMMICHFRAME_ACCESS_URL` | Access-protected ImmichFrame hostname, e.g. `https://immichframe.example.com` |
| `CF_ACCESS_CLIENT_ID` / `CF_ACCESS_CLIENT_SECRET` | Access service token, used **only** by `cloudflared access tcp` |
| `CF_TUNNEL_TOKEN` | Token of this frame's own tunnel, for remote ADB (optional) |
| `APK_PASSPHRASE` | CI only: encrypts the APK artifact in public repositories |

They are read like `DEFAULT_WEBVIEW_URL`: from environment variables (GitHub Actions secrets) or `secrets.properties`.
With the Access values set, the app runs `cloudflared access tcp` listening on **`http://127.0.0.1:18080`** (loopback
only), and that becomes the default server URL. On an existing install, set **Settings → server URL** to
`http://127.0.0.1:18080`. The app never sends the service token itself.

### 1. ImmichFrame server route (service token)

On the ImmichFrame server, `cloudflared access tcp` needs a **TCP** route. An HTTP route won't work.

1. **Networking → Tunnels** → the tunnel on your ImmichFrame server (or create one and install its connector there) →
   **Routes** → **Add route** → **Published application**. Hostname `immichframe.example.com`, **Service** type *TCP*,
   URL `localhost:8080` (ImmichFrame's address as seen from that connector) → **Add route**.
2. **Zero Trust → Access controls → Service credentials → Service Tokens → Create Service Token**. Name it per frame
   and pick an expiring duration. Copy the Client ID and Client Secret into the `CF_ACCESS_CLIENT_ID` and
   `CF_ACCESS_CLIENT_SECRET` secrets.
3. **Zero Trust → Access controls → Applications → Create new application → Self-hosted and private → Add public
   hostname** `immichframe.example.com`. Add a policy with **Action: Service Auth**, **Include → Service Token** → the
   token from step 2. Don't add the token to any other application.

### 2. Remote updates and debugging (ADB through the frame's own tunnel)

The frame runs a second `cloudflared` process (`tunnel run`) that publishes its local ADB port behind Cloudflare
Access. ADB is never reachable without an Access login, and no inbound ports are opened.

1. **Networking → Tunnels → Create a tunnel → Cloudflared**, named e.g. `frame-livingroom` (use one tunnel per frame).
   Copy the token from the install command (the `eyJ…` value after `--token`) into the `CF_TUNNEL_TOKEN` secret.
   Skip the connector install. The app is the connector.
2. In that tunnel, **Routes → Add route → Published application**: hostname `adb-livingroom.example.com`,
   **Service** type *TCP*, URL `localhost:5555`. Add **no other routes** to this tunnel.
3. **Zero Trust → Access controls → Applications → Create new application → Self-hosted and private** for
   `adb-livingroom.example.com`. Add an **Allow** policy that includes only your own email(s), and require MFA
   (e.g. **Require → Authentication method → mfa**, or the application's independent MFA). Use a short
   session duration (e.g. 1 hour). Never add a Service Auth or *Everyone* policy here.
4. One-time on the frame: enable Developer options → USB debugging. Connect via USB from your PC, accept the
   **Always allow from this computer** prompt, then run `adb tcpip 5555`. ADB's own key authorization still applies on top of Access.
   `adb tcpip` lasts until reboot. After a reboot, either re-run it locally or use the device's persistent
   "Network/ADB over Ethernet debugging" option if it has one (common on Android TV boxes).
5. From your PC (with `cloudflared` installed):
   ```sh
   cloudflared access tcp --hostname adb-livingroom.example.com --url localhost:15555   # browser login + MFA
   adb connect localhost:15555
   adb install -r app-debug.apk      # update (same signing key, versionCode >= installed)
   adb logcat                        # debug; Android Studio can also attach to localhost:15555
   ```
   Installing an update restarts the app and therefore its tunnel, so the ADB session drops. The app restarts
   the tunnel automatically (`MY_PACKAGE_REPLACED`). Then re-run `adb connect`.

### Security tradeoffs: read before enabling

- **Everything embedded in the APK is extractable** (`apktool` takes seconds), whatever GitHub secret masking or
  APK signing does. Anyone holding the APK holds the service token and the tunnel token.
  - Service token: grants ImmichFrame access only, if it is scoped as above. Use an expiring token per frame,
    and revoke it to cut off a lost APK.
  - Tunnel token: lets someone run a connector for that frame's tunnel and receive traffic meant for it
    (your ADB sessions). On its own it doesn't bypass Access to reach the real frame, but combined with LAN
    access to the frame's `adb tcpip` port it could be used to relay your ADB authorization. Use one tunnel per
    frame, never route anything else through it, and **delete/rotate the tunnel** if the APK leaks.
- This fork is **public**: anyone signed in to GitHub can download Actions artifacts. The workflow therefore
  refuses to build a credential-bearing APK unless `APK_PASSPHRASE` is set, and uploads only
  `app-debug.apk.gpg` (decrypt with `gpg -d app-debug.apk.gpg > app-debug.apk`). Better still, build from a private
  repository. The existing `DEFAULT_AUTH_SECRET` is also embedded and was already exposed by public artifacts.
- `adb tcpip` also listens on your LAN. Anyone there still needs an authorized ADB key. Run `adb usb` (or reboot)
  to turn it off when not needed.
- Safest feasible option: leave the tokens out of the build entirely and install Cloudflare's own One Client
  (WARP) with device enrollment. This app design is a convenience tradeoff for unattended frames.
- Android 12+ may kill child processes that use excessive CPU ("phantom process" limits). `cloudflared` is light,
  and the service restarts it if killed.

### Building locally

Requires Linux/macOS/WSL with Go and the Android NDK:
```sh
bash scripts/build-cloudflared.sh fetch
ANDROID_NDK_HOME=~/Android/Sdk/ndk/<version> bash scripts/build-cloudflared.sh build   # CLOUDFLARED_ABIS to override
./gradlew assembleDebug
```
