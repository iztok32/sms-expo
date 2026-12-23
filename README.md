# Moj SMS – Android

Aplikacija spremeni Android telefon s SIM kartico v prehod za SMS strežnika
[Moj SMS](../../web-project/sms-gateway). Telefon prevzema sporočila, ki jih strežniku oddajo aplikacije, jih pošilja s
svoje SIM kartice in strežniku sporoča, ali so poslana in dostavljena.

- Povezava s QR kodo s strani *Naprave* ali ročni vnos naslova in kode.
- Pošiljanje teče v storitvi v ospredju (stalno obvestilo), tudi ko je aplikacija zaprta, in se po
  ponovnem zagonu telefona samo nadaljuje.
- Izbira SIM kartice, sporočila v več delih, potrdila o dostavi.
- Vrsta na telefonu je trajna: sporočilo se ne izgubi in ne pošlje dvakrat, tudi če se aplikacija
  zruši ali telefon izgubi internet (pravila so v `docs/api.md` strežnika).

Zahteve: Android 8.0 ali novejši, SIM kartica. Telefon naj bo priključen na polnilnik in naj ima
izklopljeno varčevanje baterije za to aplikacijo (aplikacija pokaže gumb).

## Namestitev na telefon

Aplikacija ni v trgovini Google Play (Play dovoli SEND_SMS samo privzetim aplikacijam za SMS), zato
se namesti iz datoteke APK:

1. APK prenesite na telefon in ga odprite; dovolite nameščanje iz tega vira.
2. Odprite aplikacijo, *Skeniraj QR kodo* in skenirajte kodo s strani *Naprave → Poveži telefon*.
3. Dovolite pošiljanje SMS, SIM kartice in obvestila. Če Android dovoljenja za SMS ne ponudi, odprite
   *Nastavitve → Aplikacije → Moj SMS → ⋮ → Dovoli omejene nastavitve* (Android 13+ pri aplikacijah
   zunaj trgovine) in poskusite znova.
4. *Dovoli delovanje v ozadju*.

## Razvoj

```bash
npm install
npx tsc --noEmit
npx expo lint
npx expo-doctor
```

Expo Go aplikacije ne more zagnati (lasten Kotlin modul `modules/sms-gateway`). Z Android SDK in
priključenim telefonom: `npx expo run:android`.

### Gradnja APK v Dockerju

Brez lokalne Jave in Android SDK (PowerShell, v mapi projekta):

```powershell
docker run --rm `
  -v "${PWD}:/src:ro" -v "${PWD}\dist:/out" `
  -v sms-expo-work:/work -v sms-expo-gradle:/root/.gradle `
  -e VARIANT=release `
  reactnativecommunity/react-native-android:latest `
  bash /src/scripts/docker-build.sh
```

APK je v `dist/moj-sms-release.apk` (podpisan z razvojnim ključem – za lastno uporabo, ne za
objavo). Spremenljivke:

- `SMS_ALLOW_HTTP=1` – aplikacija sprejme tudi `http://`, za preizkus s strežnikom v lokalnem
  omrežju (`php artisan serve --host=0.0.0.0 --port=8000` in `SMS_DEVICE_URL` v `.env` strežnika).
  Za produkcijo gradite brez nje.
- `ABI=arm64-v8a,x86_64` – arhitekture (privzeto samo `arm64-v8a`, za emulator dodajte `x86_64`).
- `VARIANT=debug` – razvojna gradnja (potrebuje Metro: `npx expo start --dev-client`).
