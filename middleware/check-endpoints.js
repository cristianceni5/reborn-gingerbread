const http = require('http');

const baseUrl = process.env.WA_BASE_URL || 'http://127.0.0.1:3000/api';

function request(path) {
  return new Promise((resolve, reject) => {
    const req = http.get(baseUrl + path, (res) => {
      let body = '';
      res.setEncoding('utf8');
      res.on('data', (chunk) => {
        body += chunk;
      });
      res.on('end', () => {
        resolve({ statusCode: res.statusCode, headers: res.headers, body });
      });
    });
    req.setTimeout(15000, () => {
      req.destroy(new Error('Timeout ' + path));
    });
    req.on('error', reject);
  });
}

function assert(condition, message) {
  if (!condition) throw new Error(message);
}

function parseJson(response, label) {
  try {
    return JSON.parse(response.body);
  } catch (err) {
    throw new Error(label + ' non e JSON valido: ' + err.message);
  }
}

function assertChat(chat) {
  assert(typeof chat.id === 'string' && chat.id.length > 0, 'chat.id mancante');
  assert(typeof chat.name === 'string', 'chat.name mancante');
  assert(typeof chat.lastMessage === 'string', 'chat.lastMessage mancante');
  assert(typeof chat.lastSender === 'string', 'chat.lastSender mancante');
  assert(typeof chat.timestamp === 'number', 'chat.timestamp non numerico');
  assert(typeof chat.profilePicUrl === 'string', 'chat.profilePicUrl mancante');
  assert(typeof chat.isGroup === 'boolean', 'chat.isGroup mancante');
  if (chat.isGroup) {
    assert(typeof chat.memberCount === 'number', 'chat.memberCount non numerico');
    assert(typeof chat.memberNames === 'string', 'chat.memberNames mancante');
  }
}

function assertMessage(message) {
  assert(typeof message.id === 'string' && message.id.length > 0, 'message.id mancante');
  assert(typeof message.chatId === 'string' && message.chatId.length > 0, 'message.chatId mancante');
  assert(typeof message.senderName === 'string', 'message.senderName mancante');
  assert(typeof message.timestamp === 'number', 'message.timestamp non numerico');
  assert(typeof message.fromMe === 'boolean', 'message.fromMe mancante');
  assert(typeof message.isMedia === 'boolean', 'message.isMedia mancante');
}

async function main() {
  const statusRes = await request('/status');
  assert(statusRes.statusCode === 200, '/status HTTP ' + statusRes.statusCode);
  const status = parseJson(statusRes, '/status');
  assert(typeof status.ready === 'boolean', 'status.ready mancante');
  console.log('[ok] status:', status.status, 'ready=' + status.ready);

  if (!status.ready) {
    console.log('[skip] WhatsApp non e pronto, test endpoint dati saltati');
    return;
  }

  const chatsRes = await request('/chats');
  assert(chatsRes.statusCode === 200, '/chats HTTP ' + chatsRes.statusCode);
  const chats = parseJson(chatsRes, '/chats');
  assert(Array.isArray(chats), '/chats non e un array');
  assert(chats.length > 0, '/chats vuoto');
  chats.slice(0, Math.min(chats.length, 10)).forEach(assertChat);
  console.log('[ok] chats:', chats.length);

  const firstChat = chats.find((chat) => chat.id && chat.id !== 'status@broadcast');
  assert(firstChat, 'nessuna chat testabile');
  const messagesRes = await request('/messages/' + encodeURIComponent(firstChat.id));
  assert(messagesRes.statusCode === 200, '/messages HTTP ' + messagesRes.statusCode);
  const messages = parseJson(messagesRes, '/messages');
  assert(Array.isArray(messages), '/messages non e un array');
  messages.slice(0, Math.min(messages.length, 10)).forEach(assertMessage);
  console.log('[ok] messages:', firstChat.name, messages.length);

  const readRes = await requestPost('/read', { chatId: firstChat.id });
  assert(readRes.statusCode === 200, '/read HTTP ' + readRes.statusCode);
  const readBody = parseJson(readRes, '/read');
  assert(readBody.ok === true, '/read non confermato');
  console.log('[ok] read');

  if (firstChat.profilePicUrl) {
    const avatarPath = firstChat.profilePicUrl.replace(/^\/api/, '');
    const avatarRes = await request(avatarPath);
    assert(avatarRes.statusCode === 200 || avatarRes.statusCode === 404, '/avatar HTTP ' + avatarRes.statusCode);
    if (avatarRes.statusCode === 200) {
      assert(String(avatarRes.headers['content-type'] || '').indexOf('image/') === 0, '/avatar content-type non immagine');
    }
    console.log('[ok] avatar:', avatarRes.statusCode);
  }
}

function requestPost(path, payload) {
  return new Promise((resolve, reject) => {
    const body = JSON.stringify(payload || {});
    const url = new URL(baseUrl + path);
    const req = http.request({
      method: 'POST',
      hostname: url.hostname,
      port: url.port,
      path: url.pathname + url.search,
      headers: {
        'Content-Type': 'application/json; charset=utf-8',
        'Content-Length': Buffer.byteLength(body)
      }
    }, (res) => {
      let data = '';
      res.setEncoding('utf8');
      res.on('data', (chunk) => {
        data += chunk;
      });
      res.on('end', () => {
        resolve({ statusCode: res.statusCode, headers: res.headers, body: data });
      });
    });
    req.setTimeout(15000, () => {
      req.destroy(new Error('Timeout ' + path));
    });
    req.on('error', reject);
    req.write(body);
    req.end();
  });
}

main().catch((err) => {
  console.error('[fail]', err.message);
  process.exit(1);
});
