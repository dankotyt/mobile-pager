// Config.kt
package com.pager.app

/**
 * Единое место для адресов сервера/Keycloak.
 *
 * === РЕЖИМЫ ===
 * ТЕСТ: локальный Docker-сервер на ПК (192.168.0.198)
 * ПРОД: удалённый сервер (90.62.64.112)
 *
 * Для переключения — раскомментируйте нужные строки и закомментируйте текущие.
 */
object Config {

    // ======================== ТЕСТ (локальный сервер) ========================
    const val SERVER_URL = "http://192.168.0.198:3000"
    const val AUTH_ENDPOINT = "http://192.168.0.198:8080/realms/pager/protocol/openid-connect/auth"
    const val TOKEN_ENDPOINT = "http://192.168.0.198:8080/realms/pager/protocol/openid-connect/token"
    // ========================================================================

    // ======================== ПРОД (удалённый сервер) ========================
    // const val SERVER_URL = "http://90.62.64.112:3000"
    // const val AUTH_ENDPOINT = "http://90.62.64.112:8080/realms/pager/protocol/openid-connect/auth"
    // const val TOKEN_ENDPOINT = "http://90.62.64.112:8080/realms/pager/protocol/openid-connect/token"
    // ========================================================================

    const val CLIENT_ID = "pager-app"
    const val REDIRECT_URI = "com.pager.app:/oauth2redirect"
}
