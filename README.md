# Impara il copione – compilare l'APK con GitHub (senza Android Studio)

App Android che legge un copione (PDF o .txt, formato `PERSONAGGIO: battuta (azione)`), lo conserva
nella memoria del telefono, ti fa scegliere il personaggio e fa recitare le altre parti alla voce
sintetica di Android. Include l'**autoplay** e la modalità **Training**.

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

### Aggiornare l'app già installata
Da questa versione l'APK è firmato con una **chiave fissa** (`app/debug.keystore`): ogni nuova
versione si installa **sopra** la precedente, senza disinstallare e **senza perdere i copioni salvati**.
> Solo la **prima volta**, se hai ancora l'APK vecchio (firmato con una chiave diversa), Android
> rifiuterà l'aggiornamento: disinstalla la vecchia app e installa la nuova. Da lì in poi si aggiorna sempre sopra.
> Nel repository il file `app/debug.keystore` è binario: caricalo trascinandolo nella pagina di GitHub
> (non si può creare con "Create new file").

---

## Parte 4 – Primo utilizzo

1. Apri **Impara il copione** → **Aggiungi un copione (PDF)** e seleziona il copione.
   Il copione viene **salvato nel telefono**: alla prossima apertura lo trovi nell'elenco
   **I miei copioni** (ordinati dall'ultimo usato), con il personaggio che stavi provando.
   Importare due volte lo stesso testo non crea duplicati. Per eliminarne uno usa **Elimina**.
2. Scegli il tuo personaggio (sono ordinati per numero di battute).
3. **Avvia la prova**: le altre battute sono lette ad alta voce, ognuno con un tono diverso.
   Quando tocca a te l'app si ferma: dì la battuta e tocca **Fatto, avanti**.
   **Suggerimento** mostra la tua battuta; toccare una battuta nella lista ti porta lì.

### Autoplay
Attivando **Autoplay**, quando tocca a te l'app **passa da sola alla battuta successiva** dopo il tempo
stimato dal testo: una pausa iniziale, poi circa 0,43 s a parola, più pause per punti e virgole e
1 s per ogni azione tra parentesi. Il minimo è 1,5 s. Con **Ritmo** scegli Calmo (più lento),
Normale o Veloce. Una barra mostra il tempo che resta; puoi comunque toccare **Avanti subito**
per saltare l'attesa. Con l'autoplay spento resta il comportamento manuale.

### Prova con microfono
In **Modalità** puoi attivare **Prova con microfono**. L'app chiede il permesso microfono solo quando
attivi questa opzione e usa il servizio di riconoscimento vocale disponibile sul dispositivo in
lingua italiana (`it-IT`). Dopo che la voce degli altri personaggi ha terminato la riproduzione,
l'app ascolta la tua battuta. La modalità **Allenamento** è attiva per impostazione predefinita:
confronta il risultato definitivo con il copione e avanza automaticamente dal punteggio dell'85%
in su. Se il punteggio è inferiore, mostra le parole mancanti, aggiunte o sostituite e puoi
continuare la trascrizione, ripetere la battuta o usare **Prosegui comunque**. Le parole parziali
riconosciute restano disponibili scegliendo **Continua**; **Riprova** azzera trascrizione e
punteggio e valuta il nuovo tentativo separatamente. Dopo un timeout di silenzio l'ascolto può
riavviarsi automaticamente fino a tre volte, con almeno un secondo tra le sessioni; se non riesce,
puoi riattivarlo manualmente. Puoi terminare o annullare l'ascolto; in modalità Allenamento
l'avanzamento manuale resta sempre disponibile. L'autoplay temporizzato è sospeso.
La corrispondenza è un aiuto per l'esercizio, non una valutazione della recitazione.

Nella schermata **Modalità di prova** puoi attivare i **Suggerimenti progressivi**: dopo 4, 8 e 12
secondi di silenzio vengono mostrati rispettivamente la prima parola, le prime quattro parole e la
battuta completa. Gli intervalli sono configurabili, devono restare crescenti e si salvano sul
telefono. Il suggerimento può essere richiesto anche manualmente con **Suggerimento**. Gli aiuti
sono solo visivi e non fanno avanzare la prova. Il rilevamento delle pause dipende dagli eventi
forniti dal servizio SpeechRecognizer installato. Il conteggio parte quando il riconoscitore è pronto,
continua attraverso i timeout e somma gli intervalli tra gli eventi di parlato. Android non garantisce
il rilevamento uniforme delle pause durante una frase: i tempi sono una stima, non una misurazione
acustica accurata; i livelli RMS del microfono non vengono usati da soli per decidere che l'attore
abbia parlato.

### Training (memoria)
In **Modo** scegli come vedere le tue battute:
- **Mostra**: sempre visibili.
- **Nascondi**: coperte finché non tocca a te.
- **Training**: di ogni tua battuta restano nascoste **solo alcune parole** (quelle da 3 lettere in su),
  per costringerti a ricordarle. Livelli: **Facile** 25% con l'iniziale, **Medio** 50% con l'iniziale,
  **Difficile** 75% senza iniziale. I buchi cambiano posto a ogni nuova prova dall'inizio.
  **Suggerimento** mostra la battuta completa.

### Scegliere le scene
Il formato principale è `#SCENA 1 - INTRO#` (titolo tra due cancelletti). L'app riconosce anche
intestazioni senza cancelletti come `ATTO I`, `SCENA 2`, `Scena II: La cucina`, `ATTO I - SCENA 1`
e divide il copione in scene. Nella schermata di prova il pulsante **Scene** apre l'elenco con le
caselle da spuntare (puoi sceglierne anche più di una) e, per ognuna, quante righe ha e quante sono tue.
Se non trova intestazioni, tratta tutto il copione come un'unica scena.

### Cambiare le voci (donna / uomo)
Il pulsante **Voci** mostra tutti i personaggi tranne il tuo.
- **Donna / Uomo** regola il tono della voce (più acuto o più grave). All'inizio l'app tira a indovinare
  dal nome (quelli che finiscono per "A" sono Donna): correggi dove serve.
- Se il telefono ha **più voci italiane** installate compare anche il menu **Voce**: Android non dice
  se una voce è maschile o femminile, quindi le trovi come "Voce 1", "Voce 2"... e le provi con **Ascolta**.
- Le scelte vengono ricordate per nome del personaggio, anche se riapri lo stesso copione.

### Voci realistiche (Azure o ElevenLabs)
Oltre alle voci del telefono l'app può usare voci molto più naturali, generate da **Azure** (voci neurali
italiane, come Elsa, Diego, Isabella, Benigno...) o da **ElevenLabs**. Si configurano con un file.

**1. Prepara il file.** Copia `tts-config.example.json`, chiamalo `tts-config.json` e compila le chiavi
(il file stesso spiega dove si trovano). Puoi compilare uno solo dei due servizi.
- Azure: la **chiave** e la **regione** (es. `westeurope`) della tua risorsa Speech, dal portale Azure →
  "Chiavi ed endpoint".
- ElevenLabs: la **API key** (elevenlabs.io → API Keys). Se limiti i permessi della chiave, abilita
  *Text to Speech* e, per l'elenco automatico delle voci, *Voices: Read*.

**2. Caricalo nell'app.** Portalo sul telefono (Download, Drive, e-mail...). Nell'app, dall'elenco dei
copioni tocca **Voci realistiche (cloud)** → **Carica configurazione**. Se il file ha un errore, l'app lo
dice in italiano e continua a usare quello di prima.

**3. Scegli il servizio.** Con le chiavi caricate compaiono i pulsanti **Telefono / Azure / ElevenLabs**.
Nel pulsante **Voci** di una prova ogni personaggio riceve **una voce diversa**, scelta in base a Donna/Uomo;
puoi cambiarla dal menu **Voce** e sentirla con **Ascolta**.

**Come funziona, e quanto costa**
- Ogni battuta degli altri personaggi viene generata dal servizio **una volta sola** e salvata sul telefono:
  le prove successive sono immediate, gratuite e funzionano anche **senza internet**.
- Durante la prova le **3 battute successive** vengono preparate in anticipo, così non si aspetta la rete.
- **Prepara le battute** (nella schermata Voci) genera subito tutto il copione. Prima di partire mostra quante
  battute e quanti caratteri verranno generati: sono i caratteri che contano nel piano Azure o nei crediti
  ElevenLabs. Le battute già pronte non si pagano di nuovo.
- Se cambi voce a un personaggio, le sue battute vengono generate di nuovo con la voce nuova.
- Se il servizio non funziona (niente rete, chiave scaduta, crediti finiti) l'app lo scrive e **continua con
  la voce del telefono** (si può disattivare con `"fallbackToAndroid": false`). Dopo un errore non richiama il
  servizio per un minuto, per non restare ferma ad aspettare a ogni battuta.
- La tua battuta non viene mai generata: tocca a te dirla.
- **Svuota l'audio** libera lo spazio; il limite massimo si regola con `cacheMaxMb`.

**Le chiavi** restano solo sul telefono, in una cartella che Android non include nei backup su Google. L'app
mostra la chiave in forma abbreviata (es. `AZU…45`). **Non caricare mai `tts-config.json` compilato su GitHub**
(il repository ha già un `.gitignore` per questo file, ma se lo trascini a mano sulla pagina web lo carichi
lo stesso). **Rimuovi le chiavi** le cancella dal telefono. Se una chiave finisce dove non dovrebbe,
rigenerala dal sito del servizio.

**Se compare un errore:**
- *chiave non valida o senza permessi*: controlla chiave e (per Azure) la regione, che deve essere quella
  della risorsa.
- *voce o regione non trovata*: regione sbagliata o voce che non esiste nel tuo account.
- *crediti finiti o troppe richieste*: attendi il rinnovo del piano o riduci le battute con **Prepara**.
- ElevenLabs con piano gratuito: le voci della *Voice Library* possono richiedere un piano a pagamento per
  l'uso via API; le voci "premade" del tuo account sono quelle più sicure.

**Se compare "Voce italiana non disponibile":** Impostazioni → Gestione generale (o Sistema) →
Sintesi vocale → scarica i dati della voce italiana.

**Se compare "Non ho trovato battute":** il PDF potrebbe essere una scansione (immagine). Prova a
selezionare del testo nel PDF dal computer: se non ci riesci, serve l'OCR e possiamo aggiungerlo.

---

## Formato del copione
- Ogni battuta inizia con il **nome del personaggio in MAIUSCOLO** seguito da due punti:
  `ANGUS: Essere o non essere...`. Scrivere il nome in maiuscolo evita che una frase con i due punti
  nel testo ("...è il problema: se sia...") venga scambiata per un personaggio.
- Le righe che nel PDF vanno a capo vengono riunite alla battuta precedente.
- Il testo tra parentesi è un'azione: si vede in corsivo e non viene letto dalla voce.
- Le scene sono segnate con `#SCENA 1 - TITOLO#`.

## Icona
L'icona è un fumetto color crema con una stella dorata su fondo bordeaux. È già inclusa nel progetto
(icona adattiva per Android 8+ e PNG per le versioni precedenti). Per cambiarla basta sostituire i
file in `app/src/main/res/mipmap-*` e `app/src/main/res/drawable/ic_launcher_foreground.xml`.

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
    PdfTextExtractor.kt         estrae il testo dal PDF / .txt e il nome del file
    ScriptLibrary.kt            libreria dei copioni salvati nella memoria privata dell'app
    Pacing.kt                   calcolo del tempo di attesa per l'autoplay
    Training.kt                 modalità Mostra / Nascondi / Training e scelta delle parole nascoste
    SpeechPlayer.kt             sintetizzatore vocale del telefono
    SpeechRecognitionManager.kt riconoscimento vocale Android per la prova con microfono
    LineMatcher.kt              confronto tra trascrizione e battuta e gestione degli esiti
    ProgressiveHintManager.kt suggerimenti visivi temporizzati durante la prova con microfono
    CloudState.kt               stato delle voci cloud mostrato nelle schermate
    tts/TtsConfig.kt            lettura e controllo del file tts-config.json
    tts/TtsProvider.kt          interfaccia comune dei servizi + errori
    tts/AzureProvider.kt        Azure AI Speech (SSML, elenco voci)
    tts/ElevenLabsProvider.kt   ElevenLabs (text-to-speech, elenco voci)
    tts/Http.kt                 richieste HTTP (sostituibili nei test)
    tts/AudioCache.kt           audio già generato, sul telefono
    tts/CloudSynthesizer.kt     cache + generazione + nuovi tentativi, senza doppioni
    tts/LineSpeaker.kt          sceglie cloud o voce del telefono, con ripiego
    tts/VoiceAssigner.kt        una voce diversa per ogni personaggio
    tts/CloudPlanner.kt         quali battute generare (stima dei costi, anticipo)
    tts/TtsConfigStore.kt       dove sta il file con le chiavi
    tts/MediaAudioSink.kt       riproduzione dei file MP3
    RehearsalViewModel.kt       logica della prova a battute
    MainActivity.kt             schermate: importa, scegli personaggio, prova
app/debug.keystore              chiave di firma fissa (solo per uso personale)
app/src/test/...                test di parser, libreria, autoplay, training, voci cloud,
                                riconoscimento e suggerimenti progressivi
tts-config.example.json         modello del file con le chiavi (da copiare e compilare)
```

### Aggiungere un altro servizio vocale
Basta una classe che implementa `TtsProvider` (`synthesize`, `listVoices`, `fingerprint`, `maxChars`), come
`AzureProvider`, e una riga in `TtsProviders.create()`. Cache, anticipo delle battute, ripiego sulla voce del
telefono e assegnazione delle voci funzionano da soli.

## Aggiornare dalla versione precedente
Carica o sostituisci tutto il contenuto dello zip. File nuovi: la cartella `app/src/main/java/.../tts/`,
`CloudState.kt`, i test in `app/src/test/.../tts/`, `tts-config.example.json` e `.gitignore`. File cambiati:
`RehearsalViewModel.kt`, `MainActivity.kt`, `AndroidManifest.xml` (permesso internet) e `app/build.gradle.kts`
(libreria Gson). Android chiede il permesso internet in automatico, senza avvisi. Gli aggiornamenti si installano
sopra l'app e i copioni salvati restano.

## Dove sono salvati i copioni
Nella memoria **privata dell'app** (`files/copioni`), senza permessi speciali. Restano anche dopo aver
chiuso l'app o aggiornato l'APK. Vengono **cancellati** se disinstalli l'app o se in Impostazioni →
App → Impara il copione → Archiviazione scegli "Cancella dati". Conserva comunque i PDF originali.
