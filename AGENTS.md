This is an Expo/React Native app for **Android only**: it turns a phone with a SIM card into the SMS gateway of the Moj SMS server.

## Expo has changed — do not trust your training data

Expo ships breaking changes every SDK release. APIs you remember are likely renamed, moved, or removed. Before writing any code that touches an Expo, EAS, or React Native API:

1. Read the major version of the `expo` package in `package.json`.
2. Fetch the matching versioned docs: `https://docs.expo.dev/versions/v<major>.0.0/`
3. For anything else, fetch https://docs.expo.dev/llms.txt — an index of all Expo docs with corrections to common LLM misconceptions. Follow its links to the specific page you need; never answer from memory.

## Commands

```bash
npx expo install <package>  # ALWAYS use instead of npm add — resolves SDK-compatible versions
npx expo lint               # lint
npx tsc --noEmit            # typecheck
npx expo-doctor             # diagnose dependency and config issues
```

Run lint, typecheck and expo-doctor before declaring any task done. Kotlin is compiled only by a Gradle build: there is no local Java or Android SDK on this machine, so build in Docker (`scripts/docker-build.sh`, see README.md) after changing anything in `modules/`.

## Structure

- `src/app/` — Expo Router screens: `index.tsx` (status), `pair.tsx` (QR / manual pairing), `messages.tsx` (recent messages). Non-route code is in `src/lib/` and `src/components/`.
- `modules/sms-gateway/` — local Expo module (Kotlin). All sending happens here, in `GatewayService` (foreground service, type `specialUse`), so it keeps working with the app closed and after a reboot (`BootReceiver`). JS only pairs, starts/stops and shows state.
  - `Store.kt` — SQLite queue keyed by (message id, attempt) and the report outbox. It implements the rules that prevent lost and duplicate SMS; keep them in line with `docs/api.md` of the server.
  - `SmsSender.kt` — SmsManager (multipart, SIM slot → subscription), SENT/DELIVERED results.
  - `Api.kt`, `Config.kt` (token encrypted with Android Keystore), `DeviceInfo.kt`.
  - The module's `AndroidManifest.xml` adds permissions, the service and receivers; it is merged into the app manifest.
- `app.json` / `app.config.js` — `SMS_ALLOW_HTTP=1` at build time allows `http://` (LAN testing); otherwise release builds accept only `https://`.

## Rules

- `android/` is generated (Continuous Native Generation) and gitignored. Never edit it by hand — configure native behavior in `app.json`, config plugins or the local module.
- Expo Go cannot run this app (custom native code); use a development or release build.
- No Firebase/FCM: the service polls `POST /api/device/v1/sync` every `poll_interval` seconds (default 10).
- The app talks to the Laravel project Moj SMS (`D:\web-project\sms-gateway`, `routes/api.php`, `/api/device/v1`, protocol in `docs/api.md`). API changes belong there.
- Code comments are Slovenian, identifiers English; the UI is Slovenian.
- The app is meant for sideloading. Google Play allows SEND_SMS only for default SMS apps and approved exceptions.
