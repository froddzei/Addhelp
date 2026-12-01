# Hemmet

En delad kalender för ansvaret i ett hem, gjord för två där den ena personen har ADHD.

Grundidén: det är kalendern som säger vad som ska göras, inte partnern. Då slipper den ena tjata och den andra slipper bli tillsagd.

Vardagssysslor (disk, tvätt, dammsugning) hör inte hit. Det här är för allt som någon behöver ta ansvar för: underhåll, projekt, tider och papper.

## Så funkar den

- **Kalender**: fyra veckor, måndag till söndag, med den här veckan överst och idag markerad. Här ligger bara det ni själva har lagt ut, och bokade tider.
- **Att göra**: listan med allt som saknar dag, i tre grupper: Dags nu (högst sju), Snart och Senare. Ordningen kommer av när saken bör göras. Dra en sak till en dag (håll in den först på pekskärm), eller tryck på den och sedan på dagen. Det som inte blev av hamnar överst i listan igen. På en liggande iPad eller dator ligger listan bredvid kalendern.
- **Planera veckan**: en sak i taget, välj dag eller hoppa över. Påminner en gång i veckan, och går att stänga av per skärm.
- **Inga förifyllda datum**: varken årsplanen eller Chefen får lägga ut något på en dag. Undantaget är bokade tider i sms, mejl och samtal, och dagar som någon säger högt. Det kontrolleras i koden (`SAID`, `normTask`, `bookFromText`), inte bara i frågan till Chefen.
- **Ansvar**: vem som ser till vad (huset, garaget, trädgården, bilarna …), projekt med steg, och hela året månad för månad.
- **Årsplanen**: byggs av vad som finns i huset. Varje sak dyker upp i listan när det är rätt årstid, till exempel hängrännor i maj och november. Allt smått samlas i **Husrundan** en gång i månaden. Planen ligger i `hemmet.html` (`CAT` och `ROUND`), inte hos AI:n. Fasta id:n gör att inget kan läggas in dubbelt.
- **Prata in**: prata så länge du vill och ta pauser. Inget skickas förrän du trycker Klar. Chefen (Claude) gör saker av det du sa, frågar om något är oklart och visar ett förslag innan något läggs in.
- **Inkorg**: det Chefen har hittat i sms, mejl och samtal. Bokade tider läggs i kalendern direkt, med Ångra. En påminnelse om samma tid ger ingen dubblett, en ombokning flyttar tiden. Allt annat är förslag.
- **Kugghjulet**: allt man ställer in en gång: vem som använder skärmen (eller att den är delad), huset och familjen, påminnelser, sidoknappen och vad Chefen läser.
- **Nu-läget**: en sak i taget, med klocka och tidtagare.

## Filer

- `hemmet.html`: källan som publiceras som Claude-artifact. Data ligger i artifactens databas (`saker`, `weeks`, `hem/settings`, `hem/profile`). Samlingen `tasks` är den gamla listan från före kalendern och används inte längre.
- `index.html`: samma app som vanlig webbsida. Utan Claude sparas allt bara i webbläsaren.

## Android-app

`android/` innehåller en liten Android-app som visar kalendern och låter Chefen läsa sms och kalender som du väljer, ta emot delade mejl och samtalsutskrifter, påminna och läsa upp. Se `android/README.md`.
