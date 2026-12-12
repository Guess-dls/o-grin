package com.ogrin.app.data.local

import android.content.Context
import android.net.Uri
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Validates canonical local paths, external picker URIs, and per-account file ownership.
 */
object LocalFileGuard {

    fun isValidPathSegment(segment: String?): Boolean {
        if (segment.isNullOrBlank()) return false
        if (segment.contains('\u0000')) return false
        if (segment == "." || segment == "..") return false
        if (segment.contains('/') || segment.contains('\\')) return false
        return !segment.contains("..")
    }

    fun isOwnFileProviderUri(context: Context, uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "content") return false
        val authority = uri.authority?.lowercase() ?: return false
        val pkg = context.packageName.lowercase()
        val expected = "$pkg.fileprovider"
        if (authority == expected || authority.startsWith("$expected.")) return true
        val providerPkg = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.resolveContentProvider(authority, 0)?.packageName?.lowercase()
        }.getOrNull()
        return providerPkg == pkg
    }

    fun isLocalPathReference(context: Context, rawPath: String?): Boolean {
        val trimmed = rawPath?.trim() ?: return false
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) return false
        if (lower.startsWith("android.resource://")) return false
        if (lower.startsWith("content://")) {
            val parsed = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return true
            return isOwnFileProviderUri(context, parsed)
        }
        return true
    }

    fun isExplicitLocalFileReference(rawPath: String?): Boolean {
        val trimmed = rawPath?.trim() ?: return false
        if (trimmed.isEmpty()) return false
        return trimmed.lowercase().startsWith("file:") || trimmed.startsWith("/")
    }

    fun containsTraversalOrNullByte(raw: String): Boolean {
        if (raw.contains('\u0000')) return true
        val decoded = runCatching { Uri.decode(raw) }.getOrDefault(raw)
        return hasDotDotSegment(raw) || hasDotDotSegment(decoded)
    }

    private fun hasDotDotSegment(path: String): Boolean {
        return path.split('/', '\\').any { segment ->
            segment == ".." || segment.equals("%2e%2e", ignoreCase = true)
        }
    }

    /**
     * Resolves a local path (`file://` or `/...`) to a canonical [File], rejecting traversal (`..`),
     * null bytes, non-empty file:// hosts, and internal FileProvider URIs.
     */
    fun resolveCanonicalLocalFile(context: Context, rawPath: String?): File? {
        val trimmed = rawPath?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        if (containsTraversalOrNullByte(trimmed)) return null
        val lower = trimmed.lowercase()

        val rawFile: File? = when {
            lower.startsWith("file:") -> {
                val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
                if (!uri.authority.isNullOrBlank()) return null
                val path = uri.path ?: return null
                if (containsTraversalOrNullByte(path)) return null
                File(path)
            }
            lower.startsWith("content:") -> {
                // Internal FileProvider URIs must never be resolved as direct readable media paths
                return null
            }
            trimmed.startsWith("/") -> File(trimmed)
            else -> null
        }

        return runCatching { rawFile?.canonicalFile }.getOrNull()
    }

    fun isPersistentMediaPath(context: Context, canonicalFile: File, userId: String): Boolean {
        if (!isValidPathSegment(userId)) return false
        val avatarsDir = File(context.filesDir, "ogrin_media/avatars/$userId").canonicalFile
        val grinsDir = File(context.filesDir, "ogrin_media/grins/$userId").canonicalFile
        val attachmentsRoot = File(context.filesDir, "ogrin_media/attachments").canonicalFile
        val path = canonicalFile.path
        if (path.startsWith(avatarsDir.path + File.separator)) return true
        if (path.startsWith(grinsDir.path + File.separator)) return true
        if (path.startsWith(attachmentsRoot.path + File.separator)) {
            val relative = path.removePrefix(attachmentsRoot.path + File.separator)
            val segments = relative.split(File.separatorChar)
            return segments.size >= 3 && isValidPathSegment(segments[0]) && segments[1] == userId
        }
        return false
    }

    fun isIsolatedCachePath(context: Context, canonicalFile: File, userId: String): Boolean {
        if (!isValidPathSegment(userId)) return false
        val voiceDir = File(context.cacheDir, "voice_notes/$userId").canonicalFile
        val exportDir = File(context.cacheDir, "ogrin_exports/$userId").canonicalFile
        val remoteMediaDir = File(context.cacheDir, "ogrin_remote_media/$userId").canonicalFile
        val path = canonicalFile.path
        return path.startsWith(voiceDir.path + File.separator) ||
            path.startsWith(exportDir.path + File.separator) ||
            path.startsWith(remoteMediaDir.path + File.separator)
    }

    fun isPathOwnedByUser(context: Context, userId: String, file: File): Boolean {
        if (!isValidPathSegment(userId)) return false
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        return isPersistentMediaPath(context, canonical, userId) ||
            isIsolatedCachePath(context, canonical, userId)
    }

    fun isVoiceNoteOwnedByUser(context: Context, userId: String, file: File): Boolean {
        if (!isValidPathSegment(userId)) return false
        val rawPath = file.path
        if (containsTraversalOrNullByte(rawPath)) return false
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        val voiceDir = File(context.cacheDir, "voice_notes/$userId").canonicalFile
        return canonical.path.startsWith(voiceDir.path + File.separator)
    }

    fun isExportFileOwnedByUser(context: Context, userId: String, file: File): Boolean {
        if (!isValidPathSegment(userId)) return false
        if (containsTraversalOrNullByte(file.path)) return false
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        val exportDir = File(context.cacheDir, "ogrin_exports/$userId").canonicalFile
        return canonical.path.startsWith(exportDir.path + File.separator)
    }

    fun candidatePathForms(rawPath: String, canonicalFile: File): Set<String> {
        return linkedSetOf(
            rawPath,
            rawPath.trim(),
            canonicalFile.path,
            canonicalFile.toURI().toString(),
            "file://${canonicalFile.path}"
        )
    }

    /**
     * Validates URIs received from Android pickers (`PickVisualMedia`, `OpenDocument`).
     * Rejects `file://`, own `FileProvider` URIs, traversal paths, and non-`content://` schemes.
     */
    fun validateExternalPickerUri(context: Context, uri: Uri): Result<Unit> {
        val raw = uri.toString()
        if (raw.isBlank() || containsTraversalOrNullByte(raw)) {
            return Result.failure(SecurityException("URI non autorisée"))
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "content") {
            return Result.failure(SecurityException("Seules les URI content:// du sélecteur système sont autorisées"))
        }
        val authority = uri.authority
        if (authority.isNullOrBlank() || isOwnFileProviderUri(context, uri)) {
            return Result.failure(SecurityException("Source URI interne non autorisée"))
        }
        val decodedPath = uri.path.orEmpty()
        if (containsTraversalOrNullByte(decodedPath)) {
            return Result.failure(SecurityException("Chemin URI invalide"))
        }
        return Result.success(Unit)
    }
}

/**
 * Isolates Coil [ImageLoader] memory & disk caches per authenticated `userId`
 * and invalidates private caches on logout or account switch.
 */
class ScopedMediaCacheManager(private val context: Context) {

    private val loaders = ConcurrentHashMap<String, ImageLoader>()

    fun getImageLoader(userId: String): ImageLoader {
        require(LocalFileGuard.isValidPathSegment(userId)) { "Invalid userId for ImageLoader" }
        return loaders.computeIfAbsent(userId) { uid ->
            val diskDir = File(context.cacheDir, "coil_cache/$uid").apply { mkdirs() }
            ImageLoader.Builder(context)
                .memoryCache {
                    MemoryCache.Builder(context)
                        .maxSizePercent(0.15)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(diskDir)
                        .maxSizeBytes(32L * 1024L * 1024L)
                        .build()
                }
                .build()
        }
    }

    fun buildScopedImageRequest(
        userId: String,
        data: Any,
        stableKey: String,
        isLocalFile: Boolean
    ): ImageRequest? {
        if (!LocalFileGuard.isValidPathSegment(userId)) return null
        val scopedKey = "$userId::$stableKey"
        return ImageRequest.Builder(context)
            .data(data)
            .memoryCacheKey(scopedKey)
            .diskCacheKey(scopedKey)
            .apply {
                if (isLocalFile) {
                    // Private local files live in per-user filesDir and must not be duplicated to disk cache
                    diskCachePolicy(CachePolicy.DISABLED)
                }
            }
            .build()
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun invalidateUser(userId: String) {
        if (!LocalFileGuard.isValidPathSegment(userId)) return
        loaders.remove(userId)?.let { loader ->
            runCatching { loader.memoryCache?.clear() }
            runCatching { loader.diskCache?.clear() }
            runCatching { loader.shutdown() }
        }
        runCatching { File(context.cacheDir, "coil_cache/$userId").deleteRecursively() }
        cleanupLegacySharedCache()
    }

    fun invalidateAll() {
        val keys = loaders.keys.toList()
        keys.forEach { invalidateUser(it) }
        cleanupLegacySharedCache()
    }

    fun cleanupLegacySharedCache() {
        runCatching { File(context.cacheDir, "image_cache").deleteRecursively() }
    }
}
