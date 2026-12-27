package se.majid.tvlauncher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Loads channel logos (tvg-logo) into tile icons with a small memory cache.
 * SVG logos cannot be decoded by BitmapFactory and keep the fallback icon,
 * as do logos that fail to download.
 */
object LogoLoader {

    private val cache = object : LruCache<String, Bitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val executor = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun load(url: String, target: ImageView, tileKey: String) {
        if (url.isBlank() || url.substringBefore('?').endsWith(".svg", true)) return
        cache.get(url)?.let {
            target.setImageBitmap(it)
            return
        }
        executor.execute {
            val bitmap = try {
                download(url)
            } catch (e: Exception) {
                null
            } ?: return@execute
            cache.put(url, bitmap)
            mainHandler.post {
                // The row may have been rebuilt meanwhile; only paint our own tile.
                var view: android.view.View? = target
                while (view != null && view.tag == null) {
                    view = view.parent as? android.view.View
                }
                if (view?.tag == tileKey) target.setImageBitmap(bitmap)
            }
        }
    }

    private fun download(url: String): Bitmap? {
        var current = url
        var redirects = 0
        while (true) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.connectTimeout = 5_000
            conn.readTimeout = 8_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
            )
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank() || ++redirects > 5) return null
                current = java.net.URI(current).resolve(location).toString()
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                return null
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            conn.disconnect()
            if (bytes.size > 2 * 1024 * 1024) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 256 && bounds.outHeight / (sample * 2) >= 144) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
    }
}
