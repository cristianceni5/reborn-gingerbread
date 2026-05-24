# Reborn Gingerbread WhatsApp Prototype

Client WhatsApp sperimentale per Samsung Galaxy S / Android 2.3.6 (API 10).

Il progetto usa un'app Android legacy in Java che parla in HTTP con un middleware Node.js. Il middleware esegue WhatsApp Web tramite `whatsapp-web.js`, mantiene la sessione locale e espone API semplici consumabili da Android Gingerbread.

> Prototipo locale: non pensato per produzione o per esposizione pubblica su Internet.

## Struttura

```text
android/      App Java API 10 in formato Ant/Eclipse
middleware/   Server Node.js + Express + whatsapp-web.js
scripts/      Script PowerShell di avvio/test
docs/         Note tecniche e architettura
sessions/     Sessioni locali generate a runtime, ignorate da Git
```

## Requisiti

- Node.js e npm per il middleware.
- Chromium/Puppeteer gestito da `whatsapp-web.js`.
- Java 8, Apache Ant e Android SDK legacy per compilare l'app.
- Galaxy S e PC sulla stessa rete locale.
- HTTP raggiungibile dal telefono, per evitare i limiti TLS di Android 2.3.6.

Su questa macchina lo script Android imposta gia:

```text
JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-8.0.492.9-hotspot
ANT_HOME=C:\Tools\apache-ant
ANDROID_HOME=C:\Android\sdk-legacy
```

## Middleware

Prima installazione:

```powershell
cd middleware
npm install
```

Avvio manuale:

```powershell
npm start
```

Oppure dalla radice del repo:

```powershell
.\scripts\start-server.ps1
```

Lo script avvia il middleware se non e gia attivo, controlla `/api/status` e mostra gli IP locali utili da inserire nell'app Android.

Default:

- server: `http://0.0.0.0:3000`
- API Android: `http://<ip-del-pc>:3000/api`
- sessione WhatsApp: `galaxy-s-proto`

Variabili utili:

```powershell
$env:PORT = "3000"
$env:WA_SESSION_ID = "galaxy-s-proto"
$env:WA_INBOX_LIMIT = "200"
$env:WA_CHAT_LIMIT = "100"
$env:WA_MESSAGE_LIMIT = "60"
$env:WA_MEDIA_TTL_MS = "600000"
$env:WA_MEDIA_CACHE_MAX_BYTES = "33554432"
$env:FFMPEG_PATH = "ffmpeg"
npm start
```

`ffmpeg` serve per generare preview di sticker e audio riproducibile quando richiesto dagli endpoint media.

## Endpoint

| Metodo | Path | Uso |
|---|---|---|
| `GET` | `/api/status` | Stato client WhatsApp, QR, cache e sessione |
| `GET` | `/api/qr` | QR in data URL base64 per il login |
| `GET` | `/api/chats` | Lista chat con ultimo messaggio, unread, avatar e metadati |
| `GET` | `/api/messages/:chatId` | Ultimi messaggi della chat |
| `POST` | `/api/read` | Marca una chat come letta, body `{ "chatId": "..." }` |
| `GET` | `/api/avatar/:chatId` | Foto profilo della chat |
| `GET` | `/api/media/:messageId` | Media in cache dopo apertura chat |
| `POST` | `/api/send` | Invio testo, body `{ "to": "...", "body": "..." }` |
| `GET` | `/api/poll?since=<timestamp>` | Nuovi messaggi dal buffer in RAM |

Esempio rapido:

```powershell
Invoke-RestMethod http://127.0.0.1:3000/api/status
```

## Android

Il progetto Android resta volutamente legacy: niente Gradle, niente librerie moderne, solo Java/API 10 e build Ant.

Compilazione:

```powershell
cd android
.\build-debug.ps1
```

APK generato:

```text
android\bin\WAReborn-debug.apk
```

Se compili da una shell diversa e `ANDROID_HOME` non e impostato, crea `android/local.properties`:

```properties
sdk.dir=C:\\Android\\sdk-legacy
```

`android/local.properties` e ignorato da Git perche contiene configurazione macchina-specifica.

## Uso

1. Avvia il middleware.
2. Verifica l'IP del PC con `.\scripts\start-server.ps1`.
3. Installa e apri l'APK sul Galaxy S.
4. Inserisci il server URL, per esempio:

```text
http://192.168.1.50:3000/api
```

Puoi anche inserire solo:

```text
http://192.168.1.50:3000
```

L'app aggiunge `/api` automaticamente.

5. Scansiona il QR con WhatsApp.
6. Dopo il login l'app carica la lista chat e avvia il polling.

## Test utili

Avvio app e stress scroll da ADB:

```powershell
.\scripts\stress-android.ps1
```

Controllo endpoint middleware:

```powershell
cd middleware
npm run check
```

## Dati locali e Git

Il repo ignora intenzionalmente:

- `android/bin/`, `android/gen/`, APK e output di build
- `android/local.properties`
- `node_modules/`
- sessioni WhatsApp/Chromium in `sessions/` e `middleware/sessions/`
- cache, token, log e file temporanei

Le sessioni possono contenere cookie, storage locale e dati sensibili. Non committarle.

## Note

- Usa HTTP in LAN, non HTTPS, per compatibilita con Android 2.3.6.
- Il polling Android gira ogni pochi secondi tramite `PollingService`.
- Il buffer nuovi messaggi del middleware e in RAM e si resetta al riavvio.
- La sessione WhatsApp viene salvata su disco: il QR serve solo quando la sessione manca o scade.
- La guida tecnica piu estesa e in `docs/whatsapp-reborn-galaxy-s.md`.
