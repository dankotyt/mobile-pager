#!/bin/sh
# setup-keycloak.sh
# Настраивает Keycloak: realm, client, роли, тестовых пользователей
# Запускается после старта Keycloak-контейнера

KEYCLOAK_URL="${KEYCLOAK_URL:-http://keycloak:8080}"
ADMIN_USER="${KEYCLOAK_ADMIN:-admin}"
ADMIN_PASS="${KEYCLOAK_ADMIN_PASSWORD:-admin}"
REALM="pager"
CLIENT_ID="pager-app"

echo "Ожидание Keycloak..."
until curl -sf "${KEYCLOAK_URL}/realms/master" > /dev/null 2>&1; do
  sleep 2
done
echo "Keycloak готов!"

# Получение токена администратора
TOKEN=$(curl -sf -X POST "${KEYCLOAK_URL}/realms/master/protocol/openid-connect/token" \
  -d "client_id=admin-cli" \
  -d "username=${ADMIN_USER}" \
  -d "password=${ADMIN_PASS}" \
  -d "grant_type=password" | python3 -c "import sys, json; print(json.load(sys.stdin)['access_token'])")

AUTH="Authorization: Bearer ${TOKEN}"

# 1. Создание realm
HTTP_CODE=$(curl -s -o /dev/null -w "%{http_code}" "${KEYCLOAK_URL}/admin/realms/${REALM}" -H "${AUTH}")
if [ "$HTTP_CODE" != "200" ]; then
  echo "Создание realm ${REALM}..."
  curl -sf -X POST "${KEYCLOAK_URL}/admin/realms" \
    -H "${AUTH}" -H "Content-Type: application/json" \
    -d '{
      "realm": "'"${REALM}"'",
      "enabled": true,
      "registrationAllowed": true,
      "loginWithEmailAllowed": true,
      "duplicateEmailsAllowed": false,
      "resetPasswordAllowed": true,
      "editUsernameAllowed": true,
      "bruteForceProtected": false
    }'
  echo "Realm создан."
else
  echo "Realm ${REALM} уже существует."
fi

# 2. Создание клиента (public, PKCE)
HTTP_CODE=$(curl -s -o /dev/null -w "%{http_code}" "${KEYCLOAK_URL}/admin/realms/${REALM}/clients/${CLIENT_ID}" -H "${AUTH}")
if [ "$HTTP_CODE" != "200" ]; then
  echo "Создание клиента ${CLIENT_ID}..."
  curl -sf -X POST "${KEYCLOAK_URL}/admin/realms/${REALM}/clients" \
    -H "${AUTH}" -H "Content-Type: application/json" \
    -d '{
      "clientId": "'"${CLIENT_ID}"'",
      "enabled": true,
      "publicClient": true,
      "redirectUris": ["com.pager.app:/oauth2redirect"],
      "webOrigins": ["+"],
      "directAccessGrantsEnabled": true,
      "standardFlowEnabled": true,
      "protocol": "openid-connect"
    }'
  echo "Клиент создан."
else
  echo "Клиент ${CLIENT_ID} уже существует."
fi

# 3. Создание ролей
for ROLE in duty dispatcher; do
  HTTP_CODE=$(curl -s -o /dev/null -w "%{http_code}" "${KEYCLOAK_URL}/admin/realms/${REALM}/roles/${ROLE}" -H "${AUTH}")
  if [ "$HTTP_CODE" != "200" ]; then
    echo "Создание роли ${ROLE}..."
    curl -sf -X POST "${KEYCLOAK_URL}/admin/realms/${REALM}/roles" \
      -H "${AUTH}" -H "Content-Type: application/json" \
      -d '{"name": "'"${ROLE}"'", "description": "'"${ROLE}"' role"}'
    echo "Роль ${ROLE} создана."
  else
    echo "Роль ${ROLE} уже существует."
  fi
done

# 4. Создание тестовых пользователей
create_user() {
  USERNAME=$1
  ROLE=$2
  PASSWORD=$3

  # Проверяем, существует ли пользователь
  EXISTING=$(curl -sf "${KEYCLOAK_URL}/admin/realms/${REALM}/users?username=${USERNAME}" -H "${AUTH}" | python3 -c "import sys, json; users=json.load(sys.stdin); print(len(users))" 2>/dev/null || echo "0")
  if [ "$EXISTING" != "0" ]; then
    echo "Пользователь ${USERNAME} уже существует."
    return
  fi

  echo "Создание пользователя ${USERNAME} (${ROLE})..."

  # Создаём пользователя
  curl -sf -X POST "${KEYCLOAK_URL}/admin/realms/${REALM}/users" \
    -H "${AUTH}" -H "Content-Type: application/json" \
    -d '{
      "username": "'"${USERNAME}"'",
      "enabled": true,
      "emailVerified": true,
      "credentials": [{
        "type": "password",
        "value": "'"${PASSWORD}"'",
        "temporary": false
      }]
    }'

  # Получаем ID пользователя
  USER_ID=$(curl -sf "${KEYCLOAK_URL}/admin/realms/${REALM}/users?username=${USERNAME}" \
    -H "${AUTH}" | python3 -c "import sys, json; print(json.load(sys.stdin)[0]['id'])")

  # Получаем ID роли
  ROLE_ID=$(curl -sf "${KEYCLOAK_URL}/admin/realms/${REALM}/roles/${ROLE}" \
    -H "${AUTH}" | python3 -c "import sys, json; print(json.load(sys.stdin)['id'])")

  # Назначаем роль
  curl -sf -X POST "${KEYCLOAK_URL}/admin/realms/${REALM}/users/${USER_ID}/role-mappings/realm" \
    -H "${AUTH}" -H "Content-Type: application/json" \
    -d '[{"id": "'"${ROLE_ID}"'", "name": "'"${ROLE}"'"}]'

  echo "Пользователь ${USERNAME} создан с ролью ${ROLE}."
}

# Создаём тестовых пользователей
create_user "duty1" "duty" "duty123"
create_user "duty2" "duty" "duty123"
create_user "dispatcher1" "dispatcher" "dispatcher123"

# 5. Отключаем VERIFY_PROFILE — он блокирует Direct Access Grant (Resource Owner Password)
echo "Отключение VERIFY_PROFILE..."
curl -sf -X PUT "${KEYCLOAK_URL}/admin/realms/${REALM}/authentication/required-actions/VERIFY_PROFILE" \
  -H "${AUTH}" -H "Content-Type: application/json" \
  -d '{"enabled": false}' > /dev/null 2>&1 || echo "WARN: Не удалось отключить VERIFY_PROFILE"
echo "VERIFY_PROFILE отключён."

# 6. Очищаем requiredActions у всех пользователей (VERIFY_PROFILE мог быть добавлен при создании)
USERS_JSON=$(curl -sf "${KEYCLOAK_URL}/admin/realms/${REALM}/users" -H "${AUTH}")
echo "$USERS_JSON" | python3 -c "
import sys, json
users = json.load(sys.stdin)
for u in users:
    uid = u['id']
    uname = u['username']
    print(f'{uid}|{uname}')
" 2>/dev/null | while IFS='|' read -r UID UNAME; do
  curl -sf -X PUT "${KEYCLOAK_URL}/admin/realms/${REALM}/users/${UID}" \
    -H "${AUTH}" -H "Content-Type: application/json" \
    -d '{"requiredActions":[],"emailVerified":true}' > /dev/null 2>&1
  echo "Очищены requiredActions для ${UNAME}"
done

echo ""
echo "=== Настройка Keycloak завершена ==="
echo "Realm: ${REALM}"
echo "Client: ${CLIENT_ID}"
echo "Роли: duty, dispatcher"
echo "Тестовые пользователи:"
echo "  duty1 / duty123 (дежурный)"
echo "  duty2 / duty123 (дежурный)"
echo "  dispatcher1 / dispatcher123 (диспетчер)"
