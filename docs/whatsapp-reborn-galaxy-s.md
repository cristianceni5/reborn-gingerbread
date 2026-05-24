# WhatsApp Reborn — Galaxy S (Android 2.3.6 / API 10)

Guida tecnica per costruire un client WhatsApp funzionante su Android 2.3.6 tramite un middleware Node.js + OpenWA.  
Scopo: prototipo. Sicurezza non prioritaria.

---

## Architettura generale

```
[Galaxy S — Android 2.3.6]
         |
    HTTP REST + Polling
         |
[Middleware Node.js — Express]
         |
    OpenWA API
         |
[whatsapp-web.js / @open-wa/wa-automate]
         |
    [WhatsApp Web]
```

**Tre layer distinti:**

| Layer | Tecnologia | Dove gira |
|---|---|---|
| Client Android | Java, API 10, HttpURLConnection | Galaxy S |
| Middleware | Node.js, Express | PC / RPi / VPS |
| Backend WA | OpenWA / whatsapp-web.js | Stessa macchina del middleware |

---

## Layer 1 — OpenWA

OpenWA (`@open-wa/wa-automate`) o `whatsapp-web.js` simula un browser che esegue WhatsApp Web via Puppeteer/Chromium.

**Requisiti:**
- Node.js 14+
- ~500MB RAM per Chromium
- Gira su una macchina separata dal telefono (PC, Raspberry Pi, VPS)

**Installazione:**
```bash
npm install @open-wa/wa-automate
# oppure
npm install whatsapp-web.js puppeteer
```

---

## Layer 2 — Middleware Node.js

### Vincoli di trasporto verso Android 2.3.6

Android 2.3.6 supporta solo **TLS 1.0** e le API HTTP legacy. Scegli il trasporto di conseguenza:

| Metodo | Adatto al prototipo | Note |
|---|---|---|
| HTTP REST + Short Polling | ✅ Sì | Semplicissimo, inizia da qui |
| HTTP REST + Long Polling | ✅ Sì | Meno overhead del polling frequente |
| WebSocket | ⚠️ Complesso | Serve `java-websocket` su Android, TLS problematico |
| SSE (Server-Sent Events) | ⚠️ Parziale | Solo ricezione, HTTP puro |

> **Consiglio:** usa HTTP in rete locale (non HTTPS). Eviti tutti i problemi TLS di API 10.

---

### Endpoint da esporre

```
GET  /api/qr                  → QR code per autenticazione (base64 PNG)
GET  /api/chats               → lista chat [ { id, name, lastMessage } ]
GET  /api/messages/:chatId    → messaggi di una chat [ { id, body, from, timestamp } ]
POST /api/send                → invia messaggio  body: { to, body }
GET  /api/poll?since=<ts>     → nuovi messaggi dall'ultimo timestamp (per polling)
```

---

### Codice middleware completo

```javascript
// middleware/index.js

const { create } = require('@open-wa/wa-automate');
const express    = require('express');
const app        = express();

app.use(express.json());

// --- Stato in memoria ---
let client     = null;
let currentQR  = null;
const inbox    = []; // buffer messaggi in arrivo

// --- Avvio OpenWA ---
create({
  sessionId: 'galaxy-s-proto',
  headless: true,
  onQr: (qr) => {
    currentQR = qr; // base64 PNG
    console.log('[QR] Nuovo QR disponibile');
  }
}).then((wa) => {
  client = wa;
  console.log('[WA] Client pronto');

  // Buffer messaggi in arrivo
  wa.onMessage((msg) => {
    inbox.push({
      id:        msg.id,
      chatId:    msg.from,
      body:      msg.body,
      from:      msg.sender?.pushname || msg.from,
      timestamp: msg.timestamp,
      isMedia:   msg.isMedia
    });
    // Tieni solo gli ultimi 200 messaggi nel buffer
    if (inbox.length > 200) inbox.shift();
  });
});

// --- Route: QR ---
app.get('/api/qr', (req, res) => {
  if (!currentQR) return res.status(503).json({ error: 'QR non ancora disponibile' });
  res.json({ qr: currentQR });
});

// --- Route: lista chat ---
app.get('/api/chats', async (req, res) => {
  if (!client) return res.status(503).json({ error: 'Client non pronto' });
  try {
    const chats = await client.getAllChats();
    const result = chats.map(c => ({
      id:          c.id,
      name:        c.name || c.formattedTitle,
      lastMessage: c.lastMessage?.body || '',
      timestamp:   c.lastMessage?.timestamp || 0,
      unread:      c.unreadCount
    }));
    res.json(result);
  } catch (e) {
    res.status(500).json({ error: e.message });
  }
});

// --- Route: messaggi di una chat ---
app.get('/api/messages/:chatId', async (req, res) => {
  if (!client) return res.status(503).json({ error: 'Client non pronto' });
  try {
    const msgs = await client.getAllMessagesInChat(req.params.chatId, true, true);
    const result = msgs.slice(-50).map(m => ({
      id:        m.id,
      body:      m.body,
      from:      m.sender?.pushname || m.from,
      fromMe:    m.fromMe,
      timestamp: m.timestamp
    }));
    res.json(result);
  } catch (e) {
    res.status(500).json({ error: e.message });
  }
});

// --- Route: invia messaggio ---
app.post('/api/send', async (req, res) => {
  if (!client) return res.status(503).json({ error: 'Client non pronto' });
  const { to, body } = req.body;
  if (!to || !body) return res.status(400).json({ error: 'Parametri mancanti: to, body' });
  try {
    await client.sendText(to, body);
    res.json({ ok: true });
  } catch (e) {
    res.status(500).json({ error: e.message });
  }
});

// --- Route: polling nuovi messaggi ---
app.get('/api/poll', (req, res) => {
  const since = parseInt(req.query.since) || 0;
  const newMsgs = inbox.filter(m => m.timestamp > since);
  res.json(newMsgs);
});

// --- Avvio server ---
const PORT = 3000;
app.listen(PORT, '0.0.0.0', () => {
  console.log(`[SERVER] In ascolto su http://0.0.0.0:${PORT}`);
});
```

**`package.json` minimo:**
```json
{
  "name": "wa-middleware",
  "version": "1.0.0",
  "scripts": { "start": "node index.js" },
  "dependencies": {
    "@open-wa/wa-automate": "latest",
    "express": "^4.18.0"
  }
}
```

---

## Layer 3 — Android App (API 10)

### Cosa è disponibile su API 10

| Disponibile | Non disponibile |
|---|---|
| `HttpURLConnection` | `OkHttp`, `Retrofit` moderni |
| `org.apache.http` (legacy) | `HttpsURLConnection` con TLS 1.2 |
| `org.json` | `Gson` (va aggiunto come .jar) |
| `AsyncTask` | Lambda, Stream |
| `ListView`, `ArrayAdapter` | `RecyclerView`, `ConstraintLayout` |
| `Service` in background | `WorkManager`, `JobScheduler` |

---

### Struttura del progetto Android

```
app/
├── AndroidManifest.xml
├── res/
│   └── layout/
│       ├── activity_main.xml       ← lista chat
│       ├── activity_chat.xml       ← schermata chat
│       ├── activity_qr.xml         ← QR login
│       └── item_message.xml        ← singolo messaggio
└── src/
    └── com/example/waclient/
        ├── MainActivity.java        ← lista chat
        ├── ChatActivity.java        ← messaggi + invio
        ├── QRActivity.java          ← mostra QR
        ├── NetworkHelper.java       ← HTTP wrapper
        ├── PollingService.java      ← Service polling background
        └── MessageAdapter.java      ← ArrayAdapter messaggi
```

---

### `AndroidManifest.xml`

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.example.waclient">

    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />

    <application android:label="WA Reborn">
        <activity android:name=".QRActivity">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
        <activity android:name=".MainActivity" />
        <activity android:name=".ChatActivity" />
        <service android:name=".PollingService" />
    </application>
</manifest>
```

---

### `NetworkHelper.java`

```java
package com.example.waclient;

import org.json.JSONObject;
import java.io.*;
import java.net.*;

public class NetworkHelper {

    // ← Cambia con l'IP del tuo server
    private static final String BASE = "http://192.168.1.100:3000/api";

    public static String get(String path) throws Exception {
        URL url = new URL(BASE + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(10000);
        conn.connect();

        int code = conn.getResponseCode();
        if (code != 200) throw new Exception("HTTP " + code);

        BufferedReader br = new BufferedReader(
            new InputStreamReader(conn.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        conn.disconnect();
        return sb.toString();
    }

    public static String post(String path, JSONObject body) throws Exception {
        URL url = new URL(BASE + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(10000);
        conn.connect();

        byte[] data = body.toString().getBytes("UTF-8");
        OutputStream os = conn.getOutputStream();
        os.write(data);
        os.close();

        int code = conn.getResponseCode();
        if (code != 200) throw new Exception("HTTP " + code);

        BufferedReader br = new BufferedReader(
            new InputStreamReader(conn.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        conn.disconnect();
        return sb.toString();
    }
}
```

---

### `QRActivity.java`

```java
package com.example.waclient;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.os.AsyncTask;
import android.os.Bundle;
import android.os.Handler;
import android.util.Base64;
import android.widget.*;

import org.json.JSONObject;

public class QRActivity extends Activity {

    private ImageView imgQR;
    private TextView  txtStatus;
    private Handler   handler = new Handler();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_qr);
        imgQR     = (ImageView) findViewById(R.id.imgQR);
        txtStatus = (TextView)  findViewById(R.id.txtStatus);
        refreshQR();
    }

    private void refreshQR() {
        new AsyncTask<Void, Void, String>() {
            @Override protected String doInBackground(Void... v) {
                try { return NetworkHelper.get("/qr"); }
                catch (Exception e) { return null; }
            }
            @Override protected void onPostExecute(String result) {
                if (result == null) {
                    txtStatus.setText("Server non raggiungibile");
                    handler.postDelayed(new Runnable() {
                        public void run() { refreshQR(); }
                    }, 3000);
                    return;
                }
                try {
                    JSONObject obj = new JSONObject(result);
                    String b64 = obj.getString("qr");
                    // Rimuovi header data URI se presente
                    if (b64.contains(",")) b64 = b64.split(",")[1];
                    byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                    Bitmap bmp   = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    imgQR.setImageBitmap(bmp);
                    txtStatus.setText("Scansiona con WhatsApp");
                    // Controlla ogni 5s se il login è avvenuto
                    handler.postDelayed(new Runnable() {
                        public void run() { checkLogin(); }
                    }, 5000);
                } catch (Exception e) {
                    txtStatus.setText("Errore parsing QR");
                }
            }
        }.execute();
    }

    private void checkLogin() {
        new AsyncTask<Void, Void, Boolean>() {
            @Override protected Boolean doInBackground(Void... v) {
                try {
                    String r = NetworkHelper.get("/chats");
                    return r != null && r.startsWith("[");
                } catch (Exception e) { return false; }
            }
            @Override protected void onPostExecute(Boolean ok) {
                if (ok) {
                    startActivity(new Intent(QRActivity.this, MainActivity.class));
                    finish();
                } else {
                    handler.postDelayed(new Runnable() {
                        public void run() { checkLogin(); }
                    }, 5000);
                }
            }
        }.execute();
    }
}
```

---

### `PollingService.java`

```java
package com.example.waclient;

import android.app.Service;
import android.content.Intent;
import android.os.*;

public class PollingService extends Service {

    public static final String ACTION_NEW_MESSAGES = "com.example.waclient.NEW_MESSAGES";
    public static final String EXTRA_PAYLOAD       = "payload";

    private static final int INTERVAL_MS = 4000; // ogni 4 secondi

    private Handler  handler = new Handler();
    private long     lastTimestamp = 0;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        handler.post(pollRunnable);
        return START_STICKY;
    }

    private Runnable pollRunnable = new Runnable() {
        public void run() {
            new AsyncTask<Void, Void, String>() {
                @Override protected String doInBackground(Void... v) {
                    try {
                        return NetworkHelper.get("/poll?since=" + lastTimestamp);
                    } catch (Exception e) { return null; }
                }
                @Override protected void onPostExecute(String result) {
                    if (result != null && result.length() > 2) {
                        // Aggiorna timestamp
                        try {
                            org.json.JSONArray arr = new org.json.JSONArray(result);
                            if (arr.length() > 0) {
                                lastTimestamp = arr
                                    .getJSONObject(arr.length() - 1)
                                    .getLong("timestamp");
                                // Broadcast alle Activity
                                Intent i = new Intent(ACTION_NEW_MESSAGES);
                                i.putExtra(EXTRA_PAYLOAD, result);
                                sendBroadcast(i);
                            }
                        } catch (Exception ignored) {}
                    }
                    handler.postDelayed(pollRunnable, INTERVAL_MS);
                }
            }.execute();
        }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(pollRunnable);
    }
}
```

---

## Flusso di autenticazione (QR)

```
Android                Middleware              OpenWA
   |                       |                     |
   |-- GET /api/qr ------->|                     |
   |                       |<-- onQr(base64) ----|
   |<-- { qr: "..." } -----|                     |
   |                       |                     |
[utente scansiona QR con WhatsApp]               |
   |                       |<-- autenticato! ----|
   |-- GET /api/chats ----->|                     |
   |<-- [ {...}, ... ] ----|                     |
   |                       |                     |
[→ MainActivity]
```

---

## Roadmap di sviluppo

- [ ] **Fase 1** — Middleware funzionante: testa tutti gli endpoint con `curl` o Postman
- [ ] **Fase 2** — `QRActivity` su Android: autenticazione funzionante
- [ ] **Fase 3** — `MainActivity`: lista chat popolata da `/api/chats`
- [ ] **Fase 4** — `ChatActivity`: caricamento messaggi + polling via `PollingService`
- [ ] **Fase 5** — Invio messaggi via `POST /api/send`
- [ ] **Fase 6** *(opzionale)* — Sostituire polling con WebSocket (`java-websocket` lib)

---

## Note finali

- Il middleware deve essere sulla **stessa rete locale** del Galaxy S, oppure esposto su IP raggiungibile
- Usa **HTTP, non HTTPS**, per evitare i problemi TLS 1.0 di Android 2.3.6
- OpenWA salva la sessione su disco: il QR va scansionato **solo al primo avvio**
- Il buffer `inbox` nel middleware è volatile (RAM): un riavvio del server lo azzera
- Per persistenza dei messaggi, considera di aggiungere SQLite lato Android

---

*Guida generata per prototipo — Galaxy S (GT-I9000) / Android 2.3.6 / API 10*
