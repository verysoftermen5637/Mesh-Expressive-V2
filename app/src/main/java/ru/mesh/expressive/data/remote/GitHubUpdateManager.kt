package ru.mesh.expressive.data.remote

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import ru.mesh.expressive.BuildConfig
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class GitHubReleaseInfo(
    val tagName: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?
)

class GitHubUpdateManager {

    companion object {
        private const val GITHUB_REPO = "verysoftermen5637/Mesh-Expressive-V2"
        private const val PARALLEL_CHUNKS = 6
        private const val MIN_PARALLEL_BYTES = 1024L * 1024L
        private const val BUFFER_SIZE = 32 * 1024
    }

    private fun buildDownloadClient(): OkHttpClient {
        val dispatcher = Dispatcher().apply {
            maxRequests = 12
            maxRequestsPerHost = 8
        }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    suspend fun checkForUpdates(): GitHubReleaseInfo? = withContext(Dispatchers.IO) {
        try {
            val url = URL("https://api.github.com/repos/$GITHUB_REPO/releases/latest")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "MeshExpressive-Android")
                setRequestProperty("Accept", "application/vnd.github+json")
            }

            if (connection.responseCode in 200..299) {
                val responseText = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(responseText)
                val tagName = json.optString("tag_name", "")
                val name = json.optString("name", tagName)
                val body = json.optString("body", "")
                val htmlUrl = json.optString("html_url", "https://github.com/$GITHUB_REPO/releases/latest")

                var apkDownloadUrl: String? = null
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val assetName = asset.optString("name", "")
                        if (assetName.endsWith(".apk", ignoreCase = true)) {
                            apkDownloadUrl = if (asset.has("browser_download_url")) asset.getString("browser_download_url") else null
                            break
                        }
                    }
                }

                val currentVersion = BuildConfig.VERSION_NAME
                if (isNewerVersion(tagName, currentVersion)) {
                    return@withContext GitHubReleaseInfo(
                        tagName = tagName,
                        name = name,
                        body = body,
                        htmlUrl = htmlUrl,
                        apkDownloadUrl = apkDownloadUrl
                    )
                }
            }
        } catch (_: Exception) {}
        null
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        try {
            val cleanRemote = remoteTag.trim().removePrefix("v").removePrefix("V")
            val cleanCurrent = currentVersion.trim().removePrefix("v").removePrefix("V")
            val rParts = cleanRemote.split(".").mapNotNull { it.toIntOrNull() }
            val cParts = cleanCurrent.split(".").mapNotNull { it.toIntOrNull() }

            val maxLen = maxOf(rParts.size, cParts.size)
            for (i in 0 until maxLen) {
                val r = rParts.getOrElse(i) { 0 }
                val c = cParts.getOrElse(i) { 0 }
                if (r > c) return true
                if (r < c) return false
            }
        } catch (_: Exception) {}
        return false
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        tagName: String,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val safeTag = tagName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val outFile = File(context.cacheDir, "mesh_update_$safeTag.apk")
        val tempFile = File(context.cacheDir, "mesh_update_$safeTag.apk.part")
        if (outFile.exists()) outFile.delete()
        if (tempFile.exists()) tempFile.delete()

        val client = buildDownloadClient()
        try {
            val probe = probeRemoteFile(client, downloadUrl)
            val downloadedOk = if (probe != null && probe.acceptsRanges && probe.contentLength >= MIN_PARALLEL_BYTES) {
                runCatching {
                    downloadParallel(client, probe.resolvedUrl, probe.contentLength, tempFile, onProgress)
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    if (tempFile.exists()) tempFile.delete()
                }.isSuccess
            } else {
                false
            }

            if (!downloadedOk) {
                downloadSingleStream(client, probe?.resolvedUrl ?: downloadUrl, tempFile, onProgress)
            }

            if (outFile.exists()) outFile.delete()
            if (!tempFile.renameTo(outFile)) {
                tempFile.copyTo(outFile, overwrite = true)
                tempFile.delete()
            }
            onProgress(1f)
            Result.success(outFile)
        } catch (e: CancellationException) {
            if (tempFile.exists()) tempFile.delete()
            throw e
        } catch (e: Exception) {
            if (tempFile.exists()) tempFile.delete()
            Result.failure(e)
        }
    }

    private data class RemoteProbe(
        val resolvedUrl: String,
        val contentLength: Long,
        val acceptsRanges: Boolean
    )

    private fun probeRemoteFile(client: OkHttpClient, url: String): RemoteProbe? {
        return try {
            val req = Request.Builder()
                .url(url)
                .head()
                .addHeader("User-Agent", "MeshExpressive-Android")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val acceptRanges = resp.header("Accept-Ranges").orEmpty()
                val supportsRanges = acceptRanges.contains("bytes", ignoreCase = true)
                RemoteProbe(
                    resolvedUrl = resp.request.url.toString(),
                    contentLength = len,
                    acceptsRanges = supportsRanges
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun downloadParallel(
        client: OkHttpClient,
        url: String,
        totalBytes: Long,
        targetFile: File,
        onProgress: (Float) -> Unit
    ) = coroutineScope {
        RandomAccessFile(targetFile, "rw").use { raf ->
            raf.setLength(totalBytes)
        }

        val chunkSize = totalBytes / PARALLEL_CHUNKS
        val totalDownloaded = AtomicLong(0L)
        val lastReportedBytes = AtomicLong(0L)

        val jobs = (0 until PARALLEL_CHUNKS).map { index ->
            val start = index * chunkSize
            val end = if (index == PARALLEL_CHUNKS - 1) totalBytes - 1L else (start + chunkSize - 1L)
            async(Dispatchers.IO) {
                val req = Request.Builder()
                    .url(url)
                    .addHeader("User-Agent", "MeshExpressive-Android")
                    .addHeader("Range", "bytes=$start-$end")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code != 206) {
                        throw IllegalStateException("Range not honored: HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Пустой ответ чанка $index")
                    body.byteStream().use { input ->
                        RandomAccessFile(targetFile, "rw").use { raf ->
                            raf.seek(start)
                            val buf = ByteArray(BUFFER_SIZE)
                            var offset = start
                            var read: Int
                            while (input.read(buf).also { read = it } != -1) {
                                val remaining = (end - offset + 1L).toInt().coerceAtMost(read)
                                if (remaining <= 0) break
                                raf.write(buf, 0, remaining)
                                offset += remaining
                                val sum = totalDownloaded.addAndGet(remaining.toLong())
                                val prev = lastReportedBytes.get()
                                if (sum - prev >= 64 * 1024 || sum >= totalBytes) {
                                    if (lastReportedBytes.compareAndSet(prev, sum)) {
                                        onProgress((sum.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        jobs.awaitAll()
    }

    private fun downloadSingleStream(
        client: OkHttpClient,
        url: String,
        targetFile: File,
        onProgress: (Float) -> Unit
    ) {
        val req = Request.Builder()
            .url(url)
            .addHeader("User-Agent", "MeshExpressive-Android")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IllegalStateException("Пустой ответ")
            val totalBytes = body.contentLength()
            body.byteStream().use { input ->
                targetFile.outputStream().use { output ->
                    val buf = ByteArray(BUFFER_SIZE)
                    var downloaded = 0L
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        output.write(buf, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                    output.flush()
                }
            }
        }
    }
}
