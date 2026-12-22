package com.fearmikey.hearthremote.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.scale
import com.fearmikey.hearthremote.appContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Opt-in app icons (Settings → Apps → Show app icons, off by default). The only internet traffic
 * the app makes: an App Store lookup by bundle id on itunes.apple.com, then the icon image from
 * Apple's image CDN (*.mzstatic.com). Pure helpers live here so they are JVM-testable.
 */
object AppIconLookup {
    /** Cap for the lookup JSON (a typical answer is 4-6 KB). */
    const val MAX_LOOKUP_BYTES = 256 * 1024
    /** Cap for the downloaded icon image (512 px JPEGs are about 10-60 KB). */
    const val MAX_ICON_BYTES = 512 * 1024

    /**
     * Lookups to try in order. The default (iOS) listing first: its icons are square like the app
     * tiles, while tvOS store icons are 5:3 landscape (512 x 307) and lose their sides in a square.
     * Then the tvOS store (`entity=tvSoftware`) for apps that only exist on tvOS. US storefront (no
     * country parameter).
     */
    fun lookupUrls(bundleId: String): List<String> {
        val id = URLEncoder.encode(bundleId, "UTF-8")
        return listOf(
            "https://itunes.apple.com/lookup?bundleId=$id",
            "https://itunes.apple.com/lookup?bundleId=$id&entity=tvSoftware",
        )
    }

    private val ARTWORK_KEYS = listOf("artworkUrl512", "artworkUrl100", "artworkUrl60")

    /**
     * The best artwork URL in an iTunes lookup answer (`{"resultCount":1,"results":[{..."artworkUrl512":"https://..."}]}`),
     * or null when there is no result or no artwork. Only the string values of the artwork keys are
     * read, so the rest of the (large, changing) answer doesn't matter.
     */
    fun parseArtworkUrl(json: String): String? {
        val count = Regex("\"resultCount\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull()
        if (count == 0) return null
        for (key in ARTWORK_KEYS) {
            val m = Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json) ?: continue
            val url = unescapeJson(m.groupValues[1]).trim()
            if (url.isNotEmpty()) return url
        }
        return null
    }

    private fun unescapeJson(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'u' -> if (i + 5 < s.length) {
                        s.substring(i + 2, i + 6).toIntOrNull(16)?.let { out.append(it.toChar()) }
                        i += 6; continue
                    }
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    else -> out.append(n)
                }
                i += 2
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }

    /** Only https to Apple's own hosts: the lookup host and the image CDN. No other host is ever contacted. */
    fun isAllowedUrl(url: String): Boolean {
        val u = runCatching { URI(url) }.getOrNull() ?: return false
        if (!u.scheme.equals("https", ignoreCase = true)) return false
        if (u.rawUserInfo != null) return false
        if (u.port != -1 && u.port != 443) return false
        val host = u.host?.lowercase()?.trimEnd('.') ?: return false
        return host == "mzstatic.com" || host.endsWith(".mzstatic.com") || host == "apple.com" || host.endsWith(".apple.com")
    }
}

/** How long cached icons (and "this app has no icon" answers) are used before asking again. */
object IconCachePolicy {
    const val ICON_MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
    const val NEGATIVE_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    /** A timestamp in the future (clock changed) counts as stale, so it refreshes instead of sticking. */
    fun isFresh(savedAtMs: Long, nowMs: Long, negative: Boolean): Boolean {
        val age = nowMs - savedAtMs
        return age >= 0 && age < if (negative) NEGATIVE_MAX_AGE_MS else ICON_MAX_AGE_MS
    }

    /** Cache file base name: SHA-256 of the bundle id, so ids never become paths. */
    fun fileBase(bundleId: String): String =
        MessageDigest.getInstance("SHA-256").digest(bundleId.toByteArray()).joinToString("") { "%02x".format(it) }
}

/**
 * Icon cache under cacheDir/app-icons: `<sha>.png` (128 px icon) or an empty `<sha>.none` when the
 * App Store has no icon (Apple's built-in apps). At most [MAX_CONCURRENT] requests at a time, and
 * nothing at all while [enabled] is false. A failed request (offline, rate limit) keeps a stale icon
 * if there is one and is retried on the next app start; it is not cached as "no icon".
 */
class AppIconRepository(
    private val dir: File,
    private val enabled: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private sealed interface Fetch {
        class Icon(val png: ByteArray, val bitmap: Bitmap) : Fetch
        data object NoIcon : Fetch
        data object Failed : Fetch
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val permits = Semaphore(MAX_CONCURRENT)
    private val memory = ConcurrentHashMap<String, ImageBitmap>()
    /** Bundle ids with no icon (or a failed request) in this process: no more requests until restart. */
    private val misses = ConcurrentHashMap.newKeySet<String>()
    private val inflight = ConcurrentHashMap<String, Deferred<ImageBitmap?>>()

    /** Already loaded icon, for the first frame (avoids a letter-tile flash on recomposition). */
    fun cached(bundleId: String): ImageBitmap? = if (enabled()) memory[bundleId] else null

    /** Apple's built-in apps have local tiles ([BuiltInApps]) and are never looked up. */
    suspend fun icon(bundleId: String): ImageBitmap? {
        if (!enabled() || bundleId.isBlank() || BuiltInApps.byBundleId(bundleId) != null) return null
        memory[bundleId]?.let { return it }
        if (bundleId in misses) return null
        val job = inflight.computeIfAbsent(bundleId) { id ->
            scope.async { try { load(id) } finally { inflight.remove(id) } }
        }
        return job.await()
    }

    /** Setting turned off: stop requests and delete every cached icon. */
    fun clear() {
        scope.coroutineContext.cancelChildren()
        inflight.clear()
        memory.clear()
        misses.clear()
        dir.deleteRecursively()
    }

    private suspend fun load(bundleId: String): ImageBitmap? {
        val base = IconCachePolicy.fileBase(bundleId)
        val png = File(dir, "$base.png")
        val none = File(dir, "$base.none")
        val now = clock()
        val stale = if (png.isFile) BitmapFactory.decodeFile(png.path) else null
        if (stale != null && IconCachePolicy.isFresh(png.lastModified(), now, negative = false)) {
            return stale.asImageBitmap().also { memory[bundleId] = it }
        }
        if (stale == null && none.isFile && IconCachePolicy.isFresh(none.lastModified(), now, negative = true)) {
            misses += bundleId
            return null
        }
        val result = permits.withPermit { if (enabled()) fetch(bundleId) else Fetch.Failed }
        if (!enabled()) return null
        return when (result) {
            is Fetch.Icon -> {
                quietly {
                    dir.mkdirs()
                    val tmp = File(dir, "$base.tmp")
                    tmp.writeBytes(result.png)
                    if (!tmp.renameTo(png)) tmp.delete()
                    none.delete()
                }
                result.bitmap.asImageBitmap().also { memory[bundleId] = it }
            }
            Fetch.NoIcon -> {
                quietly { dir.mkdirs(); png.delete(); none.writeBytes(ByteArray(0)); none.setLastModified(now) }
                misses += bundleId
                null
            }
            Fetch.Failed -> stale?.asImageBitmap()?.also { memory[bundleId] = it } ?: run { misses += bundleId; null }
        }
    }

    /** Cache writes are best effort: a full disk only means the icon is fetched again next time. */
    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (e: java.io.IOException) {
            // ignored: best effort
        } catch (e: SecurityException) {
            // ignored: best effort
        }
    }

    private fun fetch(bundleId: String): Fetch {
        var artwork: String? = null
        for (url in AppIconLookup.lookupUrls(bundleId)) {
            val body = get(url, AppIconLookup.MAX_LOOKUP_BYTES) ?: return Fetch.Failed
            artwork = AppIconLookup.parseArtworkUrl(String(body, Charsets.UTF_8))
            if (artwork != null) break
        }
        if (artwork == null || !AppIconLookup.isAllowedUrl(artwork)) return Fetch.NoIcon
        val bytes = get(artwork, AppIconLookup.MAX_ICON_BYTES) ?: return Fetch.Failed
        val bitmap = decodeScaled(bytes, ICON_PX) ?: return Fetch.NoIcon
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return Fetch.Icon(out.toByteArray(), bitmap)
    }

    /** GET with timeouts, no redirects (they could leave the allow-list) and a size cap; null on any failure. */
    private fun get(url: String, maxBytes: Int): ByteArray? {
        if (!AppIconLookup.isAllowedUrl(url)) return null
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            return null
        }
        return try {
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            if (conn.contentLengthLong > maxBytes) return null
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > maxBytes) return null
                }
                out.toByteArray()
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun decodeScaled(bytes: ByteArray, px: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= px && bounds.outHeight / (sample * 2) >= px) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = px.toFloat() / maxOf(decoded.width, decoded.height)
        if (scale >= 1f) return decoded
        return decoded.scale((decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1))
    }

    companion object {
        const val MAX_CONCURRENT = 4
        const val ICON_PX = 128
        private const val TIMEOUT_MS = 8_000
        const val DIR_NAME = "app-icons"
    }
}

/** Process-wide icon repository, created on first use. */
object AppIcons {
    @Volatile private var instance: AppIconRepository? = null

    fun repository(context: Context): AppIconRepository = instance ?: synchronized(this) {
        instance ?: run {
            val app = context.applicationContext
            AppIconRepository(File(app.cacheDir, AppIconRepository.DIR_NAME), enabled = { app.appContainer.store.settings.value.appIcons })
        }.also { instance = it }
    }

    /** Deletes the cache (setting turned off); works without creating the repository first. */
    fun clear(context: Context) {
        instance?.clear() ?: File(context.applicationContext.cacheDir, AppIconRepository.DIR_NAME).deleteRecursively()
    }
}
