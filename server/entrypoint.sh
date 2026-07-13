#!/bin/sh
# Запускаем настройку Keycloak в фоне, затем Node.js сервер
/app/scripts/setup-keycloak.sh &
exec node src/index.js
