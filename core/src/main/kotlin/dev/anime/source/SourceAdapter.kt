package dev.anime.source

import dev.anime.model.SearchHit
import dev.anime.model.StreamHit
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import java.util.concurrent.TimeUnit

/** Shared per-request state handed to every adapter. */
class SourceContext(
    val http: HttpClient,
    val timeoutMs: Long = 6_000,
)

fun buildHttpClient(userAgent: String): HttpClient = HttpClient(OkHttp) {
    engine {
        config {
            retryOnConnectionFailure(true)
            dispatcher(
                Dispatcher().apply {
                    maxRequests = 128
                    maxRequestsPerHost = 16
                },
            )
            connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        }
    }
    install(HttpTimeout) {
        requestTimeoutMillis = 8_000
        connectTimeoutMillis = 3_000
        socketTimeoutMillis = 8_000
    }
    expectSuccess = false
    followRedirects = true
    defaultRequest {
        header(HttpHeaders.UserAgent, userAgent)
        header(HttpHeaders.AcceptLanguage, "en-US,en;q=0.9")
    }
}
