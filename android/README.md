# Hemmet för Android

Appen visar er delade tavla och ger den tillgång till telefonen:

- **Digital assistent** (från version 1.3): välj Hemmet som assistent under **kugghjulet → Håll in sidoknappen**. Håll in knappen och prata så länge du vill. Välj sedan om orden ska till Chefen, ChatGPT eller Gemini. Inget skickas innan dess.
- **Outlook** (från version 1.6): **kugghjulet → Mejl från Outlook → Koppla Outlook** öppnar Claudes kopplingssida och Microsofts inloggning inne i Hemmet, på samma Claude-konto. Hemmet ser inget lösenord.
- **Samlar in själv**: nya sms, missade samtal som ingen ringt tillbaka, inspelade samtal (görs om till text på telefonen) och notiser från appar som Outlook, Gmail och Kivra. Privata chattappar är avstängda från början. Inloggningskoder och BankID läses aldrig.
- **Prata in**: mikrofonen lyssnar tills du själv trycker Klar (från version 1.2). Chefen gör saker av det du sa och visar ett förslag.
- **Efter samtal**: efter ett samtal som varat mer än en minut kommer en notis. Tryck och säg vad som är viktigt, så föreslår Chefen uppgifter (från version 1.5). Samsungs automatiska samtalsinspelning finns inte i alla regioner, så det här ersätter den.
- **Det här behöver vara på**: under kugghjulet visar Hemmet vilka inställningar som saknas. **Slå på allt** går igenom dem en i taget. Appen frågar också själv, högst en gång om dagen.
- **Kalender**: händelser de närmaste två veckorna, även från Outlook om kalendersynk är på i Outlook-appen.
- **Dela till Hemmet**: mejl från Outlook, sms eller en samtalsutskrift. Tryck Dela och välj Hemmet, så läser Chefen texten och föreslår uppgifter.
- **Sidoknappen**: håll in den och säg något. **Fråga** ger ett svar som också läses upp, till exempel vädret. **Spara som att göra** låter Chefen göra uppgifter av det (från version 1.7).
- **Påminnelser**: telefonen säger till om dagens sysslor vid valda tider, när tiden är ute i Nu-läget, och en gång i veckan om att planera (går att stänga av).
- **Uppläsning**: Nu-läget kan läsa upp tid och nästa syssla.

Bokade tider i sms och mejl läggs i kalendern direkt och går att ångra. Allt annat är förslag som du bockar för, och de hamnar i listan utan dag.

## Installera från datorn (rekommenderas)

Då ges alla behörigheter direkt och du behöver inte trycka något på telefonen.

- **USB-kabel (enklast):** koppla in telefonen, godkänn "USB-felsökning" en gång, kör `./install.sh`.
- **Wi-Fi:** under Utvecklaralternativ → Trådlös felsökning syns en IP-adress och port, och under "Para ihop enhet med parningskod" en parningsport och en kod:
  `./install.sh 192.168.1.163:PORT PARNINGSPORT KOD`

Datorn behöver adb (Android SDK Platform Tools).

## Installera direkt på telefonen

Ladda ner `dist/hemmet.apk` och öppna den. På Samsung kan du behöva stänga av **Automatisk blockering** tillfälligt, och sedan ge behörigheterna under **kugghjulet → Vad Chefen läser på telefonen → Ge Hemmet tillgång**.

Logga in på Claude med **Fortsätt med e-post**, eftersom Google-inloggning inte fungerar i appar som visar en webbsida. Öppna länken i mejlet på en annan enhet, till exempel datorn, och skriv in koden som visas där i Hemmet.

## Bygga

Kräver Ubuntu/Debian med `android-sdk android-sdk-platform-23 apksigner zipalign`:

```
./build.sh
```

Signeringsnyckeln (`hemmet.keystore`) skapas vid första bygget och checkas inte in. Byggs appen med en ny nyckel måste den gamla appen avinstalleras först.
