package com.university.messenger.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

object ApiClient {
    val http: HttpClient by lazy {
        HttpClient(OkHttp) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
            install(HttpTimeout)
            install(WebSockets)
            HttpResponseValidator {
                validateResponse { response ->
                    val sentToken = response.call.request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
                    if (response.status == HttpStatusCode.Unauthorized && sentToken != null) {
                        SessionStore.expire(sentToken)
                    }
                }
            }
        }
    }
}
