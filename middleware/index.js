const express = require('express');
const QRCode = require('qrcode');
const { Client, LocalAuth } = require('whatsapp-web.js');
const { spawn } = require('child_process');

const app = express();
const port = parseInt(process.env.PORT || '3000', 10);
const sessionId = process.env.WA_SESSION_ID || 'galaxy-s-proto';
const maxInbox = parseInt(process.env.WA_INBOX_LIMIT || '200', 10);

let client = null;
let currentQR = null;
let isReady = false;
let lastStatus = 'starting';
let lastError = null;
const inbox = [];
let chatCache = [];
let chatCacheTs = 0;
let chatWarmupRunning = false;
const messageStore = {};
const contactCache = {};
const avatarCache = {};
const mediaCache = {};

const CHAT_LIMIT = parseInt(process.env.WA_CHAT_LIMIT || '100', 10);
const MESSAGE_LIMIT = parseInt(process.env.WA_MESSAGE_LIMIT || '60', 10);
const AVATAR_TTL_MS = parseInt(process.env.WA_AVATAR_TTL_MS || String(6 * 60 * 60 * 1000), 10);
const MEDIA_TTL_MS = parseInt(process.env.WA_MEDIA_TTL_MS || String(10 * 60 * 1000), 10);
const MEDIA_CACHE_MAX_BYTES = parseInt(process.env.WA_MEDIA_CACHE_MAX_BYTES || String(32 * 1024 * 1024), 10);
const FFMPEG_PATH = process.env.FFMPEG_PATH || 'ffmpeg';

app.use(express.json({ limit: '1mb' }));

function setStatus(status, error) {
  lastStatus = status;
  lastError = error ? String(error.message || error) : null;
  if (lastError) console.error('[STATUS]', status, lastError);
  else console.log('[STATUS]', status);
}

function requireClient(res) {
  if (!client || !isReady) {
    res.status(503).json({ error: 'Client non pronto', status: lastStatus, detail: lastError });
    return false;
  }
  return true;
}

function normalizeChatId(value) {
  if (!value) return value;
  if (value.indexOf('@') !== -1) return value;
  return value + '@c.us';
}

function serializeId(value) {
  if (!value) return '';
  if (typeof value === 'string') return value;
  if (value._serialized) return value._serialized;
  if (value.id && value.id._serialized) return value.id._serialized;
  if (value.user && value.server) return value.user + '@' + value.server;
  return String(value);
}

function cleanJid(value) {
  const id = serializeId(value);
  return id || '';
}

function publicAvatarPath(chatId) {
  if (!chatId || chatId === 'status@broadcast') return '';
  return '/api/avatar/' + encodeURIComponent(chatId);
}

function updateContactCache(id, name, pushname, shortName, number, isAddressBookContact, phoneId) {
  id = cleanJid(id);
  if (!id) return null;
  const existing = contactCache[id] || {};
  const next = {
    id,
    name: name || existing.name || '',
    pushname: pushname || existing.pushname || '',
    shortName: shortName || existing.shortName || '',
    number: cleanPhoneNumber(number) || existing.number || cleanPhoneNumber(jidToPhoneNumber(phoneId)) || cleanPhoneNumber(jidToPhoneNumber(id)),
    phoneId: cleanJid(phoneId) || existing.phoneId || '',
    isAddressBookContact: typeof isAddressBookContact === 'boolean' ? isAddressBookContact : !!existing.isAddressBookContact
  };
  next.displayName = displayContactName(next);
  contactCache[id] = next;
  return next;
}

function jidToPhoneNumber(id) {
  if (!id) return '';
  if (id.indexOf('@lid') > 0) return '';
  const at = id.indexOf('@');
  return at > 0 ? id.substring(0, at) : id;
}

function cleanPhoneNumber(value) {
  if (!value) return '';
  const text = String(value);
  if (text.indexOf('@lid') > 0) return '';
  const at = text.indexOf('@');
  const raw = at > 0 ? text.substring(0, at) : text;
  const clean = raw.replace(/[^\d+]/g, '');
  return clean.length >= 5 ? clean : '';
}

function displayContactName(contact) {
  if (!contact) return '';
  if (contact.isAddressBookContact && (contact.name || contact.shortName)) return contact.name || contact.shortName;
  return contact.name || contact.number || contact.pushname || contact.shortName || contact.verifiedName || contact.formattedName || jidToPhoneNumber(contact.id);
}

function senderDisplayName(id, fallback) {
  id = cleanJid(id);
  const cached = id ? contactCache[id] : null;
  return displayContactName(cached) || cleanPhoneNumber(fallback) || fallback || jidToPhoneNumber(id) || '';
}

function messageTimestamp(msg) {
  const value = msg && (msg.timestamp || (msg._data && (msg._data.t || msg._data.timestamp)));
  return value ? Number(value) : 0;
}

function messageChatId(msg) {
  const from = cleanJid(msg && msg.from);
  const to = cleanJid(msg && msg.to);
  return msg && msg.fromMe ? (to || from) : from;
}

function messageSenderId(msg) {
  if (!msg) return '';
  if (msg.author) return cleanJid(msg.author);
  if (msg.fromMe) return cleanJid(msg._data && msg._data.id && msg._data.id.participant);
  return cleanJid(msg.from);
}

function messageSenderName(msg) {
  if (msg && msg.fromMe) return 'Tu';
  const data = msg && msg._data ? msg._data : {};
  const senderId = messageSenderId(msg);
  return senderDisplayName(senderId, data.notifyName || data.senderName || data.pushName || senderId);
}

function messageBody(msg) {
  if (!msg) return '';
  if (msg.body) return msg.body;
  if (msg.hasMedia) return '[' + (msg.type || 'media') + ']';
  return '';
}

function messageDto(msg) {
  rememberMessage(msg);
  const chatId = messageChatId(msg);
  const senderId = messageSenderId(msg);
  const mediaType = msg.type || (msg.hasMedia ? 'media' : 'chat');
  return {
    id: serializeId(msg.id),
    chatId,
    body: msg.body || '',
    from: senderId,
    senderId,
    senderName: messageSenderName(msg),
    timestamp: messageTimestamp(msg),
    fromMe: !!msg.fromMe,
    isMedia: !!msg.hasMedia,
    mediaType,
    mediaUrl: msg.hasMedia ? mediaPath(msg) : '',
    mediaName: mediaName(msg),
    mediaMime: mediaMime(msg),
    mediaDuration: mediaDuration(msg)
  };
}

function pushInboxMessage(msg) {
  const dto = messageDto(msg);

  upsertCachedChat({
    id: dto.chatId,
    name: dto.chatId,
    lastMessage: messageBody(msg),
    lastSender: dto.senderName,
    lastSenderId: dto.senderId,
    timestamp: dto.timestamp || Math.floor(Date.now() / 1000),
    unread: 0
  });

  inbox.push(dto);

  while (inbox.length > maxInbox) inbox.shift();
}

function mediaPath(msg) {
  return '/api/media/' + encodeURIComponent(serializeId(msg.id));
}

function mediaName(msg) {
  const data = msg && msg._data ? msg._data : {};
  if (data.filename) return data.filename;
  const type = msg && msg.type ? msg.type : 'media';
  const ext = type === 'image' ? 'jpg' : type === 'video' ? 'mp4' : type === 'ptt' || type === 'audio' ? 'ogg' : 'bin';
  return 'wa-' + (msg && msg.timestamp ? msg.timestamp : Date.now()) + '.' + ext;
}

function mediaMime(msg) {
  const data = msg && msg._data ? msg._data : {};
  if (data.mimetype) return data.mimetype;
  if (msg && msg.type === 'image') return 'image/jpeg';
  if (msg && msg.type === 'video') return 'video/mp4';
  if (msg && (msg.type === 'audio' || msg.type === 'ptt')) return 'audio/ogg';
  return 'application/octet-stream';
}

function mediaDuration(msg) {
  const data = msg && msg._data ? msg._data : {};
  const value = msg && (msg.duration || data.duration || data.seconds || data.mediaDuration);
  const seconds = parseInt(value || '0', 10);
  return isFinite(seconds) && seconds > 0 ? seconds : 0;
}

function rememberMessage(msg) {
  const id = serializeId(msg && msg.id);
  if (!id) return;
  messageStore[id] = msg;
}

function upsertCachedChat(chat) {
  if (!chat || !chat.id) return;
  const existing = chatCache.find((item) => item.id === chat.id);
  if (existing) Object.assign(existing, chat);
  else chatCache.unshift(chat);
  chatCache.sort((a, b) => (b.timestamp || 0) - (a.timestamp || 0));
  chatCacheTs = Date.now();
}

function timeout(ms, label) {
  return new Promise((_, reject) => setTimeout(() => reject(new Error(label || 'Timeout')), ms));
}

function mediaCacheKey(messageId, variant) {
  return messageId + ':' + (variant || 'raw');
}

function getCachedMedia(messageId, variant) {
  const key = mediaCacheKey(messageId, variant);
  const entry = mediaCache[key];
  if (!entry || Date.now() - entry.ts > MEDIA_TTL_MS) {
    delete mediaCache[key];
    return null;
  }
  return entry;
}

function putCachedMedia(messageId, variant, contentType, filename, buffer) {
  mediaCache[mediaCacheKey(messageId, variant)] = {
    ts: Date.now(),
    contentType,
    filename,
    buffer
  };
  pruneMediaCache();
}

function pruneMediaCache() {
  const now = Date.now();
  const entries = Object.keys(mediaCache)
    .map((key) => ({ key, entry: mediaCache[key] }))
    .filter((item) => item.entry && item.entry.buffer);

  for (const item of entries) {
    if (now - item.entry.ts > MEDIA_TTL_MS) delete mediaCache[item.key];
  }

  let total = 0;
  const live = Object.keys(mediaCache)
    .map((key) => ({ key, entry: mediaCache[key] }))
    .filter((item) => item.entry && item.entry.buffer)
    .sort((a, b) => a.entry.ts - b.entry.ts);

  for (const item of live) total += item.entry.buffer.length;
  while (total > MEDIA_CACHE_MAX_BYTES && live.length > 0) {
    const item = live.shift();
    total -= item.entry.buffer.length;
    delete mediaCache[item.key];
  }
}

function runFfmpeg(input, args) {
  return new Promise((resolve, reject) => {
    const proc = spawn(FFMPEG_PATH, args.concat(['pipe:1']), { stdio: ['pipe', 'pipe', 'pipe'] });
    const chunks = [];
    const errors = [];
    proc.stdout.on('data', (chunk) => chunks.push(chunk));
    proc.stderr.on('data', (chunk) => errors.push(chunk));
    proc.on('error', reject);
    proc.on('close', (code) => {
      if (code === 0) resolve(Buffer.concat(chunks));
      else reject(new Error(Buffer.concat(errors).toString('utf8') || ('ffmpeg exit ' + code)));
    });
    proc.stdin.end(input);
  });
}

async function getRawMedia(messageId, msg) {
  const cached = getCachedMedia(messageId, 'raw');
  if (cached) return cached;

  const media = await Promise.race([
    msg.downloadMedia(),
    timeout(15000, 'Media download timeout')
  ]);
  if (!media || !media.data) return null;

  const buffer = Buffer.from(media.data, 'base64');
  const contentType = media.mimetype || mediaMime(msg);
  const filename = media.filename || mediaName(msg);
  putCachedMedia(messageId, 'raw', contentType, filename, buffer);
  return getCachedMedia(messageId, 'raw');
}

async function getFastChats() {
  if (!client || !client.pupPage) return chatCache;

  const chats = await Promise.race([
    client.pupPage.evaluate((limit) => {
      const collection = window.require('WAWebCollections').Chat;
      const msgCollection = window.require('WAWebCollections').Msg;
      const contacts = window.require('WAWebCollections').Contact;

      function idString(value) {
        if (!value) return '';
        if (typeof value === 'string') return value;
        if (value._serialized) return value._serialized;
        if (value.id && value.id._serialized) return value.id._serialized;
        if (value.user && value.server) return value.user + '@' + value.server;
        return String(value);
      }

      function numberFromId(id) {
        if (!id || id.indexOf('@lid') > 0) return '';
        const at = id.indexOf('@');
        return at > 0 ? id.substring(0, at) : id;
      }

      function phoneIdString(value) {
        if (!value) return '';
        const id = idString(value);
        if (id && id.indexOf('@lid') < 0) return id;
        if (value.user && value.server && value.server !== 'lid') return value.user + '@' + value.server;
        return '';
      }

      function cleanNumber(value) {
        const raw = numberFromId(idString(value) || String(value || ''));
        const clean = raw.replace(/[^\d+]/g, '');
        return clean.length >= 5 ? clean : '';
      }

      function contactModel(idOrWid) {
        if (!idOrWid) return null;
        return contacts.get(idOrWid) || contacts.get(idString(idOrWid)) || null;
      }

      function contactDto(idOrWid) {
        const id = idString(idOrWid);
        const contact = contactModel(idOrWid) || contactModel(id);
        const isAddressBookContact = !!(contact && contact.isAddressBookContact);
        const phoneId = contact ? phoneIdString(contact.phoneNumber || contact.phone || contact.pn || contact.id) : '';
        const number = cleanNumber(phoneId) || cleanNumber(contact && (contact.userid || contact.number)) || cleanNumber(id);
        const savedName = contact && (contact.name || contact.shortName || contact.verifiedName || contact.formattedName);
        const fallbackName = isAddressBookContact ? savedName : '';
        return {
          id,
          name: fallbackName || number || (contact && contact.pushname) || numberFromId(id),
          pushname: contact && contact.pushname ? contact.pushname : '',
          shortName: contact && contact.shortName ? contact.shortName : '',
          number,
          phoneId,
          isAddressBookContact
        };
      }

      function displayName(idOrWid, fallback) {
        const contact = contactDto(idOrWid);
        return contact.name || fallback || contact.number || '';
      }

      function lastMessage(chat) {
        if (chat.lastReceivedKey) {
          const byKey = msgCollection.get(chat.lastReceivedKey._serialized);
          if (byKey) return byKey;
        }
        if (chat.msgs && chat.msgs._models && chat.msgs._models.length) {
          return chat.msgs._models[chat.msgs._models.length - 1];
        }
        if (chat.msgs && chat.msgs.models && chat.msgs.models.length) {
          return chat.msgs.models[chat.msgs.models.length - 1];
        }
        return chat.lastMessage || null;
      }

      return collection.getModelsArray().slice(0, limit || 100).map((chat) => {
        const last = lastMessage(chat);
        const isGroup = !!chat.groupMetadata;
        const chatId = idString(chat.id);
        let memberCount = 0;
        const members = [];
        if (isGroup && chat.groupMetadata && chat.groupMetadata.participants) {
          memberCount = chat.groupMetadata.participants.length || 0;
          chat.groupMetadata.participants.slice(0, 12).forEach((participant) => {
            const member = contactDto(participant.id);
            if (member.id) members.push(member);
          });
        }
        const authorId = last
          ? idString(last.author || (last.fromMe && last.id ? last.id.participant : null) || (!last.fromMe ? last.from : null))
          : '';
        let lastSender = '';
        if (last) {
          lastSender = last.fromMe ? 'Tu' : displayName(authorId, last.notifyName || last.senderName || authorId);
        }
        const chatContact = contactDto(chat.id);
        const timestamp = last && (last.t || last.timestamp)
          ? Number(last.t || last.timestamp)
          : Number(chat.t || chat.timestamp || 0);
        return {
          id: chatId,
          name: chat.formattedTitle || chat.name || chatContact.name || (chat.id && chat.id.user) || chatId,
          lastMessage: last && last.body ? last.body : (last && last.type ? '[' + last.type + ']' : ''),
          lastMessageId: last ? idString(last.id) : '',
          lastSender,
          lastSenderId: authorId,
          timestamp,
          unread: chat.unreadCount || 0,
          isGroup,
          memberCount,
          members,
          memberNames: members.map((member) => member.name).join(', '),
          isMuted: chat.mute && chat.mute.expiration !== 0 ? true : false,
          isPinned: !!chat.pin,
          profilePicUrl: '/api/avatar/' + encodeURIComponent(chatId)
        };
      }).filter((chat) => chat.id && chat.id !== 'status@broadcast');
    }, CHAT_LIMIT),
    timeout(5000, 'Chat list timeout')
  ]);

  chats.forEach((chat) => {
    updateContactCache(chat.id, chat.name, '', '', '', true, '');
    if (chat.members && Array.isArray(chat.members)) {
      chat.members.forEach((member) => updateContactCache(member.id, member.name, member.pushname, member.shortName, member.number, member.isAddressBookContact, member.phoneId));
    }
  });
  chatCache = chats;
  chatCacheTs = Date.now();
  return chats;
}

function warmChats() {
  if (chatWarmupRunning || !client || !client.pupPage || !isReady) return;
  chatWarmupRunning = true;
  getFastChats()
    .catch((err) => {
      if (isDetachedError(err)) {
        restartClient();
      } else {
        setStatus('ready', err);
      }
    })
    .then(() => {
      if (lastStatus !== 'ready' && lastStatus !== 'restarting') setStatus('ready');
    })
    .finally(() => {
      chatWarmupRunning = false;
    });
}

async function enrichContactsFromMessages(messages) {
  if (!messages || !messages.length) return;
  const ids = {};
  messages.forEach((msg) => {
    const senderId = messageSenderId(msg);
    if (senderId) ids[senderId] = true;
  });
  const missing = Object.keys(ids).filter((id) => !contactCache[id]);
  if (!missing.length || !client || !client.pupPage) return;

  try {
    const contacts = await Promise.race([
      client.pupPage.evaluate((contactIds) => {
        const collection = window.require('WAWebCollections').Contact;

        function idString(value) {
          if (!value) return '';
          if (typeof value === 'string') return value;
          if (value._serialized) return value._serialized;
          if (value.id && value.id._serialized) return value.id._serialized;
          if (value.user && value.server) return value.user + '@' + value.server;
          return String(value);
        }

        function numberFromId(id) {
          if (!id || id.indexOf('@lid') > 0) return '';
          const at = id.indexOf('@');
          return at > 0 ? id.substring(0, at) : id;
        }

        function phoneIdString(value) {
          if (!value) return '';
          const id = idString(value);
          if (id && id.indexOf('@lid') < 0) return id;
          if (value.user && value.server && value.server !== 'lid') return value.user + '@' + value.server;
          return '';
        }

        function cleanNumber(value) {
          const raw = numberFromId(idString(value) || String(value || ''));
          const clean = raw.replace(/[^\d+]/g, '');
          return clean.length >= 5 ? clean : '';
        }

        return contactIds.map((id) => {
          const contact = collection.get(id);
          const resolvedId = idString((contact && contact.id) || id);
          const isAddressBookContact = !!(contact && contact.isAddressBookContact);
          const phoneId = contact ? phoneIdString(contact.phoneNumber || contact.phone || contact.pn || contact.id) : '';
          const number = cleanNumber(phoneId) || cleanNumber(contact && (contact.userid || contact.number)) || cleanNumber(resolvedId);
          const savedName = contact && (contact.name || contact.shortName || contact.verifiedName || contact.formattedName);
          return {
            id: resolvedId,
            name: isAddressBookContact && savedName ? savedName : '',
            pushname: contact && contact.pushname ? contact.pushname : '',
            shortName: contact && contact.shortName ? contact.shortName : '',
            number,
            phoneId,
            isAddressBookContact
          };
        });
      }, missing),
      timeout(3000, 'Contact lookup timeout')
    ]);
    contacts.forEach((contact) => updateContactCache(contact.id, contact.name, contact.pushname, contact.shortName, contact.number, contact.isAddressBookContact, contact.phoneId));
  } catch (err) {
    if (isDetachedError(err)) restartClient();
    else setStatus('ready', err);
  }
}

async function getProfilePicUrl(chatId) {
  chatId = cleanJid(chatId);
  if (!chatId || chatId === 'status@broadcast') return '';

  const cached = avatarCache[chatId];
  if (cached && Date.now() - cached.ts < AVATAR_TTL_MS) return cached.url;

  try {
    const url = await Promise.race([
      client.getProfilePicUrl(chatId),
      timeout(5000, 'Profile pic timeout')
    ]);
    avatarCache[chatId] = { url: url || '', ts: Date.now() };
    return url || '';
  } catch (err) {
    avatarCache[chatId] = { url: '', ts: Date.now() };
    return '';
  }
}

async function getProfilePic(chatId) {
  chatId = cleanJid(chatId);
  const cached = avatarCache[chatId];
  if (cached && cached.buffer && Date.now() - cached.ts < AVATAR_TTL_MS) return cached;

  const url = await getProfilePicUrl(chatId);
  if (!url) return null;

  const response = await Promise.race([
    fetch(url),
    timeout(8000, 'Profile pic fetch timeout')
  ]);
  if (!response.ok) throw new Error('Profile pic HTTP ' + response.status);

  const contentType = response.headers.get('content-type') || 'image/jpeg';
  const buffer = Buffer.from(await response.arrayBuffer());
  const next = { url, buffer, contentType, ts: Date.now() };
  avatarCache[chatId] = next;
  return next;
}

let warmChatsIntervalId = null;
let restarting = false;

async function restartClient() {
  if (restarting) return;
  restarting = true;
  console.log('[WA] Riavvio client (frame detached)...');
  if (warmChatsIntervalId) { clearInterval(warmChatsIntervalId); warmChatsIntervalId = null; }
  isReady = false;
  chatWarmupRunning = false;
  setStatus('restarting');
  if (client) {
    try { await client.destroy(); } catch (_) {}
    client = null;
  }
  restarting = false;
  startClient();
}

function isDetachedError(err) {
  return err && err.message && err.message.indexOf('detached') >= 0;
}

async function createQrPng(qr) {
  currentQR = await QRCode.toDataURL(qr, {
    errorCorrectionLevel: 'M',
    margin: 2,
    width: 320
  });
  isReady = false;
  setStatus('qr');
  console.log('[QR] Nuovo QR disponibile');
}

function startClient() {
  setStatus('starting');

  client = new Client({
    authStrategy: new LocalAuth({
      clientId: sessionId,
      dataPath: './sessions'
    }),
    puppeteer: {
      headless: process.env.WA_HEADLESS !== 'false',
      args: [
        '--no-sandbox',
        '--disable-setuid-sandbox',
        '--disable-dev-shm-usage'
      ]
    }
  });

  client.on('qr', (qr) => {
    createQrPng(qr).catch((err) => setStatus('qr_error', err));
  });

  client.on('authenticated', () => {
    setStatus('authenticated');
  });

  client.on('auth_failure', (message) => {
    isReady = false;
    setStatus('auth_failure', message);
  });

  client.on('ready', () => {
    isReady = true;
    currentQR = null;
    setStatus('ready');
    console.log('[WA] Client pronto');
    setTimeout(warmChats, 1000);
    if (warmChatsIntervalId) clearInterval(warmChatsIntervalId);
    warmChatsIntervalId = setInterval(warmChats, 60000);
  });

  client.on('disconnected', (reason) => {
    isReady = false;
    setStatus('disconnected', reason);
  });

  client.on('message', pushInboxMessage);
  client.on('message_create', (msg) => {
    if (msg.fromMe) pushInboxMessage(msg);
  });

  client.initialize().catch((err) => {
    isReady = false;
    setStatus('error', err);
  });
}

startClient();

app.get('/api/status', (req, res) => {
  res.json({
    ready: isReady,
    hasQr: !!currentQR,
    status: lastStatus,
    error: lastError,
    inbox: inbox.length,
    chats: chatCache.length,
    chatCacheAgeMs: chatCacheTs ? Date.now() - chatCacheTs : null,
    sessionId
  });
});

app.get('/api/qr', (req, res) => {
  if (!currentQR) {
    res.status(503).json({ error: 'QR non ancora disponibile', status: lastStatus, detail: lastError });
    return;
  }
  res.json({ qr: currentQR });
});

app.get('/api/chats', async (req, res) => {
  if (!requireClient(res)) return;

  try {
    res.json(await getFastChats());
  } catch (err) {
    warmChats();
    res.json(chatCache);
  }
});

app.get('/api/messages/:chatId', async (req, res) => {
  if (!requireClient(res)) return;

  try {
    const chatId = decodeURIComponent(req.params.chatId);
    const chat = await client.getChatById(chatId);
    const messages = await Promise.race([
      chat.fetchMessages({ limit: MESSAGE_LIMIT }),
      timeout(10000, 'Messages timeout')
    ]);
    await enrichContactsFromMessages(messages);
    const result = messages.map(messageDto);
    res.json(result);
  } catch (err) {
    res.status(500).json({ error: err.message });
  }
});

app.post('/api/read', async (req, res) => {
  if (!requireClient(res)) return;

  const chatId = req.body && req.body.chatId;
  if (!chatId) {
    res.status(400).json({ error: 'Parametro mancante: chatId' });
    return;
  }

  try {
    const chat = await client.getChatById(chatId);
    if (chat && typeof chat.sendSeen === 'function') {
      await Promise.race([
        chat.sendSeen(),
        timeout(5000, 'Read timeout')
      ]);
    } else if (client && typeof client.sendSeen === 'function') {
      await Promise.race([
        client.sendSeen(chatId),
        timeout(5000, 'Read timeout')
      ]);
    }

    const cached = chatCache.find((item) => item.id === chatId);
    if (cached) {
      cached.unread = 0;
      chatCacheTs = Date.now();
    }

    res.json({ ok: true });
  } catch (err) {
    res.status(500).json({ error: err.message });
  }
});

app.get('/api/avatar/:chatId', async (req, res) => {
  if (!requireClient(res)) return;

  try {
    const chatId = decodeURIComponent(req.params.chatId);
    const avatar = await getProfilePic(chatId);
    if (!avatar || !avatar.buffer) {
      res.status(404).json({ error: 'Foto profilo non disponibile' });
      return;
    }

    res.setHeader('Content-Type', avatar.contentType || 'image/jpeg');
    res.setHeader('Content-Length', avatar.buffer.length);
    res.setHeader('Cache-Control', 'public, max-age=21600');
    res.send(avatar.buffer);
  } catch (err) {
    res.status(500).json({ error: err.message });
  }
});

app.get('/api/media/:messageId', async (req, res) => {
  if (!requireClient(res)) return;

  try {
    const messageId = decodeURIComponent(req.params.messageId);
    const msg = messageStore[messageId];
    if (!msg || !msg.hasMedia) {
      res.status(404).json({ error: 'Media non disponibile in cache. Apri prima la chat.' });
      return;
    }

    const raw = await getRawMedia(messageId, msg);
    if (!raw || !raw.buffer) {
      res.status(404).json({ error: 'Media non scaricabile' });
      return;
    }

    let buffer = raw.buffer;
    let contentType = raw.contentType || 'application/octet-stream';
    let filename = raw.filename || mediaName(msg);
    const type = msg.type || '';

    if (req.query.preview === '1' && type === 'sticker') {
      let converted = getCachedMedia(messageId, 'preview');
      if (!converted) {
        const png = await runFfmpeg(buffer, ['-hide_banner', '-loglevel', 'error', '-i', 'pipe:0', '-frames:v', '1', '-f', 'image2', '-vcodec', 'png']);
        putCachedMedia(messageId, 'preview', 'image/png', filename.replace(/\.[^.]+$/, '') + '.png', png);
        converted = getCachedMedia(messageId, 'preview');
      }
      buffer = converted.buffer;
      contentType = converted.contentType;
      filename = converted.filename;
    } else if (req.query.play === '1' && (type === 'audio' || type === 'ptt')) {
      let converted = getCachedMedia(messageId, 'play');
      if (!converted) {
        const mp3 = await runFfmpeg(buffer, ['-hide_banner', '-loglevel', 'error', '-i', 'pipe:0', '-vn', '-f', 'mp3', '-codec:a', 'libmp3lame', '-b:a', '64k']);
        putCachedMedia(messageId, 'play', 'audio/mpeg', filename.replace(/\.[^.]+$/, '') + '.mp3', mp3);
        converted = getCachedMedia(messageId, 'play');
      }
      buffer = converted.buffer;
      contentType = converted.contentType;
      filename = converted.filename;
    }

    res.setHeader('Content-Type', contentType);
    res.setHeader('Content-Length', buffer.length);
    const disposition = req.query.download === '1' ? 'attachment' : 'inline';
    res.setHeader('Content-Disposition', disposition + '; filename="' + String(filename).replace(/"/g, '') + '"');
    res.setHeader('Cache-Control', 'public, max-age=3600');
    res.send(buffer);
  } catch (err) {
    res.status(500).json({ error: err.message });
  }
});

app.post('/api/send', async (req, res) => {
  if (!requireClient(res)) return;

  const to = normalizeChatId(req.body && req.body.to);
  const body = req.body && req.body.body;

  if (!to || !body) {
    res.status(400).json({ error: 'Parametri mancanti: to, body' });
    return;
  }

  try {
    await client.sendMessage(to, body);
    res.json({ ok: true });
  } catch (err) {
    res.status(500).json({ error: err.message });
  }
});

app.get('/api/poll', (req, res) => {
  const since = parseInt(req.query.since || '0', 10) || 0;
  res.json(inbox.filter((msg) => msg.timestamp > since));
});

// Health check: verifica ogni 90s che il frame Puppeteer sia ancora vivo
setInterval(async () => {
  if (!isReady || !client || !client.pupPage || restarting) return;
  try {
    await Promise.race([
      client.pupPage.evaluate(() => true),
      timeout(4000, 'Health check timeout')
    ]);
  } catch (err) {
    console.log('[WA] Health check fallito:', err.message);
    restartClient();
  }
}, 90000);

app.listen(port, '0.0.0.0', () => {
  console.log('[SERVER] In ascolto su http://0.0.0.0:' + port);
});
