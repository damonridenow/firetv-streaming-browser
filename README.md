# Streaming Browser per Fire TV

Browser a scheda singola per Amazon Fire TV Stick, pensato per lo streaming e usabile interamente col telecomando.
Si apre sempre sulla pagina iniziale che imposti tu. Non ha barra degli indirizzi, preferiti, cronologia né schede.

## Comandi del telecomando

| Tasto | Azione |
|---|---|
| Frecce | Muovono il cursore (tenendo premuto accelera). Al bordo dello schermo la pagina scorre |
| OK (centrale) | Clic. Su un campo di testo si apre la tastiera |
| OK tenuto premuto, oppure ≡ (Menu) | Menu: pagina iniziale, ricarica, imposta pagina iniziale, versione desktop/mobile, esci |
| Indietro | Pagina precedente. Sulla prima pagina premilo due volte per uscire |
| ⏯ / ⏪ / ⏩ | Play/pausa, -10 s, +10 s sul video della pagina |

**A schermo intero:** ◀ ▶ = -10 s / +10 s, OK = play/pausa, Indietro = esci dallo schermo intero.

Il cursore sparisce dopo 5 secondi di inattività e ricompare quando premi una freccia.

## Pagina iniziale

- Al primo avvio l'app chiede l'indirizzo, per esempio `raiplay.it`.
- Per cambiarlo: Menu → *Imposta pagina iniziale…*. Puoi scriverlo oppure scegliere **Usa pagina attuale**, che salva la pagina che stai guardando senza dover digitare.

## Compilazione

L'APK si compila da solo con GitHub Actions a ogni push su `main` (`.github/workflows/build.yml`).
In locale: apri la cartella in Android Studio, oppure esegui `./gradlew assembleRelease`.

## Note

- Il motore è il WebView di sistema di Fire OS (basato su Chromium).
- I siti con DRM, come Netflix, Prime Video e Disney+, di solito non funzionano dentro un WebView: per quelli usa le app ufficiali.
- Requisiti: Fire OS 5 o successivo (Android 5.1+).
