# Impara il copione – compilare l'APK con GitHub (senza Android Studio)

App Android che legge un copione in PDF (`PERSONAGGIO: battuta (azione)`), ti fa scegliere il
personaggio e fa recitare le altre parti alla voce sintetica di Android.

Non serve installare niente sul computer: GitHub compila l'app nel cloud e ti dà un file **APK**
da installare sul telefono.

---

## Parte 1 – Mettere il progetto su GitHub

1. **Crea un account** gratuito su https://github.com (se non ce l'hai).
2. Clicca **+ → New repository**.
   - Nome: `copione`
   - Visibilità: **Private** (solo tu lo vedi; per scaricare l'APK dovrai essere collegato al tuo account)
   - **Non** spuntare "Add a README" né altri file.
   - Clicca **Create repository**.
3. Nella pagina del repository vuoto clicca il link **"uploading an existing file"**.
4. **Estrai lo zip** `copione-app.zip` in una cartella del computer.
   Poi seleziona **tutto il contenuto** della cartella (non lo zip, non la cartella esterna) e
   **trascinalo** nella pagina di GitHub. Devono comparire le cartelle `app` e `.github`
   e i file `build.gradle.kts`, `settings.gradle.kts`, ecc.
5. In fondo clicca **Commit changes**.

> **Se la cartella `.github` non compare** (su Mac e Linux le cartelle che iniziano con il punto sono
> nascoste; su Mac si mostrano con `Cmd + Shift + .`): non è un problema, crea il file a mano.
> Nel repository clicca **Add file → Create new file**, nel campo del nome scrivi esattamente
> `.github/workflows/build.yml` (i `/` creano le cartelle), incolla dentro il contenuto del file
> `build.yml` che ti ho allegato e premi **Commit changes**.

### Alternativa con Git da terminale
```bash
cd copione-app
git init -b main
git add .
git commit -m "Primo commit"
git remote add origin https://github.com/TUO_UTENTE/copione.git
git push -u origin main
```

---

## Parte 2 – La compilazione parte da sola

1. Apri il tab **Actions** del repository. Dopo il commit trovi una esecuzione chiamata
   **"Compila APK"** con un pallino giallo (in corso).
2. Aspetta il **segno di spunta verde**. La prima volta ci vogliono diversi minuti perché
   vengono scaricate tutte le librerie; le volte successive è più veloce.
3. Se non parte da sola: tab **Actions → Compila APK → Run workflow**.
   Se GitHub chiede di abilitare i workflow, conferma.

### Se la build diventa rossa
Clicca sull'esecuzione fallita, poi sul passaggio con la ❌ (di solito "Compila l'APK") e copia le
ultime righe del log, quelle con `e: ...` o `error:`. Incollale nella chat con me e ti correggo il codice.

Se l'errore riguarda i permessi di pubblicazione della Release:
**Settings → Actions → General → Workflow permissions → Read and write permissions → Save**,
poi rilancia la build con **Run workflow**.

---

## Parte 3 – Scaricare e installare l'APK sul telefono

1. Dal telefono apri il repository su GitHub (browser, con il tuo login).
2. Nella colonna a destra clicca **Releases → Ultima versione** e poi, sotto **Assets**, tocca
   **`copione.apk`** per scaricarlo.
   (In alternativa: Actions → esecuzione verde → sezione **Artifacts** → `copione-apk`; arriva come zip.)
3. Apri il file scaricato. Android chiederà di **consentire l'installazione da questa fonte**
   (per il browser che stai usando): attivalo.
4. Se compare l'avviso di Play Protect ("app non verificata" / "app sconosciuta"), scegli
   **Installa comunque**. È normale: l'APK è di debug, firmato con la chiave di prova e non
   proviene dal Play Store.

---

## Parte 4 – Primo utilizzo

1. Apri **Impara il copione** → **Scegli PDF** e seleziona il copione.
2. Scegli il tuo personaggio (sono ordinati per numero di battute).
3. **Avvia la prova**: le altre battute sono lette ad alta voce, ognuno con un tono diverso.
   Quando tocca a te l'app si ferma: dì la battuta e tocca **Fatto, avanti**.
   **Suggerimento** mostra la tua battuta; toccare una battuta nella lista ti porta lì.

**Se compare "Voce italiana non disponibile":** Impostazioni → Gestione generale (o Sistema) →
Sintesi vocale → scarica i dati della voce italiana.

**Se compare "Non ho trovato battute":** il PDF potrebbe essere una scansione (immagine). Prova a
selezionare del testo nel PDF dal computer: se non ci riesci, serve l'OCR e possiamo aggiungerlo.

---

## Modificare l'app in seguito
Per cambiare il codice non serve nessun programma: apri un file nel repository su GitHub
(es. `app/src/main/java/it/tuoprogetto/copione/MainActivity.kt`), clicca la matita ✏️, modifica,
**Commit changes**. La compilazione riparte da sola e l'APK nella Release viene sostituito.

## Cosa c'è nel progetto
```
.github/workflows/build.yml     compilazione automatica + pubblicazione APK
app/build.gradle.kts            dipendenze (Compose, PDFBox, ...)
app/src/main/AndroidManifest.xml
app/src/main/java/it/tuoprogetto/copione/
    ScriptParser.kt             legge il formato PERSONAGGIO: testo (azione)
    PdfTextExtractor.kt         estrae il testo dal PDF
    SpeechPlayer.kt             sintetizzatore vocale
    RehearsalViewModel.kt       logica della prova a battute
    MainActivity.kt             schermate: importa, scegli personaggio, prova
app/src/test/.../ScriptParserTest.kt   test del parser
```
