# Дежурный пейджер

Мобильное Android-приложение для оповещения дежурных сотрудников. Диспетчер отправляет оповещение — дежурный получает громкое уведомление с звуком даже на заблокированном экране.

## Архитектура

```
┌──────────────┐    Socket.IO     ┌──────────────┐     Keycloak API     ┌──────────────┐
│  Android App │ ◄──────────────► │  Node.js     │ ◄──────────────────► │  Keycloak    │
│  (Kotlin)    │                  │  Сервер      │                      │  (Identity)  │
└──────────────┘                  └──────────────┘                      └──────────────┘
```

| Компонент | Технология | Порт |
|-----------|-----------|------|
| Android приложение | Kotlin, AppAuth (PKCE), Socket.IO | — |
| Backend сервер | Node.js, Express, Socket.IO | 3000 |
| Identity Provider | Keycloak 24 | 8080 |

## Возможности

- **Авторизация через Keycloak** — OpenID Connect с PKCE (без stored secrets)
- **Две роли**: дежурный и диспетчер
- **Мгновенные оповещения** — Socket.IO в реальном времени
- **Звук на максимуме** — использование STREAM_ALARM обходит тихий режим
- **Полноэкранный intent** — оповещение отображается поверх заблокированного экрана
- **Журнал событий** — диспетчер видит историю оповещений
- **Группировка дежурных** — диспетчер может организовать дежурных по группам
- **Регистрация** — пользователь может зарегистрироваться прямо из приложения
- **Автологин** — при повторном запуске приложение автоматически входит в сохранённую сессию

## Быстрый старт

### 1. Запуск сервера (Docker)

```bash
cd server
docker compose up -d
```

Это запустит:
- **Keycloak** на `http://localhost:8080`
- **Node.js сервер** на `http://localhost:3000`

При первом запуске автоматически создаются:
- Realm `pager`
- Клиент `pager-app` (public, PKCE)
- Роли: `duty`, `dispatcher`
- Тестовые пользователи:
  | Логин | Пароль | Роль |
  |-------|--------|------|
  | `duty1` | `duty123` | Дежурный |
  | `duty2` | `duty123` | Дежурный |
  | `dispatcher1` | `dispatcher123` | Диспетчер |

### 2. Сборка Android-приложения

```bash
./gradlew assembleDebug
```

APK будет в: `app/build/outputs/apk/debug/app-debug.apk`

### 3. Установка на устройство

```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

### 4. Настройка IP-адреса сервера

Откройте `app/src/main/java/com/pager/app/Config.kt` и замените IP-адрес на адрес вашего сервера:

```kotlin
const val SERVER_URL = "http://<IP_СЕРВЕРА>:3000"
const val AUTH_ENDPOINT = "http://<IP_СЕРВЕРА>:8080/realms/pager/protocol/openid-connect/auth"
const val TOKEN_ENDPOINT = "http://<IP_СЕРВЕРА>:8080/realms/pager/protocol/openid-connect/token"
```

### 5. Открытие портов (Windows Firewall)

```cmd
netsh advfirewall firewall add rule name="Pager Server" dir=in action=allow protocol=tcp localport=3000
netsh advfirewall firewall add rule name="Keycloak" dir=in action=allow protocol=tcp localport=8080
```

## Структура проекта

```
Pager/
├── app/                          # Android-приложение
│   └── src/main/java/com/pager/app/
│       ├── MainActivity.kt       # Экран входа / выбор роли
│       ├── DutyActivity.kt       # Экран дежурного
│       ├── DispatcherActivity.kt # Экран диспетчера
│       ├── AlertActivity.kt      # Экран оповещения (поверх блокировки)
│       ├── AlertService.kt       # Foreground-сервис для приёма оповещений
│       ├── SocketManager.kt      # Клиент Socket.IO
│       ├── Config.kt             # Адреса сервера и Keycloak
│       ├── RegisterActivity.kt   # Экран регистрации
│       ├── GroupManagementActivity.kt  # Управление группами
│       ├── LogActivity.kt        # Журнал событий
│       ├── GroupStorage.kt       # Локальное хранение групп
│       ├── GroupedDutyAdapter.kt # Адаптер списка дежурных
│       ├── DutyUser.kt           # Модель дежурного
│       ├── Group.kt              # Модель группы
│       └── LogEntry.kt           # Модель записи журнала
├── server/                       # Backend
│   ├── docker-compose.yml
│   ├── Dockerfile
│   ├── src/
│   │   ├── index.js              # Express + Socket.IO сервер
│   │   └── routes/
│   │       ├── auth.js           # API регистрации
│   │       └── clients.js        # API клиентов
│   └── scripts/
│       └── setup-keycloak.sh     # Автоматическая настройка Keycloak
└── build.gradle.kts
```

## Переключение на удалённый сервер

1. Разверните Docker-контейнеры на удалённом сервере
2. В `Config.kt` замените IP-адреса на адрес сервера
3. В `docker-compose.yml` измените `KC_HOSTNAME` на адрес сервера
4. Пересоберите APK: `./gradlew assembleDebug`

## Требования

- Android 8.0+ (API 26)
- Docker и Docker Compose
- Android SDK (для сборки)
- Java 11+ (для Gradle)

## Технологии

- **Язык**: Kotlin
- **Минимальная версия Android**: 8.0 (API 26)
- **Целевая версия Android**: 14 (API 34)
- **Сборка**: Gradle 9.x, AGP 8.10
- **Авторизация**: AppAuth (OpenID Connect + PKCE)
- **Realtime**: Socket.IO
- **Identity Provider**: Keycloak 24
- **Backend**: Node.js + Express
- **Контейнеризация**: Docker + Docker Compose
