# Hemmet för Android

Appen visar er delade tavla och ger den tillgång till telefonen:

- **Sms**: Chefen kan läsa de sms du väljer i en lista. Inloggningskoder (BankID, verifieringskoder) visas aldrig.
- **Kalender**: händelser de närmaste två veckorna, även från Outlook om kalendersynk är på i Outlook-appen.
- **Dela till Hemmet**: mejl från Outlook, sms eller en samtalsutskrift. Tryck Dela och välj Hemmet, så läser Chefen texten och föreslår uppgifter.
- **Påminnelser**: telefonen säger till om dagens sysslor vid valda tider, och när tiden är ute i Nu-läget.
- **Uppläsning**: Nu-läget kan läsa upp tid och nästa syssla.

Inget läggs in på tavlan förrän du bockat för det.

## Installera

1. Ladda ner `dist/hemmet.apk` till telefonen och öppna filen.
2. Samsung: om installationen stoppas, stäng tillfälligt av **Inställningar → Säkerhet och integritet → Automatisk blockering**.
3. Tillåt installation från appen du öppnade filen med (till exempel Mina filer eller Chrome).
4. Om Play Protect varnar: välj **Mer information → Installera ändå**. Varningen kommer för att appen kan läsa sms.
5. Öppna Hemmet och logga in på Claude. Välj **Fortsätt med e-post**, eftersom Google-inloggning inte fungerar i appar som visar en webbsida.
6. Om sms-tillståndet är gråmarkerat: **Inställningar → Appar → Hemmet → ⋮ → Tillåt begränsade inställningar**.

Med adb från en dator på samma nätverk:

```
adb pair 192.168.1.163:<parningsport>   # koden från "Para ihop enhet med parningskod"
adb connect 192.168.1.163:<port>
adb install -r dist/hemmet.apk
```

## Bygga

Kräver Ubuntu/Debian med `android-sdk android-sdk-platform-23 apksigner zipalign`:

```
./build.sh
```

Signeringsnyckeln (`hemmet.keystore`) skapas vid första bygget och checkas inte in. Byggs appen med en ny nyckel måste den gamla appen avinstalleras först.
