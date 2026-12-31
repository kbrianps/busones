package com.kbrianps.busones.core.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Cliente do feed público ITS da SMTR. A consulta por linha (`?servico=474`)
 * devolve só os veículos daquela linha, com sentido e shape_id, então o app
 * não precisa baixar a frota inteira nem de um backend próprio para começar.
 */
class ItsClient(
    private val baseUrl: String = DEFAULT_BASE,
    private val http: OkHttpClient = defaultHttp(),
) {
    suspend fun fetchLine(serviceCode: String): ItsPage = withContext(Dispatchers.IO) {
        val url = baseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("servico", serviceCode)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("ITS ${response.code} para linha $serviceCode")
            }
            val serverOffset = response.header("Date")?.let { date ->
                parseHttpDateMs(date)?.let { it - System.currentTimeMillis() }
            } ?: 0L
            val body = response.body?.string() ?: throw IOException("Resposta vazia do ITS")
            parseItsPage(body, serverOffset)
        }
    }

    companion object {
        const val DEFAULT_BASE = "https://its.mobilidade.rio/v1/geolocalizacao/veiculos"
        const val USER_AGENT = "Busones/0.1 (Android; Rio de Janeiro; +https://github.com/kbrianps/busones)"

        private fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

fun parseHttpDateMs(raw: String): Long? = runCatching {
    DateTimeFormatter.RFC_1123_DATE_TIME.parse(raw, Instant::from).toEpochMilli()
}.getOrNull()
