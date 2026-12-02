package com.pluxy.tv.api

import com.pluxy.tv.PluxyApplication
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.UUID

/** Erreur réseau lisible (statut HTTP + détail) — évite les messages opaques. */
class ApiException(val code: Int, message: String) : IOException(message)

/** Client réseau Pluxy (OkHttp + Moshi). Toutes les méthodes sont suspend. */
class PluxyApi(val baseUrl: String, val sessionId: String = UUID.randomUUID().toString(), timeoutMs: Long? = null,
    val profileId: String = com.pluxy.tv.ui.FamilyProfileSelection.selected(baseUrl)) {

    init { require(sessionId.matches(Regex("[A-Za-z0-9_-]{8,64}"))) }

    private val serverHost = runCatching { URI(baseUrl).host }.getOrNull().orEmpty()
    private val sameServerOnly = Interceptor { chain ->
        if (!LanUrlPolicy.isSameServer(baseUrl, chain.request().url.toString())) {
            throw IOException("Requête hors du serveur Pluxy sélectionné")
        }
        chain.proceed(chain.request().newBuilder().header("X-Pluxy-Session", sessionId).header("X-Pluxy-Profile", profileId).build())
    }

    private val http = OkHttpClient.Builder()
        .dns(object : Dns {
            override fun lookup(hostname: String) =
                if (!hostname.equals(serverHost, ignoreCase = true)) {
                    throw UnknownHostException("Hôte différent du serveur Pluxy sélectionné")
                } else {
                    LanUrlPolicy.resolveTrustedHost(hostname)
                }
            }
        )
        // L'intercepteur applicatif couvre les URL HLS ; le réseau couvre aussi les
        // éventuelles redirections suivies en interne par OkHttp.
        .addInterceptor(sameServerOnly)
        .addNetworkInterceptor(sameServerOnly)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .apply {
            if (timeoutMs != null) {
                require(timeoutMs > 0)
                connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            }
        }
        .build()

    private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    private val jsonMedia = "application/json".toMediaType()
    private val previewHttp = http.newBuilder().callTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()

    fun abs(relative: String): String {
        val resolved = LanUrlPolicy.resolveSameServer(baseUrl, relative)
        val url = resolved.toHttpUrl()
        return if (url.encodedPath.startsWith("/stream/hls/") || url.encodedPath.startsWith("/stream/convert/")) {
            url.newBuilder().setQueryParameter("session", sessionId).build().toString()
        } else resolved
    }

    /** Used by isolated background senders when their session changes. */
    fun close() {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    suspend fun seekPreview(itemId: String, positionMs: Long): ByteArray? = withContext(Dispatchers.IO) {
        val path = "/api/library/items/${android.net.Uri.encode(itemId)}/preview?position=${positionMs.coerceAtLeast(0) / 1000}"
        val request = Request.Builder().url(abs(path)).build()
        previewHttp.newCall(request).awaitResult { response ->
            if (response.code == 202) return@awaitResult null
            if (!response.isSuccessful) throw ApiException(response.code, "Aperçu indisponible")
            val body = response.body ?: return@awaitResult null
            require(body.contentLength() <= 256 * 1024) { "Aperçu trop volumineux" }
            body.byteStream().use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 256 * 1024) { "Aperçu trop volumineux" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        }
    }

    // --- Helpers --------------------------------------------------------- //
    private fun Response.bodyOrThrow(maxBytes: Int = MAX_JSON_BYTES): String {
        if (!isSuccessful) {
            throw ApiException(code, "Serveur: HTTP $code ${message}".trim())
        }
        val responseBody = body ?: return ""
        val announced = responseBody.contentLength()
        if (announced > maxBytes) throw ApiException(413, "Réponse serveur trop volumineuse")
        val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
        responseBody.byteStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) throw ApiException(413, "Réponse serveur trop volumineuse")
                out.write(buffer, 0, count)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private suspend inline fun <reified T> getJson(path: String): T = http
        .newCall(Request.Builder().url("$baseUrl$path").build())
        .awaitResult { resp ->
            val body = resp.bodyOrThrow()
            moshi.adapter(T::class.java).fromJson(body)
                ?: throw ApiException(resp.code, "Réponse vide pour $path")
        }

    // --- Endpoints ------------------------------------------------------- //
    suspend fun chapters(itemId: String): List<com.pluxy.tv.player.MediaChapter> = withContext(Dispatchers.IO) {
        getJson<Array<com.pluxy.tv.player.MediaChapter>>("/api/library/items/${android.net.Uri.encode(itemId)}/chapters").toList()
    }
    suspend fun familyProfiles(): List<com.pluxy.tv.ui.FamilyProfile> = withContext(Dispatchers.IO) {
        getJson<Array<com.pluxy.tv.ui.FamilyProfile>>("/api/profiles").toList()
    }
    data class MetadataMatch(val id: Int, val title: String, val year: String = "")
    suspend fun searchMatches(itemId: String, query: String): List<MetadataMatch> = withContext(Dispatchers.IO) {
        getJson<Array<MetadataMatch>>("/api/library/items/${android.net.Uri.encode(itemId)}/matches?q=${java.net.URLEncoder.encode(query, "UTF-8")}").toList()
    }
    suspend fun chooseMatch(itemId: String, tmdbId: Int) = withContext(Dispatchers.IO) {
        val body = org.json.JSONObject().put("tmdb_id", tmdbId).toString().toRequestBody(jsonMedia)
        http.newCall(Request.Builder().url("$baseUrl/api/library/items/${android.net.Uri.encode(itemId)}/match").post(body).build())
            .awaitResult { it.bodyOrThrow(); Unit }
    }
    suspend fun createFamilyProfile(name: String): com.pluxy.tv.ui.FamilyProfile = withContext(Dispatchers.IO) {
        val body = org.json.JSONObject().put("name", name).toString().toRequestBody(jsonMedia)
        http.newCall(Request.Builder().url("$baseUrl/api/profiles").post(body).build()).awaitResult { response ->
            moshi.adapter(com.pluxy.tv.ui.FamilyProfile::class.java).fromJson(response.bodyOrThrow())
                ?: throw ApiException(response.code, "Profil non enregistré")
        }
    }
    suspend fun listItems(query: LibraryRequest = LibraryRequest()): List<MediaItem> = withContext(Dispatchers.IO) {
        repeat(2) { attempt ->
            try {
                return@withContext collectLibraryPages { offset, revision ->
                    getJson<LibraryPage>(query.path(500, offset, revision))
                }
            } catch (error: ApiException) {
                if (error.code in setOf(404, 405)) return@withContext legacyListItems()
                if (error.code != 409 || attempt == 1) throw error
            }
        }
        throw ApiException(409, "La bibliothèque a changé pendant le chargement")
    }

    suspend fun libraryPage(query: LibraryRequest, offset: Int = 0, revision: String? = null): LibraryPage =
        withContext(Dispatchers.IO) { getJson(query.path(100, offset, revision)) }

    suspend fun libraryFacets(kind: String = "all"): LibraryFacets = withContext(Dispatchers.IO) {
        val suffix = if (kind == "all") "" else "?kind=" + java.net.URLEncoder.encode(kind, "UTF-8")
        getJson("/api/library/facets$suffix")
    }

    suspend fun libraryOverview(): LibraryOverview = withContext(Dispatchers.IO) {
        getJson("/api/library/home")
    }

    private suspend fun legacyListItems(): List<MediaItem> =
        http.newCall(Request.Builder().url("$baseUrl/api/library/items").build())
            .awaitResult { resp ->
                val body = resp.bodyOrThrow()
                val type = Types.newParameterizedType(List::class.java, MediaItem::class.java)
                moshi.adapter<List<MediaItem>>(type).fromJson(body) ?: emptyList()
            }

    suspend fun rescan(): Unit = withContext(Dispatchers.IO) {
        http.newCall(
            Request.Builder().url("$baseUrl/api/library/scan")
                .post("".toRequestBody(jsonMedia)).build()
        ).awaitResult { it.bodyOrThrow() }
    }

    /** Relance l'enrichissement TMDB/OMDb (affiches, synopsis, notes) en arrière-plan. */
    suspend fun refreshMetadata(): Unit = withContext(Dispatchers.IO) {
        http.newCall(
            Request.Builder().url("$baseUrl/api/library/refresh-metadata")
                .post("".toRequestBody(jsonMedia)).build()
        ).awaitResult { it.bodyOrThrow() }
    }

    suspend fun scanStatus(): ScanStatus =
        withContext(Dispatchers.IO) { getJson("/api/library/scan-status") }

    suspend fun clientRuntime(): ClientRuntime =
        withContext(Dispatchers.IO) { getJson("/api/settings/client") }

    suspend fun metadata(itemId: String, refresh: Boolean = false): MovieMetadata? =
        withContext(Dispatchers.IO) {
            networkOrNull {
                getJson<MovieMetadata>(
                    "/api/library/items/$itemId/metadata" + if (refresh) "?refresh=true" else ""
                )
            }
        }

    suspend fun serverInfo(): ServerInfo? =
        withContext(Dispatchers.IO) { networkOrNull { getJson<ServerInfo>("/api/server/info") } }

    @OptIn(UnstableApi::class)
    suspend fun decide(itemId: String, audioFallbackLevel: Int = 0, failedAudioCodec: String? = null, originalVideo: Boolean = false): PlaybackDecision = withContext(Dispatchers.IO) {
        requestDecision("/api/playback/decide", itemId, audioFallbackLevel, failedAudioCodec, originalVideo)
    }

    suspend fun discTitles(itemId: String): DiscCatalogue = withContext(Dispatchers.IO) {
        http.newBuilder().readTimeout(95, TimeUnit.SECONDS).build()
            .newCall(Request.Builder().url("$baseUrl/api/discs/$itemId").build())
            .awaitResult { response ->
                moshi.adapter(DiscCatalogue::class.java).fromJson(response.bodyOrThrow())
                    ?: throw ApiException(response.code, "Contenu du disque illisible")
            }
    }

    sealed interface DiscMenuFrame {
        data object Pending : DiscMenuFrame
        data class Image(val jpeg: ByteArray) : DiscMenuFrame
        data class Selected(val key: String, val positionMs: Long) : DiscMenuFrame
    }

    private fun Response.discMenuError(): ApiException {
        val detail = runCatching { org.json.JSONObject(peekBody(4096).string()).optString("detail") }.getOrNull()
        return ApiException(code, detail?.takeIf(String::isNotBlank) ?: "Menu Blu-ray indisponible (HTTP $code).")
    }

    suspend fun openDiscMenu(itemId: String): String = withContext(Dispatchers.IO) {
        val path = "/api/discs/${android.net.Uri.encode(itemId)}/original-menu"
        http.newCall(Request.Builder().url(abs(path)).post(ByteArray(0).toRequestBody()).build())
            .awaitResult { response ->
                if (!response.isSuccessful) throw response.discMenuError()
                val value = moshi.adapter(DiscMenuSession::class.java).fromJson(response.bodyOrThrow())?.session
                value?.takeIf { it.matches(Regex("[a-f0-9]{32}")) }
                    ?: throw IOException("Session Blu-ray invalide.")
            }
    }

    suspend fun discMenuFrame(session: String, action: String?): DiscMenuFrame = withContext(Dispatchers.IO) {
        val url = abs("/api/disc-menu/$session").toHttpUrl().newBuilder()
        val request = Request.Builder()
        if (action != null) {
            url.addQueryParameter("action", action)
            request.post(ByteArray(0).toRequestBody())
        }
        http.newCall(request.url(url.build()).build()).awaitResult { response ->
            when (response.code) {
                202 -> DiscMenuFrame.Pending
                204 -> DiscMenuFrame.Selected(
                    response.header("X-Pluxy-Disc-Title") ?: throw IOException("Titre Blu-ray manquant."),
                    response.header("X-Pluxy-Disc-Position")?.toLongOrNull()?.coerceAtLeast(0) ?: 0
                )
                200 -> {
                    val image = response.body ?: throw IOException("Image Blu-ray manquante.")
                    val maximum = 512 * 1024
                    val bytes = image.byteStream().use { input ->
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val size = input.read(buffer)
                            if (size < 0) break
                            if (out.size() + size > maximum) throw IOException("Image Blu-ray trop grande.")
                            out.write(buffer, 0, size)
                        }
                        out.toByteArray()
                    }
                    DiscMenuFrame.Image(bytes)
                }
                else -> throw response.discMenuError()
            }
        }
    }

    suspend fun closeDiscMenu(session: String) {
        http.newCall(Request.Builder().url(abs("/api/disc-menu/$session")).delete().build())
            .awaitResult { Unit }
    }

    suspend fun diagnose(itemId: String): PlaybackDecision = withContext(Dispatchers.IO) {
        requestDecision("/api/playback/diagnose", itemId)
    }

    @OptIn(UnstableApi::class)
    private suspend fun requestDecision(path: String, itemId: String, audioFallbackLevel: Int = 0, failedAudioCodec: String? = null, originalVideo: Boolean = false): PlaybackDecision {
        val detected = DeviceProfile.capabilities()
        val audio = com.pluxy.tv.player.AudioOutputPolicy.capabilities(detected,
            com.pluxy.tv.player.AudioOutputMode.fromKey(PluxyApplication.audioOutputMode(PluxyApplication.instance)),
            audioFallbackLevel, failedAudioCodec)
        val capabilities = if (originalVideo) com.pluxy.tv.player.AudioOutputPolicy.originalVideoCapabilities(audio) else audio
        val payload = DecideRequest(itemId, capabilities)
        val json = moshi.adapter(DecideRequest::class.java).toJson(payload)
        val req = Request.Builder()
            .url("$baseUrl$path")
            .post(json.toRequestBody(jsonMedia))
            .build()
        val decisionHttp = if (itemId.contains("~")) http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build() else http
        return decisionHttp.newCall(req).awaitResult { resp ->
            val body = resp.bodyOrThrow()
            moshi.adapter(PlaybackDecision::class.java).fromJson(body)
                ?: throw ApiException(resp.code, "Décision de lecture illisible")
        }
    }

    suspend fun getProgress(itemId: String): PlaybackProgress =
        withContext(Dispatchers.IO) {
            try { getJson<PlaybackProgress>("/api/playback/progress/$itemId") }
            catch (error: ApiException) {
                if (error.code == 404) PlaybackProgress() else throw error
            }
        }

    suspend fun setProgress(itemId: String, positionMs: Long, durationMs: Long, sequence: Long? = null) {
        withContext(Dispatchers.IO) {
            val ordered = sequence?.let { ",\"session_id\":\"$sessionId\",\"sequence\":$it" }.orEmpty()
            val json = """{"position_ms":$positionMs,"duration_ms":$durationMs$ordered}"""
            http.newCall(
                Request.Builder().url("$baseUrl/api/playback/progress/$itemId")
                    .post(json.toRequestBody(jsonMedia)).build()
            ).awaitResult { it.bodyOrThrow() }
        }
    }

    /** Configuration serveur complète (menu Réglages avancés). */
    suspend fun getSettings(): ServerConfig =
        withContext(Dispatchers.IO) { getJson("/api/settings") }

    /**
     * Applique un patch partiel à la config serveur et renvoie la config à jour.
     * `patchJson` ex. : {"transcoding":{"hdr_tone_mapping":"never"}}
     */
    suspend fun patchSettings(patchJson: String): ServerConfig =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("$baseUrl/api/settings")
                .patch(patchJson.toRequestBody(jsonMedia))
                .build()
            http.newCall(req).awaitResult { resp ->
                val body = resp.bodyOrThrow()
                moshi.adapter(ServerConfig::class.java).fromJson(body)
                    ?: throw ApiException(resp.code, "Réglages illisibles")
            }
        }

    suspend fun stopHls(itemId: String) {
        withContext(Dispatchers.IO) {
            networkOrNull {
                http.newCall(
                    Request.Builder().url(abs("/stream/hls/$itemId")).delete().build()
                ).awaitResult { it.bodyOrThrow() }
            }
        }
    }

    companion object {
        private const val MAX_JSON_BYTES = 8 * 1024 * 1024

        fun create(sessionId: String = UUID.randomUUID().toString()): PluxyApi =
            PluxyApi(PluxyApplication.serverBaseUrl(PluxyApplication.instance), sessionId)
    }
}
