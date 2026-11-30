# Hemmet

En delad hushållstavla för två, gjord för ett hem där den ena personen har ADHD.

Grundidén: det är tavlan som säger vad som ska göras, inte partnern. Då slipper den ena tjata och den andra slipper bli tillsagd.

## Så funkar den

- **Idag**: dina sysslor, de fria sysslorna som vem som helst kan ta, och vad den andra har idag.
- **Säg allt du tänker på**: prata eller skriv huller om buller i rutan högst upp. Chefen gör om det till sysslor som alltid går att göra klart i ett svep: stora saker ("göra klart förrådet") blir projekt med steg, och saker som pågår hela tiden ("städa") blir konkreta återkommande sysslor. Ett projekt visar bara nästa steg på tavlan.
- **Fria att ta**: sysslor utan ägare. Den som tar en sådan får det räknat som initiativ.
- **Återkommande**: sysslor som "varje vecka" dyker upp igen av sig själva när de bockas av.
- **Chefen**: en AI som vet vad ett hus med barn kräver. Ni trycker i vad ni har (krypgrund, värmepump, altan, barnens åldrar …) och chefen lägger in en underhållsplan för året, delar upp projekt i små steg (gärna från ett foto) och håller veckomöte där de fria sysslorna fördelas rättvist. Snabbinmatningen sorteras också automatiskt.
- **Balans**: uppskattade minuter per person och vecka. Då syns även det som annars är osynligt, som trädgård och garage.

## Filer

- `hemmet.html`: källan som publiceras som delad Claude-artifact (data sparas i artifactens databas och syns för båda).
- `index.html`: samma app som vanlig webbsida. Utan Claude sparas listan bara lokalt i webbläsaren, till exempel på en gemensam iPad på kylskåpet.

## Android-app

`android/` innehåller en liten Android-app som visar tavlan och låter Chefen läsa sms och kalender som du väljer, ta emot delade mejl och samtalsutskrifter, påminna om dagens sysslor och läsa upp. Se `android/README.md`.

Tavlan har också ett **Nu-läge**: en sak i taget, med klocka, dagsperiod och en tidtagare som visar hur mycket tid som är kvar.
