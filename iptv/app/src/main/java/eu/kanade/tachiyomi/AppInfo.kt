package eu.kanade.tachiyomi

/** what the extensions ask of the host app (Mihon's): Pi TV answers as a recent Mihon would */
@Suppress("Unused")
object AppInfo {
    fun getVersionCode(): Int = 14
    fun getVersionName(): String = "0.19.0"
    fun getSupportedImageMimeTypes(): List<String> = listOf("image/jpeg", "image/png", "image/gif", "image/webp", "image/avif", "image/heif")
}
