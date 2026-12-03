# Streaming Browser per Fire TV

Browser a scheda singola per Amazon Fire TV Stick, pensato per lo streaming e usabile interamente col telecomando.
Si apre su una home con 8 riquadri dei tuoi siti. Non ha barra degli indirizzi, cronologia né schede.

## Home

All'avvio si apre una schermata con **8 riquadri**, uno per ogni sito salvato, ognuno con la sua icona.

| Tasto | Azione |
|---|---|
| Frecce | Scegli il riquadro |
| OK | Apri il sito (su un riquadro vuoto: aggiungi un sito) |
| OK tenuto premuto, oppure ≡ (Menu) | Apri, Rinomina, Cambia indirizzo, Sposta, Elimina |
| Indietro (due volte) | Esci |

**Per aggiungere un sito senza scrivere l'indirizzo:** aprilo, poi scegli Menu → *Aggiungi questa pagina alla home*.
**Per spostare un riquadro:** scegli *Sposta*, muovilo con le frecce e conferma con OK.

## Nei siti

| Tasto | Azione |
|---|---|
| Frecce | Muovono il cursore (tenendo premuto accelera). Al bordo dello schermo la pagina scorre, anche dentro i popup |
| OK (centrale) | Clic. Su un campo di testo si apre la tastiera |
| OK tenuto premuto, oppure ≡ (Menu) | Menu: torna alla home, ricarica, aggiungi alla home, versione desktop/mobile, esci |
| Indietro | Pagina precedente. Sulla prima pagina del sito torna alla home |
| Canale/Pagina su e giù | Scorre di una schermata |
| ⏯ / ⏪ / ⏩ | Play/pausa, -10 s, +10 s sul video della pagina |

**A schermo intero:** ◀ ▶ = -10 s / +10 s, OK = play/pausa, Indietro = esci dallo schermo intero.

Il cursore sparisce dopo 5 secondi di inattività e ricompare quando premi una freccia.

## Compilazione

L'APK si compila da solo con GitHub Actions a ogni push su `main` (`.github/workflows/build.yml`).
In locale: apri la cartella in Android Studio, oppure esegui `./gradlew assembleRelease`.

## Note

- Il motore è il WebView di sistema di Fire OS (basato su Chromium).
- I siti con DRM, come Netflix, Prime Video e Disney+, di solito non funzionano dentro un WebView: per quelli usa le app ufficiali.
- Requisiti: Fire OS 5 o successivo (Android 5.1+).
