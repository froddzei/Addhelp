# Granskning av Hemmet

Granskad version: commit `837c348` (Hemmet 1.7, tavlan version 13), 2026-12-24. Ingen kod är ändrad.

## Kort sagt

Grunden är bra: tydligt tänkt, snyggt, och svåra saker som samtal till text är lösta. Men tre saker gör att Hemmet i dag inte håller huvudlöftet, att **telefonen säger till i stället för partnern**:

1. **Påminnelserna är svaga eller fel.** De dagliga är av från början, bokade tider får ingen egen påminnelse, och texten i notisen är från senast appen var öppen, alltså ofta gårdagens.
2. **Nästan inget händer om ingen öppnar appen.** Sms hämtas och Chefen läser bara när Hemmet är öppet på skärmen. Den som har svårt att ta initiativ måste alltså ta initiativet.
3. **Saker försvinner tyst.** En sparning som misslyckas visas som "Sparat", långa samtal kapas och en stor kö kastas utan att någon får veta det.

Dessutom fungerar filtret för inloggningskoder åt fel håll: många koder går igenom, medan sms om paket med hämtkod kastas.

**Så läser du märkningen:** **[Provat]** = jag har kört det och sett felet. **[Läst]** = framgår av koden, inte kört. **[Bedömning]** = min uppfattning, eller något som måste provas på telefonen. Vad som provats står sist.

Filnamn: `html` = `hemmet.html`. Java-filerna ligger i `android/src/se/hemmet/app/`.

---

## 1. Buggar och fel

### Allvarliga

**1.1 Påminnelsen visar gammal text. [Provat]**
Texten bestäms när tavlan är öppen och sparas på telefonen (html:1573–1593). Larmet visar sedan samma text varje dag (`ReminderReceiver.java:26`, `Reminders.java:68–79`). Prov: med tavlan öppen måndag kl. 20 lagrades "Idag: Ring elektrikern". Den texten är det som visas tisdag 07.30, trots att tisdagen hade ett BVC-besök kl. 9. Öppnas appen inte på fyra dagar visas måndagens text i fyra dagar.
*Åtgärd:* skicka en färdig text för var och en av de närmaste 14 dagarna, och låt telefonen välja rätt dag. Tar dagarna slut: "Öppna Hemmet, listan är gammal".

**1.2 Bokade tider får ingen påminnelse. [Provat]**
Enda larmet på ett visst klockslag är nedräkningen i Nu-läget (html:1587). Ett BVC-besök i morgon kl. 9 gav noll larm. De dagliga påminnelserna är av tills någon slår på dem (html:1586), så från början kommer bara "Planera veckan" på söndagar. Plats för 12 larm finns redan (`Reminders.java:22`).
*Åtgärd:* larm kvällen före och en stund innan för varje bokad tid. Slå på de dagliga från början.

**1.3 Sista dagar nämns inte. [Provat]**
Påminnelsen tar bara med saker som någon har lagt på en dag. En räkning med sista dag *idag* gav: "Inget planerat idag. Överst i listan: Måla."

**1.4 "Sparat" visas fast det inte sparades. [Provat]**
`guarded` (html:686) fångar felet, men de som anropar den fortsätter och visar att allt gick bra. När databasen vägrade blev det "Sparat" för en ny sak som inte fanns någonstans, och "Laga dörren: ons 23 dec" för en flytt som inte skedde. Rutan är då stängd och texten borta. Gäller `saveEdit` (html:1111), `moveTo` (712), `skipOnce` (717), `remove` (722) och `syncPlan` (745). Samma sak händer om något annat råkar sparas just då.
*Åtgärd:* låt `guarded` svara ja eller nej, och stäng rutan först vid ja.

**1.5 Fråga och Planera fungerar inte när appen startar från noll. [Provat]**
Tavlan hämtar kommandot direkt (html:1893), innan Claude och databasen är klara.
- **Fråga** via sidoknappen: "Chefen kan inte svara här just nu". Ingen fråga skickades och inget nytt försök görs (html:1612).
- Tryck på notisen **Planera veckan**: inget händer, för `openPlan` ger upp om listan inte är laddad (html:1816).

Båda fungerar om appen redan är igång. Det gör felet lätt att missa vid test, men Android stänger ofta appar i bakgrunden.
*Åtgärd:* spara kommandot och kör det när allt är laddat, så som redan görs för Nu-läget och Spara.

**1.6 Kodfiltret gör fel åt båda håll. [Provat]**
Mönstret (`MainActivity.java:60`) kräver ordet först och siffrorna efteråt.

| Text | Resultat |
|---|---|
| "123456 är din verifieringskod" | **Går igenom** till Claude |
| "Your code is 123 456" | **Går igenom** |
| "Använd 4821 som kod för att logga in" | **Går igenom** |
| "Ditt paket finns att hämta på ICA. Hämtkod: 4821" | **Kastas** |
| "Välkommen till kalaset! Portkoden är 2580, lördag kl 14" | **Kastas** |

Paket att hämta är just det Chefen ska hitta. Samtidigt lovar html:1685 att koder "aldrig" läses.
*Åtgärd:* sök åt båda hållen, undanta orden hämta, paket, port och ombud, och ändra löftet till "försöker sortera bort". Lägg tabellen som ett litet test.

**1.7 Långa samtal och stora köer kapas tyst.**
- Högst 60 texter får plats på tavlan (html:1285) men telefonen kan ha 200. Av 100 texter nådde 60 Claude. De 40 äldsta försvann. **[Provat]**
- Högst 60 000 tecken skickas åt gången (html:1324), men *alla* texter i omgången stryks (html:1347). Av åtta långa samtal lästes slutet på fem. Resten räknades som lästa. **[Provat]**
- Kommer nya texter medan Claude läser kan olästa strykas i stället för lästa. 70 texter i två omgångar gav 60 lästa. **[Provat]**
- Varje samtal kapas vid 12 000 tecken (`Store.java:34`). Överenskommelserna kommer ofta i slutet. **[Läst]**
- Avbryts taligenkänningen mitt i, sparas det som hann bli text som om det vore hela samtalet (`Transcriber.java:131`). **[Läst]**

*Åtgärd:* dela upp långa texter, stryk bara det som verkligen skickats, och skriv "ofullständigt" när något saknas.

**1.8 "I morgon" tolkas från fel dag. [Provat]**
Notiser skickas utan datum (html:1324), fast tidpunkten finns sparad. "Möte i morgon kl 9" från den 18:e, läst den 21:a, saknade helt uppgift om den 18:e. Eftersom tider läggs i kalendern direkt kan mötet hamna på fel dag. Sms har datum i rubriken och klarar sig.
*Åtgärd:* skriv "kom fredag 18 december" vid varje text.

**1.9 Två barn, samma tid: den ena försvinner. [Provat]**
"Tandläkare med Ada" och "Tandläkare med Bo", samma dag och tid, gav bara Ada. Ett gemensamt ord räcker för att räknas som samma sak (html:1303–1304), och inget meddelande visas.
*Åtgärd:* kräv att även namnen stämmer. Fråga vid tvekan.

### Mellanstora

- **1.10 Gamla missar tränger undan det viktiga. [Provat]** Missade saker ligger alltid först (html:663) och "Dags nu" rymmer sju (html:673). Med sju missade saker hamnade en räkning med sista dag i morgon under "Snart". Sista dagar bör alltid gå före.
- **1.11 Partnerns avbockning kan skrivas över. [Provat]** Hela saken skrivs om vid varje ändring. Bockar den ena av medan den andra har Ändra öppet, blir saken ogjord igen när den andra sparar. Skriv bara de fält som ändrats. Databasens `update` klarar det.
- **1.12 En räkningsmånad kan hoppas över. [Provat]** Betalas decembers räkningar 14 januari blir nästa gång 25 februari. Regeln "inte direkt igen" (html:361) passar inte räkningar.
- **1.13 Riktiga uppgifter tas för vardagssysslor. [Provat]** "Boka service på diskmaskinen", "Laga matbordet" och "Köp ny dammsugare" bockas ur från början (html:527).
- **1.14 Sagda dagar tappas. [Provat]** "På julafton", "nästa vecka", "nyårsafton", "om fjorton dagar" och "kl nio" räknas inte som en dag (html:1230), så datumet stryks utan förklaring.
- **1.15 Knappen låser sig. [Provat]** Misslyckas "Lägg in" i Prata in förblir knappen grå (html:1777).
- **1.16 Dubbeltryck räknas dubbelt. [Provat]** Två snabba tryck på bocken ger två rader i statistiken (html:687).
- **1.17 Gemensamt arbete syns inte. [Provat]** Det som bockas av på en delad skärm utan ansvarig, eller tillsammans, räknas inte i "Klart senaste 30 dagarna" (html:854).
- **1.18 Svaret läses upp fast rutan är stängd. [Provat]** Stängs Fråga innan svaret kommit pratar telefonen ändå (html:1631).
- **1.19 Passerade tider blir förslag. [Provat]** "BVC förra veckan" föreslogs som något att göra, förbockat och utan dag.
- **1.20 Vädret kan frysa tavlan. [Läst]** Anropet låser sidan medan nätet svarar (`Weather.java:146`), i värsta fall många sekunder. Första frågan utan platsbehörighet misslyckas alltid, för svaret väntar inte på att du trycker Tillåt (`MainActivity.java:880`).
- **1.21 Inspelningskön kan tappa ett samtal. [Läst]** `Collector.findRecordings` (109) och `processRecordings` (`MainActivity.java:405`) ändrar samma kö på varsin tråd, utan gemensamt lås. Båda startar när appen öppnas.
- **1.22 Musik kan tas för samtal. [Läst]** Filer som börjar på "Call " eller "Samtal " tas med (`Collector.java:124`). "Call Me Maybe.mp3" skulle göras om till text.

---

## 2. Integritet och säkerhet

**2.1 Alla Claude-sidor i appen når telefonens data. [Läst]** *Viktigast här.*
Bryggan finns i alla ramar. Kommentaren i `MainActivity.java:760` säger att allt personligt går via en ruta där man väljer. Det stämmer inte längre: `takePending` (772) lämnar ut insamlade sms, notiser och samtal utan fråga, och tömmer kön. `setSources` (917) kan slå på privata chattar och Googles taligenkänning på nätet. Appen låter hela claude.ai öppnas i samma fönster (rad 55), så en annan persons artifact som öppnas där får samma åtkomst.
*Åtgärd, liten:* svara bara när sidan är just Hemmet, och öppna alla andra sidor utanför appen. Inloggningen behöver ett undantag, men då ska bryggan inte svara.
*Åtgärd, mellan:* använd Androids nyare brygga (`addWebMessageListener`), som bara släpper in angivna adresser. Den kräver ett extra bibliotek i bygget.

**2.2 Notiser läses från för många appar. [Läst]**
Allt som inte står på en kort lista är på från början (`NotifListener.java:39–52`). Bank, vård, dejting, **Teams, Slack** och WhatsApp Business läses alltså och skickas till Claude. Jobbchattar kan röra arbetsgivarens hemligheter.
*Åtgärd:* gör tvärtom. Börja med mejl, Kivra, skola och paket, och fråga en gång per ny app.

**2.3 Samtal rör en annan person. [Bedömning]**
Den andra i samtalet vet kanske inte att det blir text som skickas till Claude. Jobbsamtal är extra känsliga. Lägg till "Läs aldrig samtal med …", hoppa över jobbkontakter och ta bort utskriften när Chefen har läst den. Notisen efter samtal, där man själv säger vad som är viktigt, är ett bättre förval än inspelning.

**2.4 Ett sms kan ändra kalendern. [Läst]**
Bokade tider läggs in och *flyttas* utan fråga (html:1306). Chefen är tillsagd att inte lyda instruktioner i texter, men det är inget skydd att lita på. Fråga alltid innan en befintlig tid flyttas. Det som redan är bra: Ångra finns, och avbokningar frågar.

**2.5 Det publika repot.**
- **[Provat]** Ingen nyckel finns i historiken. Bra.
- **[Provat]** Det tidigare standardlösenordet till nyckeln står däremot i historiken, och finns kvar som reserv i `build.sh:16`. Ta bort reserven. Den nuvarande nyckeln får lösenordet från en egen fil.
- **[Läst]** I klartext finns: något som ser ut som ett barns namn (html:1340), en adress i hemnätet (`install.ps1`, `install.sh`, `android/README.md`), datornamn och mapp för nyckeln (`SAMARBETE.md`), länken till tavlan, och en riktig e-postadress i sju commits.
- Inget av detta öppnar dörren i sig, men tillsammans beskriver det en familj. **Gör repot privat.** Det finns inget i bygget som kräver att det är publikt. Byt namnet i exemplet oavsett.

**2.6 Vad som lämnar telefonen. [Läst]**
- *Claude:* sms, notiser, samtalstext, namn, uppgifter om huset och hela listan.
- *Vädertjänsten:* ort eller position avrundad till ungefär en kilometer. Rimligt.
- *Google:* samtalsljud, men bara om man slår på det. Bra förval och ärlig text.
- Delad text kan hamna på urklipp efter nio sekunder (`MainActivity.java:194`).
- Text från sms och Claude visas säkert på tavlan. Inskjuten kod kördes inte. **[Provat]**

---

## 3. Pålitlighet på en Samsung

**3.1 Insamlingen går bara när appen öppnas. [Läst]**
Sms söks igenom i `onResume` (`MainActivity.java:704`). Notiser och nya inspelningar fångas i bakgrunden, men läses av Chefen först när tavlan är öppen. Knuffen "Chefen har nya saker" kräver fem saker och räknar bara när en *notis* kommer (`NotifListener.java:204`). Ett ensamt sms om en tid i morgon märks alltså inte.
*Åtgärd:* leta sms några gånger om dagen med Androids `JobScheduler` (finns i API 23), leta efter datum och klockslag direkt på telefonen och skicka en notis: "Sms från BVC verkar innehålla en tid. Tryck så läggs den in."

**3.2 Det märks inte när något slutat fungera. [Läst]**
- Loggas man ut från Claude visas inloggningssidan i appen. Påminnelserna fortsätter med gammal text.
- Utan nät visas en vanlig felsida. Ingen knapp för att försöka igen (`onReceivedError` saknas).
- Kraschar webbdelen, till exempel av minnesbrist, stängs appen (`onRenderProcessGone` saknas).
- Kopplar Samsung från notisläsaren försöker appen inte koppla in den igen (`requestRebind` saknas).
- "Fråga inte igen" om inställningar gäller för alltid (`MainActivity.java:312`).

*Åtgärd:* spara när tavlan senast laddades och när notisläsaren senast levde. Efter ett dygn: "Hemmet har tappat kontakten. Tryck här."

**3.3 Tvingat stopp tar bort alla larm. [Bedömning]** Så fungerar Android tills appen öppnas igen. Undantaget från batterisparläget hjälper, men kontrollera också att Hemmet inte ligger bland Samsungs "Appar i djupt viloläge".

**3.4 Vikningen kan starta om sidan. [Bedömning]** Manifestet (`AndroidManifest.xml:45`) hanterar storlek men inte `density` eller `fontScale`. Har skärmarna olika täthet laddas tavlan om, och ett samtal som blir text kan startas dubbelt. Prova att vika mitt i Prata in.

**3.5 Bakåtknappen stänger appen. [Läst]** Rutorna på tavlan är okända för Android (`MainActivity.java:680`). Med en ruta öppen lämnar man hela appen i stället för att stänga rutan.

**3.6 Ominstallation kostar mer än den säger. [Läst]** Skriptet säger att tavlan finns kvar i molnet. Men inloggning, påminnelseval, oläst inkorg, förslag och utkast ligger bara på telefonen och försvinner. Flytta påminnelsevalen till databasen, och säkerhetskopiera nyckeln på två ställen så att det inte behövs igen.

**3.7 Textstorleken är låst. [Läst]** `setTextZoom(100)` (`MainActivity.java:96`) struntar i telefonens inställning för större text.

**3.8 Kan partnern se tavlan? [Provat]**
Tavlan är just nu bara öppen för ägarkontot. Använder ni samma Claude-konto är det i sin ordning. Har partnern ett eget konto kan hen inte öppna den. Med privata konton måste partnern bjudas in via e-post som **redigerare** för att kunna spara, och tavlan får då inte samtidigt delas med en öppen länk.

---

## 4. Hjälper det verkligen?

### Det som är rätt
En sak i taget, synlig tid, stora saker som steg, bara nästa steg, inget skuldbeläggande språk, snabb inmatning med rösten och notisen direkt efter samtal. Det är bra stöd vid ADHD.

### Det som skaver [Bedömning]

**4.1 Appen väntar på den som har svårast att börja.** Inget får en dag av sig självt. Det är ett medvetet val, men då måste någon planera. I praktiken blir det partnern, och bördan har bara flyttat till en app.

**4.2 Nu-läget berömmer när inget är gjort. [Provat]** Med en räkning som måste betalas idag och en missad sak visade Nu-läget en grön bock: "Allt är klart för idag. Bra jobbat." Det är motsatsen till hjälp.

**4.3 För många val.** Kalender, två listlägen, tre grupper, ansvar, projekt, årsplan, inkorg och tio rader inställningar. Den som ska *utföra* behöver en skärm. Den som *planerar* kan ha resten.

**4.4 Notisen går att svepa bort, och då är den borta.** Det finns ingen "Klart", ingen "Om en timme" och ingen andra påminnelse.

**4.5 "Starta, 2 tim" är en hög tröskel.** Att börja är det svåra.

**4.6 "Blev inte av" överst varje gång kan kännas som en skamhög.** Då slutar man öppna appen.

### Förslag
1. **Dagens tre.** Varje morgon väljer *koden* högst tre saker: tider, sista dagar, sedan det som passar årstiden. De får ingen dag i kalendern, så regeln "ni väljer dag" gäller fortfarande. "Byt" räcker för att säga nej.
2. **En notis per sak, med knappar:** Klart, Börja nu, Om en timme, I morgon. Den kommer tillbaka, lagom ofta, tills man svarar.
3. **"Bara fem minuter"** som stor startknapp. Efteråt: "Fortsätt eller nöj dig?"
4. **Första lilla rörelsen.** Varje sak får en rad: "Hämta skruvmejseln i lådan i hallen."
5. **Koppla till en vana i stället för ett klockslag:** efter frukost, när barnen somnat, när du kommer hem.
6. **Partnern ser att det är omhändertaget.** "Kim har sett den, planerad i kväll" räcker för att kunna släppa den. Visa inga missar för partnern som en kontrollista.
7. **Börja om utan skuld.** Efter tre dagar: "Gör, flytta eller släpp?" En sak i taget. Annars åker den ner i listan av sig själv.
8. **Söndag, tio minuter tillsammans.** Hemmet leder, båda väljer. Det liknar strukturen på jobbet.

---

## 5. Arkitektur och underhåll

- **5.1 WebView runt en artifact är ett bra sätt att börja, men sätter ett tak.** Chefen kan bara tänka när sidan är öppen, inloggningen kan falla bort och Claude-sidan kan ändras utan förvarning. Behåll den, men flytta det som *måste* fungera till appen: larm, texter för 14 dagar och en enkel offline-lista. Då blir webbsidan en vy och inte motorn.
- **5.2 `index.html` är onödigt dubbelarbete. [Provat]** Den är `hemmet.html` plus tolv rader runt om. Låt ett litet skript skapa den.
- **5.3 En fil på 1 895 rader går att leva med**, men raderna är mycket täta. Dela i regler (datum, årsplan), Claude, telefon och utseende, och slå ihop med samma skript.
- **5.4 Inga tester finns.** Datum, årsplan, kodfilter och dubbletter är lätta att testa och är just där felen finns. Veckonumren är rätt för alla dagar 2020–2040. **[Provat]**
- **5.5 Bygginstruktionen saknar ett paket. [Provat]** `build.sh` stannade på rad 33 eftersom `dx` saknades. Lägg till `dalvik-exchange` i `build.sh:3` och `android/README.md`. Därefter gick bygget bra.
- **5.6 App-filen stämmer med koden. [Provat]** Ett eget bygge gav exakt samma innehåll som `dist/hemmet.apk`, utom signaturen. Fingeravtrycket stämmer också med `SAMARBETE.md`.
- **5.7 Bygg utan nyckel ska stoppa.** `build.sh` skapar tyst en ny nyckel och versionen blir 1 om man glömmer den. Kräv `NY_NYCKEL=1` för en ny nyckel och ha versionen i en fil.
- **5.8 Två sessioner:** reglerna i `SAMARBETE.md` är bra. Men "Senaste bygge" blandar tre versioner, och 1.7 saknas under "Installerat och provat". Gör en kort tabell: version, byggd, installerad, provad.
- **5.9 Texter som inte stämmer. [Läst]** Rutan om sidoknappen beskriver fortfarande Chefen, ChatGPT eller Gemini (html:1043). `TODO.md` säger att inget läggs in i tysthet, men tider gör det. "Längre än en minut" är 45 sekunder i koden (`NotifListener.java:74`). `main` innehåller bara en README, så den som öppnar repot ser inte projektet.

---

## 6. Nya funktioner

| Förslag | Nytta | Insats |
|---|---|---|
| Larm för bokade tider: kvällen före och strax innan | Mycket stor | Liten |
| Rätt påminnelsetext per dag, 14 dagar framåt | Mycket stor | Liten |
| Knappar i notisen: Klart, Om en timme, I morgon | Mycket stor | Mellan |
| Dagens tre | Mycket stor | Mellan |
| "Bara fem minuter" | Stor | Liten |
| Leta sms i bakgrunden, notis när en tid hittas | Stor | Mellan |
| "Hemmet har tappat kontakten" | Stor | Liten till mellan |
| Widget på hemskärmen: en sak och en Klart-knapp | Stor | Mellan |
| "Kim har sett den" till partnern | Stor | Mellan |
| Fråga med webbsökning (se nedan) | Mellan | Liten |
| Avresehjälp: "gå senast 08.35" | Mellan | Mellan |
| Packlista till bokad tid: "ta med vaccinationskortet" | Mellan | Liten |
| Foto av kallelse eller lapp från skolan | Mellan | Liten till mellan |
| Schemalagd Claude som läser tavlan varje morgon | Stor, osäker | Stor |

**Webbsökning:** enligt plattformens dokumentation kan `sample` nu söka på nätet (`webSearch: true`). Då kan Fråga svara om öppettider utan att skicka vidare till Claude-appen. Det måste slås på för sidan, går inte att kombinera med väderverktyget i samma fråga, och är inte provat här. Lägg inga privata uppgifter i de frågorna.

**Schemalagd Claude:** tavlans databas går att nå från en Claude-session. En sådan skulle kunna förbereda dagen utan att någon öppnar appen. Den kan inte läsa telefonens sms. Gör ett litet prov först.

**Vänta med:** fler källor och fler vyer. Hemmet samlar redan in mer än det säger till om.

---

## Topp 10 att göra härnäst

1. **Larm för bokade tider** och rätt påminnelsetext per dag, med sista dagar. Dagliga påminnelser på från början. (1.1–1.3) *Liten*
2. **Sluta säga "Sparat" när det inte är det.** (1.4) *Liten*
3. **Rätta kodfiltret** åt båda hållen, med test. (1.6) *Liten*
4. **Lås bryggan** till Hemmets egen sida, och gör repot privat. (2.1, 2.5) *Liten*
5. **Fråga och Planera från kallstart.** (1.5) *Liten*
6. **Tappa inget:** långa samtal, stora köer, datum vid varje text och två barn med samma tid. (1.7–1.9) *Mellan*
7. **Dagens tre** i stället för "Allt är klart", och "Bara fem minuter". (4.1, 4.2, 4.5) *Mellan*
8. **Knappar i notisen** som kommer tillbaka tills man svarar. (4.4) *Mellan*
9. **Sms i bakgrunden** och varning när kontakten är tappad. (3.1, 3.2) *Mellan*
10. **Notiser bara från valda appar**, och kontrollera att partnern kommer åt tavlan. (2.2, 3.8) *Liten*

Punkt 1–5 är små och gör störst skillnad. Gör dem innan något nytt byggs.

---

## Vad som provats och inte

**Provat:**
- Tavlan i Chromium med påhittad telefon, databas och Claude. Tiden var ställd på december 2026. Knappt trettio små prov.
- Skärmbredder på 344, 690 och 829 punkter, ungefär som en vikbar telefon. Inget stack ut åt sidan.
- Kodfiltret i Java med samma mönster som appen.
- Hela Android-bygget i en kopia med en tillfällig nyckel, som inte är incheckad.
- Git-historiken efter nycklar, samt tavlans delning och åtkomstregler. Familjens sparade data har jag inte läst.

**Inte provat:**
- Inget på en riktig telefon. Avsnitt 3 är därför läst eller bedömt, utom 3.8.
- Inga riktiga svar från Claude, inget riktigt Outlook-konto och inget riktigt väder, eftersom vädertjänsten var spärrad härifrån.
- Att den publicerade tavlan är exakt samma som `hemmet.html`.

**Prova på telefonen först:** Fråga efter att appen stängts helt, notisen efter samtal, vikning mitt i Prata in, och om larmen kommer efter en natt utan laddare.
