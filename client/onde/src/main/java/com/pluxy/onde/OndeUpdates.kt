package com.pluxy.onde

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal object OndeUpdates {
    private const val BASE = "https://github.com/Amau54/Pluxy/releases/download/onde-latest/"
    private const val APK = "Pluxy-Onde.apk"
    private const val MAX_MANIFEST = 64 * 1024
    private const val MAX_APK = 64L * 1024 * 1024
    private val hashPattern = Regex("[a-f0-9]{64}")
    private val hosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.MINUTES).followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val url = chain.request().url
            if (!url.isHttps || url.host !in hosts || url.port != 443)
                throw IOException("Adresse GitHub invalide.")
            chain.proceed(chain.request())
        }.build()

    data class Release(val name: String, val code: Long, val sha: String, val certs: Set<String>)

    internal fun parseManifest(text: String, packageName: String, sdk: Int): Release {
        val root = JSONObject(text)
        val entry = root.getJSONObject("apk")
        val version = entry.getString("version_name")
        val code = entry.getLong("version_code")
        val hash = entry.getString("sha256").lowercase()
        val certificates = entry.getJSONArray("signing_cert_sha256")
        val certs = (0 until certificates.length()).map { certificates.getString(it).lowercase() }.toSet()
        if (root.getInt("schema") != 1 || entry.getString("package") != packageName ||
            entry.getString("name") != APK || !version.matches(Regex("[0-9]+(?:\\.[0-9]+){1,2}")) ||
            code <= 0 || !hash.matches(hashPattern) || certs.isEmpty() || certs.any { !it.matches(hashPattern) })
            throw IOException("Publication Onde invalide.")
        if (entry.getInt("min_sdk") !in 1..sdk) throw IOException("Cette version nécessite un Android plus récent.")
        return Release(version, code, hash, certs)
    }

    private fun request(name: String) = Request.Builder().url(BASE + name).header("Cache-Control", "no-cache").build()

    suspend fun check(context: Context): Release? = withContext(Dispatchers.IO) {
        val call = http.newCall(request("ONDE_BUILD_INFO.json"))
        call.timeout().timeout(15, TimeUnit.SECONDS)
        call.execute().use { response ->
            if (response.code == 404) return@withContext null
            if (!response.isSuccessful) throw IOException("GitHub est indisponible.")
            val body = response.body ?: throw IOException("Réponse GitHub vide.")
            val bytes = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (bytes.size() + count > MAX_MANIFEST) throw IOException("Manifeste trop volumineux.")
                    bytes.write(buffer, 0, count)
                }
            }
            val release = parseManifest(bytes.toString("UTF-8"), context.packageName, Build.VERSION.SDK_INT)
            val installed = installed(context)
            if (release.code <= installed.longVersionCode) return@withContext null
            if (release.certs != certificates(installed)) throw IOException("Signature différente de celle de l’application installée.")
            release
        }
    }

    suspend fun download(context: Context, release: Release, progress: suspend (Int?) -> Unit): File =
        withContext(Dispatchers.IO) {
            val directory = File(context.cacheDir, "onde-updates").apply { mkdirs() }
            val file = File(directory, "onde-${release.code}.apk")
            if (file.isFile) {
                try { verify(context, file, release); return@withContext file }
                catch (_: IOException) { file.delete() }
            }
            directory.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - TimeUnit.DAYS.toMillis(2) }
                ?.forEach { it.delete() }
            val partial = File.createTempFile("onde-", ".part", directory)
            val call = http.newCall(request(APK))
            val cancellation = CoroutineScope(currentCoroutineContext()).launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Téléchargement indisponible.")
                    val body = response.body ?: throw IOException("Réponse GitHub vide.")
                    val size = body.contentLength()
                    if (size > MAX_APK) throw IOException("APK trop volumineuse.")
                    body.byteStream().use { input ->
                        partial.outputStream().use { output ->
                            val buffer = ByteArray(65536)
                            var total = 0L
                            var last = -1
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > MAX_APK) throw IOException("APK trop volumineuse.")
                                output.write(buffer, 0, count)
                                val percent = if (size > 0) (total * 100 / size).toInt().coerceIn(0, 100) else 0
                                if (percent != last) {
                                    last = percent
                                    progress(percent.takeIf { size > 0 })
                                }
                            }
                            if (size > 0 && total != size) throw IOException("Téléchargement incomplet.")
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                verify(context, partial, release)
                if (!partial.renameTo(file)) throw IOException("Impossible de préparer l’APK.")
                file
            } finally { cancellation.cancel(); partial.delete() }
        }

    @Suppress("DEPRECATION")
    fun verify(context: Context, file: File, release: Release) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        if (hex(digest.digest()) != release.sha) throw IOException("Empreinte de l’APK incorrecte.")
        val installed = installed(context)
        val apk = context.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw IOException("APK invalide.")
        if (apk.packageName != context.packageName || apk.longVersionCode != release.code ||
            apk.versionName != release.name || release.code <= installed.longVersionCode ||
            release.certs != certificates(installed) || release.certs != certificates(apk))
            throw IOException("L’APK ne correspond pas à cette installation d’Onde.")
    }

    @Suppress("DEPRECATION")
    internal fun installed(context: Context): PackageInfo =
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)

    private fun certificates(info: PackageInfo): Set<String> =
        info.signingInfo?.apkContentsSigners.orEmpty().map {
            hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray()))
        }.toSet()

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
}