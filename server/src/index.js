// server/src/index.js
//
// ДОБАВЛЕНО в этой версии:
// 1. Роли: у каждого пользователя Keycloak должна быть роль realm-уровня "dispatcher"
//    либо "duty" (или обе). Роли читаются из проверенного токена (realm_access.roles),
//    а не от клиента, и хранятся на socket/entry — так что их нельзя подделать.
// 2. send_alert теперь разрешён только пользователям с ролью "dispatcher" — дежурные
//    не могут оповещать друг друга.
// 3. Идентификатор пользователя — preferred_username (человекочитаемое имя), а не sub
//    (случайный UUID из Keycloak) — это то, что видит диспетчер в списке и в журнале.
// 4. clients_update теперь включает isDispatcher, чтобы диспетчерский UI мог скрыть
//    других диспетчеров из списка дежурных.
// 5. Журнал событий (кто/когда отправил оповещение, кто/когда принял, или что оно
//    истекло по таймауту) — хранится в памяти + дописывается в файл logs/alerts.log
//    (JSON Lines), переживает перезапуск процесса. Доступен только диспетчерам через
//    get_logs (запрос с ack) и рассылается им в реальном времени через log_update.
//
// Прежние исправления (см. предыдущую версию) сохранены: реальная проверка JWT,
// корректный keycloak-connect, защита от self-alert, таймаут оповещения с уведомлением
// обеих сторон, множественные подключения одного пользователя без гонки состояний.

require('dotenv').config();
const express = require('express');
const http = require('http');
const fs = require('fs');
const path = require('path');
const { Server } = require('socket.io');
const session = require('express-session');
const Keycloak = require('keycloak-connect');
const jwt = require('jsonwebtoken');
const jwksClient = require('jwks-rsa');

const clientRoutes = require('./routes/clients');
const authRoutes = require('./routes/auth');

const app = express();
const server = http.createServer(app);

const PORT = process.env.PORT || 3000;
const KEYCLOAK_REALM_URL = process.env.KEYCLOAK_REALM_URL || 'http://keycloak:8080/realms/your-realm';
const ALLOWED_ORIGIN = process.env.ALLOWED_ORIGIN || '*';
const ALERT_TIMEOUT_MS = Number(process.env.ALERT_TIMEOUT_MS || 30_000);
const MAX_LOG_ENTRIES_IN_MEMORY = 500;

// ---------- Логирование ----------
const LOG_DIR = path.join(__dirname, '../logs');
fs.mkdirSync(LOG_DIR, { recursive: true });

const SERVER_LOG_FILE = path.join(LOG_DIR, 'server.log');
const ALERT_LOG_FILE = path.join(LOG_DIR, 'alerts.log');

function log(level, component, message, data = null) {
  const entry = {
    timestamp: new Date().toISOString(),
    level,
    component,
    message,
    ...(data ? { data } : {}),
  };
  const line = JSON.stringify(entry);
  console.log(`[${level}] ${component}: ${message}`);
  if (data) console.log(JSON.stringify(data, null, 2));
  fs.appendFile(SERVER_LOG_FILE, line + '\n', (err) => {
    if (err) console.error('Ошибка записи server.log:', err);
  });
  return entry;
}

// ---------- Журнал событий оповещений ----------
/** @type {{type: 'sent'|'accepted'|'timeout', from?: string, to?: string, by?: string, timestamp: number}[]} */
const alertLog = [];

function appendAlertLog(entry) {
  alertLog.push(entry);
  if (alertLog.length > MAX_LOG_ENTRIES_IN_MEMORY) alertLog.shift();
  fs.appendFile(ALERT_LOG_FILE, JSON.stringify(entry) + '\n', (err) => {
    if (err) console.error('Ошибка записи alerts.log:', err);
  });
  broadcastLogEntry(entry);
  log('INFO', 'alert', `${entry.type}: ${entry.from || ''} -> ${entry.to || ''} ${entry.by ? `(by ${entry.by})` : ''}`);
}

function broadcastLogEntry(entry) {
  for (const data of clients.values()) {
    if (data.roles.includes('dispatcher')) {
      io.to([...data.socketIds]).emit('log_update', entry);
    }
  }
}

// ---------- Keycloak (REST API) ----------
const memoryStore = new session.MemoryStore();
const keycloak = new Keycloak({ store: memoryStore }, {
  realm: 'pager',
  'auth-server-url': process.env.KEYCLOAK_AUTH_SERVER_URL || 'http://keycloak:8080',
  'ssl-required': 'external',
  resource: 'pager-server',
  'public-client': true,
});

app.use(session({
  secret: process.env.SESSION_SECRET, // ОБЯЗАТЕЛЬНО задавать через окружение, без дефолта
  resave: false,
  saveUninitialized: false,
  store: memoryStore,
}));
app.use(keycloak.middleware());

// API регистрации (не требует Keycloak-аутентификации)
app.use(express.json());
app.use('/api/auth', authRoutes);

app.use('/api/clients', keycloak.protect(), clientRoutes);

// ---------- Socket.IO ----------
const io = new Server(server, {
  cors: { origin: ALLOWED_ORIGIN },
});

// userId (preferred_username) -> { status, socketIds: Set<string>, roles: string[], alertedBy?: string }
const clients = new Map();
// userId -> Timeout, для сброса зависшего alerting
const alertTimers = new Map();

// JWKS клиент для проверки подписи токена Keycloak
const jwks = jwksClient({
  jwksUri: `${KEYCLOAK_REALM_URL}/protocol/openid-connect/certs`,
  cache: true,
  rateLimit: true,
});

function getSigningKey(header) {
  return new Promise((resolve, reject) => {
    jwks.getSigningKey(header.kid, (err, key) => {
      if (err) return reject(err);
      resolve(key.getPublicKey());
    });
  });
}

async function verifyToken(token) {
  const decodedHeader = jwt.decode(token, { complete: true });
  if (!decodedHeader) throw new Error('Некорректный токен');
  const publicKey = await getSigningKey(decodedHeader.header);
  return jwt.verify(token, publicKey, { algorithms: ['RS256'] });
}

io.use(async (socket, next) => {
  try {
    const token = socket.handshake.auth?.token;
    if (!token) {
      log('WARN', 'auth', 'Токен отсутствует', { socketId: socket.id });
      return next(new Error('Токен отсутствует'));
    }
    const payload = await verifyToken(token);
    socket.userId = payload.preferred_username || payload.sub;
    socket.roles = payload.realm_access?.roles || [];
    log('INFO', 'auth', `Токен проверен: ${socket.userId}`, { roles: socket.roles });
    next();
  } catch (err) {
    log('ERROR', 'auth', `Ошибка проверки токена: ${err.message}`, { socketId: socket.id });
    next(new Error('Недействительный токен'));
  }
});

io.on('connection', (socket) => {
  const userId = socket.userId;
  const roles = socket.roles;
  const isDispatcher = roles.includes('dispatcher');

  log('INFO', 'socket', `Подключён: ${userId} (${isDispatcher ? 'диспетчер' : 'дежурный'})`, { socketId: socket.id });

  let entry = clients.get(userId);
  if (!entry) {
    entry = { status: 'online', socketIds: new Set(), roles };
    clients.set(userId, entry);
  }
  entry.roles = roles;
  entry.socketIds.add(socket.id);
  entry.status = 'online';
  broadcastList();

  socket.on('send_alert', ({ targetUserId }) => {
    if (!isDispatcher) {
      log('WARN', 'alert', `Попытка отправить оповещение без прав: ${userId}`);
      socket.emit('error', { message: 'Только диспетчер может отправлять оповещения' });
      return;
    }
    if (targetUserId === userId) {
      log('WARN', 'alert', `Попытка оповестить самого себя: ${userId}`);
      socket.emit('error', { message: 'Нельзя оповестить самого себя' });
      return;
    }
    const target = clients.get(targetUserId);
    if (!target || target.status !== 'online') {
      log('WARN', 'alert', `Цель недоступна: ${targetUserId} (для ${userId})`);
      socket.emit('error', { message: 'Пользователь недоступен' });
      return;
    }
    target.status = 'alerting';
    target.alertedBy = userId;
    broadcastList();
    io.to([...target.socketIds]).emit('incoming_alert', { from: userId, timestamp: Date.now() });
    appendAlertLog({ type: 'sent', from: userId, to: targetUserId, timestamp: Date.now() });

    clearTimeout(alertTimers.get(targetUserId));
    const timer = setTimeout(() => {
      const t = clients.get(targetUserId);
      if (t && t.status === 'alerting') {
        t.status = 'online';
        delete t.alertedBy;
        broadcastList();
        io.to([...t.socketIds]).emit('alert_timeout', { role: 'target' });
        const senderEntry = clients.get(userId);
        if (senderEntry) {
          io.to([...senderEntry.socketIds]).emit('alert_timeout', { role: 'sender', targetUserId });
        }
        appendAlertLog({ type: 'timeout', from: userId, to: targetUserId, timestamp: Date.now() });
      }
      alertTimers.delete(targetUserId);
    }, ALERT_TIMEOUT_MS);
    alertTimers.set(targetUserId, timer);
  });

  socket.on('accept_alert', () => {
    const user = clients.get(userId);
    if (user && user.status === 'alerting') {
      user.status = 'online';
      clearTimeout(alertTimers.get(userId));
      alertTimers.delete(userId);
      broadcastList();

      const senderId = user.alertedBy;
      delete user.alertedBy;
      const senderEntry = senderId && clients.get(senderId);
      if (senderEntry) {
        io.to([...senderEntry.socketIds]).emit('alert_accepted', { by: userId });
      }
      appendAlertLog({ type: 'accepted', by: userId, from: senderId, timestamp: Date.now() });
    }
  });

  socket.on('get_logs', (ack) => {
    if (typeof ack !== 'function') return;
    if (!isDispatcher) {
      log('WARN', 'socket', `Попытка получить журнал без прав: ${userId}`);
      ack({ error: 'Недостаточно прав' });
      return;
    }
    log('INFO', 'socket', `Запрос журнала от ${userId}`);
    ack({ logs: alertLog.slice(-200) });
  });

  socket.on('disconnect', () => {
    log('INFO', 'socket', `Отключён: ${userId}`, { socketId: socket.id });
    const user = clients.get(userId);
    if (!user) return;
    user.socketIds.delete(socket.id);
    if (user.socketIds.size === 0) {
      user.status = 'offline';
      broadcastList();
    }
  });
});

function broadcastList() {
  const list = Array.from(clients.entries()).map(([id, data]) => ({
    id,
    status: data.status,
    isDispatcher: data.roles.includes('dispatcher'),
  }));
  io.emit('clients_update', list);
  log('DEBUG', 'socket', `Список клиентов обновлён: ${list.map(c => `${c.id}(${c.status})`).join(', ')}`);
}

server.listen(PORT, () => {
  log('INFO', 'server', `Сервер запущен на порту ${PORT}`);
  log('INFO', 'server', `CORS: ${ALLOWED_ORIGIN}`);
  log('INFO', 'server', `Keycloak realm URL: ${KEYCLOAK_REALM_URL}`);
});
