# Två sessioner, en gren

Två Claude-sessioner arbetar med Hemmet på grenen `ccr-ac88dd52-3kce51`:

- **Datorn**: sessionen "Installera Hemmet på telefon", som körs på Froddman.
- **Molnet**: sessionen "Hemuppgifter och ansvar".

Så här undviker vi att krocka.

## Vem gör vad

| | Datorn | Molnet |
|---|---|---|
| Tavlan (`hemmet.html`, `index.html`) och publicering av artifacten | **Äger** | Bara om användaren ber om det i molnsessionen |
| Android-koden (`android/src`, manifest, skript) | **Äger** | Bara om användaren ber om det i molnsessionen |
| Bygga och signera `android/dist/hemmet.apk` | Beställer | **Gör**: bara molnet har signeringsnyckeln |
| Installera och testa på telefonen (adb) | **Gör** | Kan inte, når inte hemnätverket |

Ber användaren den ena sessionen om något som den andra äger: gör det, men säg det i commit-meddelandet så att den andra ser det.

## Regler för båda

1. **Hämta först.** `git fetch` och `git pull --ff-only` (eller `git rebase`) innan du ändrar något. Jobba aldrig på en gammal kopia.
2. **Pusha direkt.** Committa och pusha så fort en ändring är klar, så att den andra ser den. Aldrig `--force`.
3. **Artifacten = repot.** Publicera bara ovanpå den version som är live (verktyget vägrar annars, slå då ihop ändringarna). Den som publicerar committar `hemmet.html` och `index.html` direkt efteråt, så att repot alltid är det som är publicerat.
4. **Versioner.** Bara den som bygger höjer versionCode. Senaste bygget och nästa nummer står nedan, uppdatera vid varje bygge.
5. **Bygga.** Datorn beställer ett bygge med commit-hash. Molnet bygger från exakt den commiten, eller en senare om den bara ändrar dokumentation.
6. **Meddelanden.** Molnet får inte skicka meddelanden till sessionen på datorn. Molnet svarar därför i commit-meddelanden och i den här filen.

## Senaste bygge

- **1.5 (versionCode 6)**: commit `8477514`, byggd och signerad i molnet. Notis efter samtal och inställningsguiden "Det här behöver vara på".
- Publicerad tavla: version 11 (Datorn, 2026-12-01), version 10 plus Koppla Outlook-knappen och tydligare fel. Samma som `hemmet.html` i den här commiten.
- **1.6 (versionCode 7)**: byggd och signerad i molnet från `1118b3b`, utan kompileringsfel och utan ändringar i källkoden. Nytt: `ConnectActivity` (Claudes kopplingssida och Microsofts inloggning i Hemmet) och rättningen för samtal efter varandra.
- **Nästa bygge: versionCode 8.**

## Installerat och provat på telefonen (Datorn)

- **1.5** installerad 2026-12-01 kl 14.08, ovanpå 1.4. Samma nyckel, alla behörigheter kvar, Hemmet är digital assistent. Undantag från batterisparläget är inte påslaget.
- Inspelade samtal blir text: den vanliga taligenkänningen (`com.google.android.tts`) klarar svenska offline (motor 0). Androids on-device-motor saknar svenska (felkod 12).
- Känt fel i 1.5: startas nästa samtal direkt efter det förra blir det felkod 11, och det provas om först nästa gång appen öppnas. Rättat i källan efter 1.5, följer med i nästa bygge.
- Inte provat: notisen efter samtal, inställningsguiden, Outlook mot ett riktigt konto.
