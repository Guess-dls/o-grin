package com.ogrin.app.ui.screens.grins

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.unit.IntSize
import com.ogrin.app.data.model.AppConstants
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max

object MediaGrinRenderer {

    fun targetSizeForAspect(aspect: String): Pair<Int, Int> = when (aspect) {
        "1:1" -> 1080 to 1080
        "orig" -> 1080 to 1440
        else -> 1080 to 1920
    }

    fun renderCroppedImageGrin(
        context: Context,
        sourceUri: Uri,
        aspect: String,
        zoom: Float,
        panX: Float,
        panY: Float,
        previewSize: IntSize,
        stickers: List<String> = emptyList()
    ): Result<ByteArray> {
        val rawBytes = readBytesBounded(context, sourceUri).getOrElse { err ->
            return Result.failure(err)
        }
        if (rawBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Image introuvable ou vide"))
        }

        val (outW, outH) = targetSizeForAspect(aspect)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return Result.failure(IllegalArgumentException("Format d'image invalide"))
        }

        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, max(outW, outH) * 2)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            ?: return Result.failure(IllegalStateException("Impossible de décoder l'image"))

        val oriented = applyExifOrientation(decoded, rawBytes)
        if (oriented !== decoded) {
            decoded.recycle()
        }

        val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(output)
            canvas.drawColor(Color.BLACK)

            val srcW = oriented.width.toFloat().coerceAtLeast(1f)
            val srcH = oriented.height.toFloat().coerceAtLeast(1f)
            val baseScale = max(outW / srcW, outH / srcH)
            val effectiveZoom = zoom.coerceIn(1f, 3f)
            val totalScale = baseScale * effectiveZoom

            val panScaleX = if (previewSize.width > 0) outW.toFloat() / previewSize.width.toFloat() else 3f
            val panScaleY = if (previewSize.height > 0) outH.toFloat() / previewSize.height.toFloat() else 3f

            val matrix = Matrix().apply {
                postTranslate(-srcW / 2f, -srcH / 2f)
                postScale(totalScale, totalScale)
                postTranslate(outW / 2f + panX * panScaleX, outH / 2f + panY * panScaleY)
            }

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(oriented, matrix, paint)

            val cleanStickers = stickers.filter { it.isNotBlank() }
            if (cleanStickers.isNotEmpty()) {
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.DEFAULT_BOLD
                    textSize = outW * 0.085f
                    setShadowLayer(8f, 0f, 3f, Color.argb(140, 0, 0, 0))
                }
                val baselineY = outH * 0.12f - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(cleanStickers.joinToString(" "), outW / 2f, baselineY, textPaint)
            }

            val encoded = encodeJpegWithinLimit(output)
            if (encoded.isEmpty() || encoded.size.toLong() > AppConstants.MAX_ATTACHMENT_BYTES) {
                Result.failure(IllegalStateException("L'image finale dépasse la taille autorisée"))
            } else {
                Result.success(encoded)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            oriented.recycle()
            output.recycle()
        }
    }

    private fun readBytesBounded(context: Context, uri: Uri): Result<ByteArray> {
        return runCatching {
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Média illisible")
            stream.use { input ->
                val buffer = ByteArray(16 * 1024)
                val out = ByteArrayOutputStream()
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > AppConstants.MAX_ATTACHMENT_BYTES) {
                        throw IllegalArgumentException("Fichier trop lourd (50 Mo max)")
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        while ((width / inSampleSize) > maxDim || (height / inSampleSize) > maxDim) {
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun applyExifOrientation(bitmap: Bitmap, rawBytes: ByteArray): Bitmap {
        val orientation = runCatching {
            ByteArrayInputStream(rawBytes).use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }

        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun encodeJpegWithinLimit(bitmap: Bitmap): ByteArray {
        val qualities = intArrayOf(90, 80, 68, 55)
        for (q in qualities) {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, q, out)
            val bytes = out.toByteArray()
            if (bytes.size.toLong() <= AppConstants.MAX_ATTACHMENT_BYTES || q == qualities.last()) {
                return bytes
            }
        }
        return ByteArray(0)
    }
}
