# GhostLink v2 — target APK + browser controller

GhostLink is a consent-based remote-support prototype for Android devices you own or are explicitly authorized to support.

## What is included

- `android/`: Android target app. Install this APK on the phone being shared.
- `server/`: Node.js signaling server plus the browser controller (`server/public`). Phone 2 uses a browser; it does not need the Android APK.
- `.github/workflows/android-apk.yml`: builds a debug APK in GitHub Actions.
- `render.yaml`: optional one-click-style Render Blueprint configuration. Free-tier availability, sleep behavior, quotas and terms are controlled by the provider and can change.

## Important Android limits

This is not unrestricted or invisible access. The target phone owner must start screen sharing and accept Android's MediaProjection prompt. Remote touch requires the owner to enable GhostLink's Accessibility Service. A boot receiver can post a reminder after reboot, but Android does not allow this app to silently restore a MediaProjection session after reboot; the owner must reopen the app and approve sharing again. Banking/DRM/secure windows may be blank or protected. Some system actions are unavailable to ordinary apps. The screen must remain awake for reliable viewing on many devices.

The project was not supplied as a tested production product. The original Node server self-test passed before modification; the updated server and web controller have been syntax-checked and server-tested, but a real two-phone Android/WebRTC session still needs device testing. Do not use it for unattended monitoring or without the device owner's informed consent.

## A. Deploy the signaling server and website

The server must have a public HTTPS URL for worldwide browser access. The included `render.yaml` can be used as a starting point on Render:

1. Create a GitHub repository and push this project (Termux commands below).
2. In Render, create a Blueprint from that repository and deploy `render.yaml`.
3. Copy the deployed HTTPS URL, for example `https://your-service.example`.
4. Open that URL in a browser. You should see the GhostLink controller page. `https://your-service.example/health` should return JSON with `ok: true`.

A free web-service plan may sleep, have bandwidth/CPU limits, or change its terms. The signaling server only passes session messages; WebRTC video normally travels peer-to-peer. Some networks require TURN relay. Without a working TURN service, some mobile/Wi-Fi combinations will fail to connect. Free TURN services are not guaranteed or unlimited.

### Optional TURN configuration

For reliable connectivity across restrictive carrier networks, deploy a coturn server with a domain and TLS. Configure the server environment variables:

- `TURN_URLS=turn:your-domain:3478,turns:your-domain:5349`
- `TURN_SECRET=<same long random secret configured in coturn use-auth-secret>`
- `STUN_URLS=stun:stun.l.google.com:19302`

Use coturn's `use-auth-secret` mode and a strong random secret. Do not publish the secret in the app or Git repository. Configure coturn's relay port range and firewall according to coturn documentation. A basic free app host generally cannot itself provide a TURN relay.

## B. Build the Android APK from a phone using Termux

The most reliable phone-only workflow is: use Termux to push the source to GitHub, then let GitHub Actions compile Android with the Android SDK already available on its runner. This avoids trying to run Google's Linux SDK binaries directly on Android/Termux (which is often incompatible).

### 1. Install Termux tools

Install Termux from its official F-Droid/GitHub distribution, then run:

```sh
pkg update -y && pkg upgrade -y
pkg install -y git openssh unzip
```

### 2. Extract this ZIP

Put `GhostLink_v2_TERMUX.zip` in your Download folder, then:

```sh
termux-setup-storage
mkdir -p ~/projects/ghostlink
cd ~/projects/ghostlink
unzip ~/storage/downloads/GhostLink_v2_TERMUX.zip
cd ghostlink
```

If you extracted it elsewhere, `cd` into the folder containing `README.md` instead.

### 3. Push to your GitHub repository

Create an empty repository on GitHub (do not add a README or license). Replace `YOUR_GITHUB_NAME` and `YOUR_REPO` below:

```sh
git init
git add .
git commit -m "GhostLink v2 source"
git branch -M main
git remote add origin https://github.com/YOUR_GITHUB_NAME/YOUR_REPO.git
git push -u origin main
```

If Git asks for a password, use a GitHub Personal Access Token with repository contents permission, not your account password. Keep the token private.

### 4. Download the built APK

1. Open the GitHub repository in your browser.
2. Open **Actions** → **Build GhostLink APK**.
3. Wait for the workflow to finish successfully.
4. Open the completed run and download the **GhostLink-debug-apk** artifact.
5. Extract the artifact ZIP. It contains `app-debug.apk`.
6. Install that APK on Phone 1 (the target phone).

The APK is a debug build, not a Play Store release. Android may ask you to allow installation from the browser/files app.

## C. Configure Phone 1 and Phone 2

### Phone 1 — target phone

1. Install and open GhostLink.
2. Enter the deployed HTTPS server URL (no trailing path; e.g. `https://your-service.example`).
3. Tap **Allow remote touch** and enable GhostLink in Android Accessibility settings.
4. Return to GhostLink and tap **Start sharing**.
5. Read Android's screen-capture consent dialog and tap **Start now**.
6. Keep the displayed 9-character temporary code private. Share it only with the authorized controller.
7. Keep the GhostLink foreground-service notification visible. Use its STOP action or the app's Stop button to end sharing.

For Xiaomi/POCO devices, battery/autostart restrictions may stop long-running sessions. If the manufacturer provides Autostart and battery settings, configure them manually. This does not override Android's screen-capture consent requirements.

### Phone 2 — controller

1. Open the same deployed HTTPS URL in Chrome or another modern browser.
2. Enter the temporary 9-character code from Phone 1.
3. Tap Connect.
4. Once video appears, tap/hold/drag on the video to send gestures. Use Back/Home/Recents controls as permitted.
5. Tap Disconnect when finished.

The viewer can be in another country and on a different network. Actual connection success depends on NAT/firewall behavior and TURN availability.

## D. Local server test in Termux

You can test the Node.js server and website locally in Termux:

```sh
pkg install -y nodejs-lts
cd ~/projects/ghostlink/ghostlink/server
node test.js
node server.js
```

Open `http://127.0.0.1:8080` on the same phone to test the controller page. This local address is not public internet hosting; worldwide access requires a public HTTPS deployment.

## Current feature scope

- Android host: MediaProjection screen video over WebRTC; Accessibility-based tap, long-press, swipe, Back, Home and Recents.
- Browser controller: WebRTC video viewer, pointer gestures and navigation buttons.
- One viewer per temporary room; room codes expire after inactivity.
- Remote keyboard, arbitrary file-system access, camera/microphone access, silent background capture, bypassing lock screens, and protected app access are not implemented and are not promised.

## Troubleshooting

- **Build workflow fails:** open the failed GitHub Actions run and inspect the Gradle error. Android code in this inherited project has not yet been validated on a real device.
- **Controller page not found:** confirm the deployment root is the repository root and the service start command runs `node server.js` from `server/`.
- **Unknown code:** make sure Phone 1 is still sharing and enter the current code.
- **Connects but no video:** check the target phone's screen-capture notification and server health. A TURN relay may be required by the network.
- **Video works but touches do nothing:** enable GhostLink in Accessibility settings on Phone 1.
- **Sharing stops after reboot:** expected Android behavior. Open GhostLink, approve a new screen-capture session, and share a new code.


## GhostLink device dashboard (incremental v2.1 prototype)

- Android registers a stable installation identity with the signaling server and refreshes its online heartbeat while the app is open.
- The web dashboard lists registered devices and online/offline presence. Device identifiers and registration tokens are not displayed in the browser.
- The dashboard is currently presence-only. It does not provide an unauthenticated route to a phone's screen or touch controls. Existing v2 code-based sharing remains available until owner-approved device sessions are implemented.
- Presence is stored in server memory and resets when the Render service restarts; device labels may be reassigned after a restart. Use a persistent database in a later release.
- A device is considered offline after 75 seconds without a heartbeat.

Run server tests with `cd server && npm test`.


## v2.1.1 clean dashboard update

The Android home screen now includes a **My Devices** panel that fetches the same presence directory as the web dashboard. It lists registered device names and online/offline state. This directory is presence-only: it does not grant screen viewing or remote-control permission. Existing owner-approved screen-sharing continues to use the temporary room code flow.

### Build

Run the Android workflow from GitHub Actions, or from the `android` directory with Gradle: `./gradlew assembleDebug`. The APK output is `android/app/build/outputs/apk/debug/app-debug.apk`.

### Deploy server

Deploy the repository root using the existing Render configuration. The server requires Node.js 18+.
