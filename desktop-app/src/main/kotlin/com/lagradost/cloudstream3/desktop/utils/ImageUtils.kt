package com.lagradost.cloudstream3.desktop.utils

object ImageUtils {
    private val IMDB_SX_REGEX = Regex("""_SX\d+_""")
    private val IMDB_SY_REGEX = Regex("""_SY\d+_""")
    private val IMDB_UX_REGEX = Regex("""_UX\d+_""")
    private val IMDB_UY_REGEX = Regex("""_UY\d+_""")
    private val TMDB_SIZE_PATH_REGEX = Regex("""/t/p/(?:w\d+|h\d+)/""", RegexOption.IGNORE_CASE)
    private val METAHUB_ORIGINAL_REGEX = Regex("""/logo/(?:small|medium|large)/""", RegexOption.IGNORE_CASE)
    private val METAHUB_LARGE_REGEX = Regex("""/logo/(?:small|medium)/""", RegexOption.IGNORE_CASE)

    /**
     * Upgrades mobile-downsampled thumbnail URLs (TMDB, IMDb, Amazon) to crisp, high-resolution desktop poster URLs.
     */
    fun enhancePosterUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null

        // TMDB poster resolution upgrade: w92, w154, w185, w300, w342, w500 -> w780
        if (url.contains("image.tmdb.org/t/p/")) {
            return url.replace("/w92/", "/w780/")
                .replace("/w154/", "/w780/")
                .replace("/w185/", "/w780/")
                .replace("/w300/", "/w780/")
                .replace("/w342/", "/w780/")
                .replace("/w500/", "/w780/")
        }

        // IMDb / Amazon image quality enhancement
        if (url.contains("m.media-amazon.com") || url.contains("images-na.ssl-images-amazon.com")) {
            return url.replace(IMDB_SX_REGEX, "_SX700_")
                .replace(IMDB_SY_REGEX, "_SY850_")
                .replace(IMDB_UX_REGEX, "_UX700_")
                .replace(IMDB_UY_REGEX, "_UY850_")
        }

        // GitHub / Repo manifest icon template
        if (url.contains("%size%")) {
            return url.replace("%size%", "128")
        }

        return url
    }

    /**
     * Upgrades actor and person profile thumbnail URLs (TMDB, IMDb, Amazon, AniList)
     * to high-resolution desktop portraits (h632/original).
     */
    fun enhanceProfileUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null

        // TMDB profile resolution upgrade: w45, w185, w300, w500 -> h632
        if (url.contains("image.tmdb.org/t/p/")) {
            return url.replace("/w45/", "/h632/")
                .replace("/w185/", "/h632/")
                .replace("/w300/", "/h632/")
                .replace("/w500/", "/h632/")
        }

        // IMDb / Amazon portrait quality enhancement
        if (url.contains("m.media-amazon.com") || url.contains("images-na.ssl-images-amazon.com")) {
            return url.replace(IMDB_SX_REGEX, "_SX700_")
                .replace(IMDB_SY_REGEX, "_SY850_")
                .replace(IMDB_UX_REGEX, "_UX700_")
                .replace(IMDB_UY_REGEX, "_UY850_")
        }

        // AniList / MyAnimeList avatars
        if (url.contains("anilist.co") || url.contains("myanimelist.net")) {
            return url.replace("/medium/", "/large/")
        }

        return url
    }

    /**
     * Upgrades backdrop / hero banner URLs to original full resolution (Coil decode caps bound memory).
     */
    fun enhanceBackdropUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        if (url.contains("image.tmdb.org/t/p/")) {
            return url.replace("/w300/", "/original/")
                .replace("/w500/", "/original/")
                .replace("/w780/", "/original/")
                .replace("/w1280/", "/original/")
        }
        return enhancePosterUrl(url)
    }

    /**
     * Upgrades title logo URLs to crisp uncompressed original assets for desktop hero and details headers.
     */
    fun enhanceLogoUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        var normalized = url.trim()
        if (normalized.startsWith("//")) {
            normalized = "https:$normalized"
        }
        if (normalized.startsWith("http://assets.fanart.tv/", ignoreCase = true)) {
            normalized = "https://" + normalized.removePrefix("http://")
        }
        if (normalized.contains("image.tmdb.org/t/p/", ignoreCase = true)) {
            return TMDB_SIZE_PATH_REGEX.replace(normalized, "/t/p/original/")
        }
        return normalized
    }

    /**
     * Builds ordered logo URL candidates from highest resolution to safe fallback.
     */
    fun logoCandidatesFor(url: String?): List<String> {
        val enhanced = enhanceLogoUrl(url) ?: return emptyList()
        if (enhanced.contains("metahub.space/logo/", ignoreCase = true)) {
            val original = METAHUB_ORIGINAL_REGEX.replace(enhanced, "/logo/original/")
            val large = METAHUB_LARGE_REGEX.replace(enhanced, "/logo/large/")
            return listOf(original, large, enhanced).distinct()
        }
        return listOf(enhanced)
    }

    /**
     * Enhances plugin and repository icon URLs.
     */
    fun enhanceIconUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        if (url.contains("%size%")) {
            return url.replace("%size%", "128")
        }
        return url
    }

    /**
     * Resolves an image URL into a local file:/// URI if it is already present in Coil's disk cache.
     * This allows WebView2 to display cached images in 0ms without performing redundant network requests.
     */
    fun getCachedDiskFileUri(url: String?, isBackdrop: Boolean = false): String? {
        if (url.isNullOrBlank()) return null
        if (url.startsWith("file:/") || url.startsWith("data:")) return url
        val resolved = if (isBackdrop) (enhanceBackdropUrl(url) ?: url) else url
        try {
            val diskCache = coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).diskCache
            val posterUrl = if (isBackdrop) enhancePosterUrl(url) else null
            val snapshot = diskCache?.openSnapshot(resolved)
                ?: (if (posterUrl != null && posterUrl != resolved) diskCache?.openSnapshot(posterUrl) else null)
                ?: (if (resolved != url) diskCache?.openSnapshot(url) else null)
            if (snapshot != null) {
                val file = snapshot.data.toFile()
                snapshot.close()
                if (file.exists() && file.length() > 0) {
                    val uri = file.toURI().toString()
                    return if (uri.startsWith("file:/") && !uri.startsWith("file:///")) {
                        uri.replaceFirst("file:/", "file:///")
                    } else {
                        uri
                    }
                }
            }
        } catch (e: Throwable) { com.lagradost.common.logging.AppLogger.d("ImageUtils", "Local file URI resolution note: ${e.message}") }
        return resolved
    }

    private val logoDarknessCache = com.lagradost.common.cache.BoundedLruCache<String, Boolean>(maxEntries = 256)

    fun isDarkLogoCached(url: String?): Boolean? {
        if (url.isNullOrBlank()) return null
        return logoDarknessCache.getIfValid(url)
    }

    fun cacheDarkLogo(url: String?, isDark: Boolean) {
        if (!url.isNullOrBlank()) {
            logoDarknessCache.put(url, isDark)
        }
    }

    private val logoValidityCache = com.lagradost.common.cache.BoundedLruCache<String, Boolean>(maxEntries = 256)

    fun isClearLogoCached(url: String?): Boolean? {
        if (url.isNullOrBlank()) return null
        return logoValidityCache.getIfValid(url)
    }

    fun cacheClearLogo(url: String?, isValid: Boolean) {
        if (!url.isNullOrBlank()) {
            logoValidityCache.put(url, isValid)
        }
    }

    val InvertColorMatrix = androidx.compose.ui.graphics.ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ),
    )

    private inline fun withAnalysisBitmap(
        image: coil3.Image?,
        block: (org.jetbrains.skia.Bitmap) -> Boolean,
    ): Boolean {
        if (image == null) return false
        (image as? coil3.BitmapImage)?.bitmap?.let { return block(it) }

        val srcW = image.width.takeIf { it > 0 } ?: 128
        val srcH = image.height.takeIf { it > 0 } ?: 128
        val maxDim = 128
        val scale = minOf(maxDim.toFloat() / srcW, maxDim.toFloat() / srcH, 1f)
        val targetW = (srcW * scale).toInt().coerceAtLeast(1)
        val targetH = (srcH * scale).toInt().coerceAtLeast(1)

        val tempBitmap = org.jetbrains.skia.Bitmap()
        if (!tempBitmap.allocPixels(org.jetbrains.skia.ImageInfo.makeN32Premul(targetW, targetH))) {
            tempBitmap.close()
            return false
        }
        val canvas = org.jetbrains.skia.Canvas(tempBitmap)
        return try {
            canvas.clear(0)
            if (image.width > 0 && image.height > 0 && scale < 1f) {
                canvas.scale(scale, scale)
            }
            image.draw(canvas)
            block(tempBitmap)
        } finally {
            canvas.close()
            tempBitmap.close()
        }
    }

    /**
     * Validates whether an image is a true transparent clearlogo (cutout typography/symbol)
     * rather than an opaque rectangular card, banner, or solid-fill sticker.
     */
    fun isClearLogo(image: coil3.Image?): Boolean {
        if (image == null) return false
        if (image !is coil3.BitmapImage) {
            // Vector/SVG clearlogos are transparent cutouts unless rasterized as solid opaque plates.
            return withAnalysisBitmap(image) { bmp ->
                isClearBitmap(bmp)
            }
        }
        return isClearBitmap(image.bitmap)
    }

    fun isClearBitmap(bitmap: org.jetbrains.skia.Bitmap): Boolean {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return false

        // 1. Check outer corners: true logos have transparent canvas corners
        val cornerSamples = listOf(
            Pair(0, 0),
            Pair(width - 1, 0),
            Pair(0, height - 1),
            Pair(width - 1, height - 1),
        )
        var opaqueCorners = 0
        for ((cx, cy) in cornerSamples) {
            val color = bitmap.getColor(cx, cy)
            val alpha = (color ushr 24 and 0xFF) / 255.0
            if (alpha > 0.85) {
                opaqueCorners++
            }
        }
        if (opaqueCorners == 4) return false

        // 2. Sample canvas transparency ratio
        val stepX = maxOf(2, width / 50)
        val stepY = maxOf(2, height / 50)
        var transparentSamples = 0
        var totalSamples = 0

        for (y in 0 until height step stepY) {
            for (x in 0 until width step stepX) {
                totalSamples++
                val color = bitmap.getColor(x, y)
                val alpha = (color ushr 24 and 0xFF) / 255.0
                if (alpha <= 0.15) {
                    transparentSamples++
                }
            }
        }

        if (totalSamples == 0) return false
        val transparencyRatio = transparentSamples.toDouble() / totalSamples
        return transparencyRatio >= 0.20
    }

    /**
     * Inspects a logo bitmap to identify dark monochrome typography that lacks contrast on dark surfaces.
     * Uses absolute chroma spread (deltaC) instead of normalized saturation to avoid numerical instability near zero.
     * Validates canvas transparency to avoid inverting solid opaque card images.
     */
    fun isDarkImage(image: coil3.Image?): Boolean {
        if (image == null) return false
        return withAnalysisBitmap(image) { bitmap ->
            isDarkBitmap(bitmap)
        }
    }

    fun isDarkBitmap(bitmap: org.jetbrains.skia.Bitmap): Boolean {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return false

        // Denser 50x50 sampling grid (up to 2500 samples) to avoid skipping thin typography stems
        val stepX = maxOf(2, width / 50)
        val stepY = maxOf(2, height / 50)

        var darkMonochromePixels = 0
        var visiblePixels = 0
        var transparentPixels = 0
        var totalSamples = 0
        var chromaticPixels = 0

        for (y in 0 until height step stepY) {
            for (x in 0 until width step stepX) {
                totalSamples++
                val color = bitmap.getColor(x, y)
                val a = (color ushr 24 and 0xFF) / 255.0

                if (a <= 0.10) {
                    transparentPixels++
                } else if (a >= 0.35) {
                    val r = (color ushr 16 and 0xFF) / 255.0
                    val g = (color ushr 8 and 0xFF) / 255.0
                    val b = (color and 0xFF) / 255.0

                    val maxC = maxOf(r, g, b)
                    val minC = minOf(r, g, b)
                    val deltaC = maxC - minC
                    val lum = 0.299 * r + 0.587 * g + 0.114 * b

                    // A pixel is dark monochrome if luminance < 0.32 and channel spread deltaC <= 0.10
                    // This avoids the zero-division saturation singularity while catching charcoal/slate colors
                    if (lum < 0.32 && deltaC <= 0.10) {
                        darkMonochromePixels++
                    } else if (deltaC > 0.18) {
                        chromaticPixels++
                    }
                    visiblePixels++
                }
            }
        }

        // Require at least a minimal visible sample count
        if (visiblePixels < 15 || totalSamples == 0) return false

        // Cutout check: require at least 10% transparency across the canvas to avoid inverting opaque solid-fill cards
        val transparencyRatio = transparentPixels.toDouble() / totalSamples
        if (transparencyRatio < 0.10) return false

        // Logo is dark monochrome if >= 75% of visible pixels are dark monochrome and <= 10% are strongly chromatic
        val darkRatio = darkMonochromePixels.toDouble() / visiblePixels
        val chromaticRatio = chromaticPixels.toDouble() / visiblePixels
        return darkRatio >= 0.75 && chromaticRatio <= 0.10
    }
}
