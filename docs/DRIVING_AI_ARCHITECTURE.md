# Architettura Driving AI Co-Pilot — Dicio Fork (Pixel 9 Pro XL / GrapheneOS)

## 1. Perché una pipeline modulare locale batte i modelli voice-to-voice end-to-end alla guida

Su **Google Pixel 9 Pro XL (Tensor G4, 16 GB RAM, ARM64)** con **GrapheneOS**, un modello locale nativo *speech-to-speech* di grandi dimensioni (es. Moshi 7B, Qwen2.5-Omni 7B) supera i limiti termici e di latenza per l'uso continuo in auto. Modelli audio più piccoli (*LFM2-Audio-1.5B*, *Gemma 3n / 4 E2B* via LiteRT-LM) sono progettati per dialogo libero, non per attuazione deterministica a zero allucinazioni su app di terze parti in italiano.

Dato che l'obiettivo è **controllo comandi rapido + feedback vocale sintetico non conversazionale**, l'architettura scelta è una **pipeline real-time locale a 4 stadi**:

1. **Silero VAD v5 + ASR neurale offline (`Sherpa-ONNX v1.13.8`)**
   - **NVIDIA Parakeet TDT 0.6B v3 INT8** (~488 MB on-demand): 25 lingue europee incluso l'italiano, RTF ~0.04 su Tensor G4, supporto `modified_beam_search` + BPE hotwords dinamiche.
   - **NeMo FastConformer Multilingual 20k INT8** (~107 MB): alternativa leggera.
   - **Pre-roll ring buffer (~320 ms) + fallback RMS energy VAD** (pattern da `minburg/outspoke`) per non tagliare la prima sillaba nel rumore dell'abitacolo.
   - Vosk rimane disponibile come opzione legacy.

2. **Memoria Vocale Adattiva (`AdaptiveVoiceMemory` + `ItalianPhoneticMatcher`)**
   - Ispirata alla letteratura recente sul *contextual biasing* on-device (*Rasooli et al., Meta Reality Labs 2026, "Streaming Contextual Biasing for On-Device Speech LLMs"*; *"Adaptive context biasing in transformer-based ASR systems", 2025*) e alla discussione upstream Dicio `#463` (`phonomatic`).
   - Alimenta dinamicamente `OfflineRecognizer.createStream(hotwords)` con luoghi salvati, mittenti recenti FluffyChat, app installate, comandi guida e termini frequenti.
   - Include correzioni fonetiche predefinite italiane (`pai pai → pipepipe`, `flafi chat → fluffychat`, `ciat gipiti → chatgpt`), regole insegnabili a voce (`"quando dico X intendi Y"`) e promozione automatica di auto-correzioni implicite dopo 2 occorrenze entro 20 secondi.

3. **TTS Neurale Italiano integrato (`SherpaTtsSpeechDevice` — Piper VITS INT8)**
   - Si usa `sherpa-onnx-static-link-onnxruntime-1.13.8.aar` (allineamento ELF **16 KB `0x4000`** verificato su `arm64-v8a`, `espeak-ng-data` integrato — a differenza di `v2.0.x` che ha rimosso `espeak-ng`).
   - Voci italiane: **Piper Paola Medium INT8** (~21 MB) e **Piper Miro High INT8** (~21 MB).
   - **Streaming via `generateWithCallback`** direttamente su `AudioTrack` (`USAGE_ASSISTANT`) per minima latenza al primo suono + **cache PCM16 LRU (64 frasi ≤ 80 caratteri)** per conferme istantanee (<15 ms).
   - `ItalianTtsPronunciationFixer` riscrive foneticamente brand inglesi solo per la sintesi (`PipePipe → Paip Paip`, `FluffyChat → Flaffi Ciat`, `ChatGPT → Ciat Gi Pi Ti`, `Google Maps → Gugol Meps`).
   - `AudioFocusHelper` usa `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` così la riproduzione media si abbassa temporaneamente invece di fermarsi.

4. **Esecuzione a 2 livelli (Deterministica + Kev / LLM locale)**
   - **Livello 1 (<20 ms, zero LLM):** skill deterministiche (`PipePipe`, `FluffyChat`, `Navigation/Google Maps`, `ChatGPT Voice`, `Volume`, `Driving/Notes`, `ScreenControl`, `Notify`).
   - **Livello 2 (fallback opzionale su loopback `127.0.0.1:8080`):** compatibile sia con **Kev 0.8B `/v1/systemone`** (stesso protocollo di `KevPilot-Android`) sia con server OpenAI-compatible **`llama-server` / Ollama `/v1/chat/completions`** con `response_format: {"type":"json_object"}`. Include **Pilota App Universale** multi-step protetto da denylist sicurezza (`AccessibilitySafetyPolicy`) e verifica della firma della schermata prima di ogni tocco.

---

## 2. Progetti FOSS su GitHub analizzati

| Progetto | Licenza | Ruolo / Pattern integrato o complementare |
| --- | --- | --- |
| [`k2-fsa/sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx) | Apache-2.0 | **Integrato** (`v1.13.8` static-link AAR, 16 KB aligned): Parakeet TDT v3, FastConformer, Silero VAD v5, Piper VITS IT. |
| [`minburg/outspoke`](https://github.com/minburg/outspoke) | GPL-3.0 | **Pattern integrati:** pre-roll buffer + RMS fallback VAD + matching fonetico. Utile anche come tastiera vocale di sistema complementare. |
| [`HayaiApp/HayaiTTS`](https://github.com/HayaiApp/HayaiTTS) | FOSS | **Pattern integrati:** streaming `generateWithCallback` + tabella pronuncia. Installabile a parte se vuoi Piper/Kokoro come TTS *di sistema* su GrapheneOS. |
| [`mitchib1440/SpeakThat`](https://github.com/mitchib1440/SpeakThat) | GPL-3.0 | **Pattern integrati:** `NotificationTextSanitizer` (link, markdown, emoji, troncamento) + deduplicazione burst. Complementare per lettura automatica passiva di tutte le notifiche. |
| [`pilot51/voicenotify`](https://github.com/pilot51/voicenotify) | Apache-2.0 | **Pattern integrati:** pulizia testo notifiche prima del TTS. |
| [`droidrun/mobilerun-portal`](https://github.com/droidrun/mobilerun-portal) & [`Ayush0Chaudhary/blurr`](https://github.com/Ayush0Chaudhary/blurr) | FOSS | **Pattern integrati:** risoluzione finestra multi-layer per Z-order, traversal guard (`MAX_DEPTH=24`), fallback `dispatchGesture` per widget Flutter/Compose. |
| [`google-ai-edge/LiteRT-LM`](https://github.com/google-ai-edge/LiteRT-LM) / [`gallery`](https://github.com/google-ai-edge/gallery) | Apache-2.0 | Riferimento per function-calling locale futuro con Gemma/FunctionGemma; JSON mode compatibile via `/v1/chat/completions`. |

---

## 3. Configurazione su Pixel 9 Pro XL con GrapheneOS

1. **Installazione APK**: scarica l'APK prodotto dal workflow GitHub Actions (`build_and_create_release.yml`). *(Nota: finché i secret `SIGNING_KEYSTORE_BASE64`, `SIGNING_KEY_ALIAS`, `SIGNING_KEYSTORE_PASSWORD` non sono configurati su GitHub, ogni release usa una chiave diversa e richiede disinstallazione della precedente.)*
2. **Accessibilità (Impostazioni con restrizioni)**:
   - Se l'interruttore è grigio su Android 13+/GrapheneOS: **Impostazioni → App → Dicio → ⋮ → Consenti impostazioni con restrizioni**.
   - Poi abilita **Impostazioni → Accessibilità → Dicio**.
3. **Accesso Notifiche** (per FluffyChat, `MediaSessionHelper` e lettura notifiche):
   - Apri **Guida AI, Modelli & Diagnostica** dentro Dicio → **Notifiche** → abilita Dicio.
4. **Batteria senza restrizioni**: dalla stessa schermata → **Batteria** → consenti esecuzione in background.
5. **Modelli consigliati (offline)**:
   - Impostazioni → Modalità di input → **Sherpa-ONNX Parakeet TDT 0.6B v3 (INT8)** (~488 MB, download una tantum).
   - Impostazioni → Modalità di output vocale → **Piper Paola** o **Piper Miro** (~21 MB) → premi **Scarica Piper** in *Guida AI, Modelli & Diagnostica*.
6. **Kev 0.8B locale opzionale (Termux)**:
   - Concedi permesso **Network** a Dicio in GrapheneOS (il `network_security_config.xml` permette HTTP in chiaro **solo** verso `127.0.0.1` e `localhost`).
   - Avvia in Termux:
     ```sh
     cd ~/kev08
     unset LD_LIBRARY_PATH VK_ICD_FILENAMES VK_DRIVER_FILES
     ./build/bin/llama-server -m kev.gguf -t 4 -c 2048 -ngl 0 --host 127.0.0.1 --port 8080
     ```
   - Abilita **Pilota AI Locale** in *Guida AI, Modelli & Diagnostica* e premi **Test Connessione**.
7. **Debug senza ADB**: se un selettore di PipePipe, FluffyChat, ChatGPT o un'altra app cambia in futuro, premi **Cattura Albero UI** (o **Copia il report** su errore) per condividere la struttura esatta della schermata.

---

## 4. Comandi vocali principali (Italiano)

### PipePipe
- *"Cerca [query] su PipePipe"* / *"Riproduci [query] su PipePipe"* (avvia il primo + accoda i successivi 4)
- *"Aggiungi in coda [query] su PipePipe"*
- *"Apri le iscrizioni"* / *"Riproduci tutte le iscrizioni"* / *"Ascolta tutte le iscrizioni"* (solo audio) / *"Aggiorna le iscrizioni"*
- *"Skippa il video"* / *"Video precedente"* / *"Riavvolgi il video"*
- *"Avanti di trenta secondi"* / *"Salta lo sponsor"* / *"Indietro di venti secondi"* / *"Ricomincia il video"*
- *"Che video è questo"* / *"Quanto manca alla fine"*
- *"Velocità uno e mezzo"* / *"Velocità normale"* / *"Velocità due"* / *"Più veloce"* / *"Più lento"*
- *"Modalità casuale su PipePipe"* / *"Chiudi PipePipe"* / *"Metti in pausa"* / *"Riprendi il video"*

### FluffyChat
- *"Leggi i nuovi messaggi su FluffyChat"* / *"Leggi i messaggi di [nome] su FluffyChat"*
- *"Riproduci il messaggio vocale su FluffyChat"* / *"Ascolta il vocale di [nome] su FluffyChat"*
- *"Rispondi a [nome] su FluffyChat [messaggio]"* / *"Rispondi su FluffyChat [messaggio]"*
- *"Segna come letti i messaggi su FluffyChat"*

### Google Maps & Luoghi Salvati
- *"Salva casa come Via Roma 10 Milano"*
- *"Portami a casa"* / *"Naviga verso [luogo]"*
- *"Portami a [luogo] senza pedaggi"*
- *"Trova un benzinaio vicino"* / *"Cerca farmacia su Google Maps"*

### ChatGPT Voice
- *"Apri ChatGPT vocale"* / *"Chiama ChatGPT"* / *"Parla con ChatGPT"*

### Volume, Note di Guida, Batteria, Adattamento
- *"Alza il volume"* / *"Abbassa il volume"* / *"Muta l'audio"* / *"Volume al 60 per cento"*
- *"Quanta batteria ho"*
- *"Segnami di comprare il latte"* / *"Leggi le mie note"* / *"Cancella le note"*
- *"Quando dico [errato] intendi [corretto]"*
- *"Apri modalità guida"*

### Controllo Universale Schermo (qualsiasi app non sensibile)
- *"Tocca [pulsante]"* / *"Scorri giù"* / *"Scorri su"* / *"Indietro"* / *"Torna alla home"*
- *"Leggi lo schermo"* / *"Scrivi [testo]"*
- *"Usa Kev per [obiettivo]"* / *"Esegui sullo schermo [obiettivo]"*
