# Freefall for Android (companion, v0.1)

An unofficial Android companion for [Freefall](https://github.com/walidboulanouar/freefall).
It talks to a Freefall **brain** (`freefall serve`) running on your computer or server over the
brain's WebSocket protocol (v1), so you can send requests by text or voice from your phone and see
the replies and task list.

## What it does, and what it does not

- Connects to `ws(s)://<host>/v1/session`, opens a session in **Guide mode**.
- Typed requests and voice requests (Android's built-in speech recognizer) go to the brain as text.
- Shows what the brain says, its status label and its task list.
- **Never acts on your phone.** It refuses every click/type command, denies confirmations and
  exposes nothing from other apps.
- Not done yet: screen capture (MediaProjection), accessibility-based actions, streaming audio,
  playing the brain's voice. The protocol's `platform` field also has no `android` value yet, so the
  brain plans for its own OS. A real "control my phone" mode needs those pieces plus a protocol change.

## Get the APK without Android Studio

1. Create an empty repository on GitHub and push this folder to it (branch `main`).
2. Open the **Actions** tab, run **Build APK** (it also runs on every push).
3. Download the `freefall-android-debug-apk` artifact, unzip it, copy `app-debug.apk` to your phone.
4. On the phone, allow installs from your browser or file manager when asked, then open the APK.

## Build locally

Needs JDK 17 and the Android SDK (Android Studio installs both).

```
./gradlew assembleDebug
# app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/debug/app-debug.apk
```

## Run a brain your phone can reach

On the computer that has Freefall installed, export your model key (for example
`OPENROUTER_API_KEY`), then start the brain. It listens on `127.0.0.1:8765` by default
(`freefall serve --host <address> --port <port>` changes that), so reach it from the phone like this:

- **Tailscale (recommended):** install Tailscale on both devices and run
  `freefall serve --host <the computer's tailscale IP>`. In the app use
  `ws://<that IP>:8765/v1/session` and turn on "Allow unencrypted" (the Tailscale link is encrypted).
- **TLS reverse proxy:** keep the brain on loopback, put a proxy that terminates TLS in front of it
  and use `wss://your-host/v1/session`.
- **Android emulator:** `ws://10.0.2.2:8765/v1/session` reaches the host computer's loopback.

The brain's WebSocket has **no login**: anyone who can reach the port can start tasks with your model
key and see what the brain sees. Never bind it to `0.0.0.0` on a network you do not control, and never
expose it to the internet.

## Layout

- `BrainClient.kt`: the protocol client (OkHttp WebSocket, org.json).
- `BrainViewModel.kt`: state, address checks.
- `MainActivity.kt`: Jetpack Compose screen.

This build was written without being compiled in the environment that produced it. If Gradle reports
an error, please report it.
