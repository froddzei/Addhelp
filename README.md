# Hemmet

En delad kalender för ansvaret i ett hem, gjord för två där den ena personen har ADHD.

Grundidén: det är kalendern som säger vad som ska göras, inte partnern. Då slipper den ena tjata och den andra slipper bli tillsagd.

Vardagssysslor (disk, tvätt, dammsugning) hör inte hit. Det här är för allt som någon behöver ta ansvar för: underhåll, projekt, tider och papper.

## Så funkar den

- **Kalender**: fyra veckor, måndag till söndag, med den här veckan överst och idag markerad. Under kalendern står allt utskrivet dag för dag. Tryck på en dag för att se eller lägga till.
- **Ansvar**: vem som ser till vad (huset, garaget, trädgården, bilarna …), projekt med steg, och hela året månad för månad.
- **Årsplanen**: byggs av vad som finns i huset. Varje sak har rätt årstid och en fast dag, till exempel hängrännor i maj och november, på en lördag. Allt smått samlas i **Husrundan** första söndagen i månaden. Planen ligger i `hemmet.html` (`CAT` och `ROUND`), inte hos AI:n. Fasta id:n gör att inget kan läggas in dubbelt.
- **Prata in**: prata så länge du vill och ta pauser. Inget skickas förrän du trycker Klar. Chefen (Claude) gör saker av det du sa, frågar om något är oklart och visar ett förslag innan något läggs in.
- **Inkorg**: det Chefen har hittat i sms, mejl och samtal. Inget läggs in förrän du har valt.
- **Kugghjulet**: allt man ställer in en gång: vem du är, huset och familjen, fasta dagar, påminnelser och vad Chefen läser.
- **Nu-läget**: en sak i taget, med klocka och tidtagare.

## Filer

- `hemmet.html`: källan som publiceras som Claude-artifact. Data ligger i artifactens databas (`saker`, `weeks`, `hem/settings`, `hem/profile`). Samlingen `tasks` är den gamla listan från före kalendern och används inte längre.
- `index.html`: samma app som vanlig webbsida. Utan Claude sparas allt bara i webbläsaren.

## Android-app

`android/` innehåller en liten Android-app som visar kalendern och låter Chefen läsa sms och kalender som du väljer, ta emot delade mejl och samtalsutskrifter, påminna och läsa upp. Se `android/README.md`.
