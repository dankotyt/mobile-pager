// server/src/routes/auth.js
// Эндпоинты регистрации и управления пользователями через Keycloak Admin API

const express = require('express');
const router = express.Router();
const http = require('http');

const KEYCLOAK_URL = process.env.KEYCLOAK_AUTH_SERVER_URL || 'http://keycloak:8080';
const REALM = 'pager';
const CLIENT_ID = 'pager-app';
const ADMIN_USER = process.env.KEYCLOAK_ADMIN || 'admin';
const ADMIN_PASS = process.env.KEYCLOAK_ADMIN_PASSWORD || 'admin';

// Кэш токена администратора
let adminToken = null;
let adminTokenExpiry = 0;

async function getAdminToken() {
  if (adminToken && Date.now() < adminTokenExpiry) {
    return adminToken;
  }

  const data = await httpPost(
    `${KEYCLOAK_URL}/realms/master/protocol/openid-connect/token`,
    `client_id=admin-cli&username=${ADMIN_USER}&password=${ADMIN_PASS}&grant_type=password`
  );

  adminToken = data.access_token;
  adminTokenExpiry = Date.now() + (data.expires_in - 60) * 1000; // обновляем за минуту до истечения
  return adminToken;
}

function httpPost(url, body) {
  return new Promise((resolve, reject) => {
    const urlObj = new URL(url);
    const postData = body;
    const options = {
      hostname: urlObj.hostname,
      port: urlObj.port,
      path: urlObj.pathname,
      method: 'POST',
      headers: {
        'Content-Type': 'application/x-www-form-urlencoded',
        'Content-Length': Buffer.byteLength(postData),
      },
    };

    const req = http.request(options, (res) => {
      let data = '';
      res.on('data', (chunk) => (data += chunk));
      res.on('end', () => {
        try {
          resolve(JSON.parse(data));
        } catch {
          reject(new Error(`Некорректный ответ: ${data}`));
        }
      });
    });

    req.on('error', reject);
    req.write(postData);
    req.end();
  });
}

function httpGet(url, token) {
  return new Promise((resolve, reject) => {
    const urlObj = new URL(url);
    const options = {
      hostname: urlObj.hostname,
      port: urlObj.port,
      path: urlObj.pathname + urlObj.search,
      method: 'GET',
      headers: {
        Authorization: `Bearer ${token}`,
      },
    };

    const req = http.request(options, (res) => {
      let data = '';
      res.on('data', (chunk) => (data += chunk));
      res.on('end', () => {
        try {
          resolve(JSON.parse(data));
        } catch {
          reject(new Error(`Некорректный ответ: ${data}`));
        }
      });
    });

    req.on('error', reject);
    req.end();
  });
}

function httpPostJson(url, body, token) {
  return httpMethodJson('POST', url, body, token);
}

function httpPutJson(url, body, token) {
  return httpMethodJson('PUT', url, body, token);
}

function httpMethodJson(method, url, body, token) {
  return new Promise((resolve, reject) => {
    const urlObj = new URL(url);
    const postData = JSON.stringify(body);
    const options = {
      hostname: urlObj.hostname,
      port: urlObj.port,
      path: urlObj.pathname,
      method: method,
      headers: {
        'Content-Type': 'application/json',
        'Content-Length': Buffer.byteLength(postData),
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
    };

    const req = http.request(options, (res) => {
      let data = '';
      res.on('data', (chunk) => (data += chunk));
      res.on('end', () => {
        if (res.statusCode >= 200 && res.statusCode < 300) {
          try {
            resolve(JSON.parse(data));
          } catch {
            resolve({ success: true });
          }
        } else {
          reject(new Error(`HTTP ${res.statusCode}: ${data}`));
        }
      });
    });

    req.on('error', reject);
    req.write(postData);
    req.end();
  });
}

// POST /api/auth/register
// Тело: { username, password, role: "duty" | "dispatcher" }
router.post('/register', async (req, res) => {
  try {
    const { username, password, role } = req.body;

    if (!username || !password || !role) {
      return res.status(400).json({ error: 'Заполните все поля: username, password, role' });
    }

    if (!['duty', 'dispatcher'].includes(role)) {
      return res.status(400).json({ error: 'Роль должна быть "duty" или "dispatcher"' });
    }

    if (username.length < 3) {
      return res.status(400).json({ error: 'Имя пользователя не менее 3 символов' });
    }

    if (password.length < 6) {
      return res.status(400).json({ error: 'Пароль не менее 6 символов' });
    }

    const token = await getAdminToken();

    // Проверяем, не существует ли пользователь
    const existing = await httpGet(
      `${KEYCLOAK_URL}/admin/realms/${REALM}/users?username=${encodeURIComponent(username)}`,
      token
    );

    if (existing && existing.length > 0) {
      return res.status(409).json({ error: 'Пользователь с таким именем уже существует' });
    }

    // Создаём пользователя в Keycloak
    await httpPostJson(
      `${KEYCLOAK_URL}/admin/realms/${REALM}/users`,
      {
        username,
        enabled: true,
        emailVerified: true,
        credentials: [
          {
            type: 'password',
            value: password,
            temporary: false,
          },
        ],
      },
      token
    );

    // Получаем ID пользователя
    const users = await httpGet(
      `${KEYCLOAK_URL}/admin/realms/${REALM}/users?username=${encodeURIComponent(username)}`,
      token
    );

    if (!users || users.length === 0) {
      return res.status(500).json({ error: 'Не удалось создать пользователя' });
    }

    const userId = users[0].id;

    // Получаем ID роли
    const roleData = await httpGet(
      `${KEYCLOAK_URL}/admin/realms/${REALM}/roles/${role}`,
      token
    );

    // Назначаем роль
    await httpPostJson(
      `${KEYCLOAK_URL}/admin/realms/${REALM}/users/${userId}/role-mappings/realm`,
      [{ id: roleData.id, name: role }],
      token
    );

    // Очищаем requiredActions (Keycloak 24 добавляет VERIFY_PROFILE)
    await httpPutJson(
      `${KEYCLOAK_URL}/admin/realms/${REALM}/users/${userId}`,
      { requiredActions: [], emailVerified: true },
      token
    );

    console.log(`Зарегистрирован пользователь: ${username} (${role})`);
    res.json({ success: true, message: 'Пользователь зарегистрирован', userId });
  } catch (err) {
    console.error('Ошибка регистрации:', err);
    res.status(500).json({ error: 'Ошибка сервера при регистрации' });
  }
});

// GET /api/auth/check-username?username=xxx
// Проверяет, существует ли пользователь (для UI)
router.get('/check-username', async (req, res) => {
  try {
    const { username } = req.query;
    if (!username) {
      return res.status(400).json({ error: 'Укажите username' });
    }

    const token = await getAdminToken();
    const existing = await httpGet(
      `${KEYCLOAK_URL}/admin/realms/${REALM}/users?username=${encodeURIComponent(username)}`,
      token
    );

    res.json({ exists: existing && existing.length > 0 });
  } catch (err) {
    console.error('Ошибка проверки username:', err);
    res.status(500).json({ error: 'Ошибка сервера' });
  }
});

module.exports = router;
