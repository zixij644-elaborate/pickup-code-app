package com.pickupcode.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.FileOutputStream

/**
 * 图片工具：降采样解码 + EXIF 旋转 + JPEG 落盘。
 * 从 ShareReceiver 抽出（识别编排与图片处理分离）。
 */
object ImageUtils {

    /**
     * 降采样解码分享图片：先读尺寸按 inSampleSize 缩放，避免 4000×3000 全尺寸解码 OOM。
     * minSdk 26 < 28：ImageDecoder（自动应用 EXIF 旋转）不可用，保留 BitmapFactory + 手动读 EXIF 旋转。
     */
    fun decodeSampledBitmap(context: Context, uri: Uri): Bitmap? {
        // 第一遍：只读边界拿尺寸（不分配像素）
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // 计算采样倍数：目标最长边 ~1600px（OCR 分辨率足够，兼顾内存）。
        var sample = 1
        var dim = maxOf(bounds.outWidth, bounds.outHeight)
        while (dim >= 1600) { sample *= 2; dim /= 2 }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
        }
        val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null

        // 手动应用 EXIF 旋转（相册直出的竖拍图带 Orientation，不旋转会歪 90°/左右颠倒）
        return try {
            val rotation = context.contentResolver.openInputStream(uri)?.use {
                androidx.exifinterface.media.ExifInterface(it).rotationDegrees
            } ?: 0
            if (rotation == 0) {
                bmp
            } else {
                val matrix = android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
                if (rotated !== bmp) bmp.recycle()
                rotated
            }
        } catch (_: Exception) {
            bmp
        }
    }

    /** 高清局部复扫的内存上限：单块裁剪区最多 800 万像素（ARGB_8888 约 32MB）、最长边 ≤ 3200px。 */
    private const val MAX_HD_REGION_PIXELS = 8_000_000L
    private const val MAX_HD_REGION_SIDE = 3200

    /**
     * 带内存上限保护的高清局部区域解码（供选择性二次 OCR 复扫使用）：
     * - 使用 [BitmapRegionDecoder] 仅解码裁剪带，绝不把超长拼接原图整张载入内存；
     * - 若原图分辨率未高于首轮 [pass1LongSide]，直接返回 null 避免白跑；
     * - 裁剪区自动按 [MAX_HD_REGION_PIXELS] 与 [MAX_HD_REGION_SIDE] 计算采样倍数并捕获 OOM。
     *
     * @param topRatio 裁剪上边界占首轮已旋转图高度比例 `[0, 1]`
     * @param bottomRatio 裁剪下边界占首轮已旋转图高度比例 `[0, 1]`
     */
    fun decodeHighResRegion(
        context: Context,
        uri: Uri,
        topRatio: Float,
        bottomRatio: Float,
        pass1LongSide: Int
    ): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return null
            if (maxOf(rawW, rawH) <= pass1LongSide) return null

            val rotation = try {
                context.contentResolver.openInputStream(uri)?.use {
                    androidx.exifinterface.media.ExifInterface(it).rotationDegrees
                } ?: 0
            } catch (_: Exception) {
                0
            }

            val top = topRatio.coerceIn(0f, 1f)
            val bottom = bottomRatio.coerceIn(top, 1f)
            if (bottom - top < 0.02f) return null

            val rect = when (rotation) {
                90 -> Rect(
                    (rawW * top).toInt().coerceIn(0, rawW - 1),
                    0,
                    (rawW * bottom).toInt().coerceIn(1, rawW),
                    rawH
                )
                180 -> Rect(
                    0,
                    (rawH * (1f - bottom)).toInt().coerceIn(0, rawH - 1),
                    rawW,
                    (rawH * (1f - top)).toInt().coerceIn(1, rawH)
                )
                270 -> Rect(
                    (rawW * (1f - bottom)).toInt().coerceIn(0, rawW - 1),
                    0,
                    (rawW * (1f - top)).toInt().coerceIn(1, rawW),
                    rawH
                )
                else -> Rect(
                    0,
                    (rawH * top).toInt().coerceIn(0, rawH - 1),
                    rawW,
                    (rawH * bottom).toInt().coerceIn(1, rawH)
                )
            }
            val regW = rect.width()
            val regH = rect.height()
            if (regW <= 0 || regH <= 0) return null

            var sample = 1
            while (
                (regW.toLong() / sample) * (regH.toLong() / sample) > MAX_HD_REGION_PIXELS ||
                maxOf(regW / sample, regH / sample) > MAX_HD_REGION_SIDE
            ) {
                sample *= 2
            }

            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BitmapRegionDecoder.newInstance(stream)
                } else {
                    @Suppress("DEPRECATION")
                    BitmapRegionDecoder.newInstance(stream, false)
                } ?: return@use null
                try {
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    decoder.decodeRegion(rect, opts)
                } finally {
                    decoder.recycle()
                }
            } ?: return null

            if (rotation == 0) {
                decoded
            } else {
                val matrix = android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (rotated !== decoded) decoded.recycle()
                rotated
            }
        } catch (oom: OutOfMemoryError) {
            android.util.Log.w("ImageUtils", "高清局部复扫触发内存保护，回退首轮结果", oom)
            null
        } catch (e: Exception) {
            android.util.Log.w("ImageUtils", "高清局部解码失败，回退首轮结果: ${e.message}")
            null
        }
    }

    /**
     * AI 图片通道用：把 bitmap 压成 JPEG（长边 ≤ [maxSide]，质量 [quality]）再 base64。
     * 只压缩副本，**不动调用方的 bitmap**（调用方自己负责 recycle）。
     * DeepSeek 会把图片按总像素缩到 ~1300×1300 等量，所以本地压到 1600 长边足够，
     * 既能保住取件码那种小字的可读性，又把上传体积压到几百 KB。
     */
    fun toBase64JpegForAi(bitmap: Bitmap, maxSide: Int = 1600, quality: Int = 80): String? {
        return try {
            val long = maxOf(bitmap.width, bitmap.height)
            val scaled = if (long > maxSide) {
                val ratio = maxSide.toFloat() / long
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * ratio).toInt().coerceAtLeast(1),
                    (bitmap.height * ratio).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                bitmap
            }
            val out = java.io.ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (scaled !== bitmap) scaled.recycle()
            android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
        } catch (e: Exception) {
            android.util.Log.e("ImageUtils", "AI 图片压缩失败", e)
            null
        }
    }

    /**
     * 生成一张自检小图（白底黑字 "CP-1234"）。
     * 设置页「测试 AI 连接」用它验证**图片通道**是否可用：模型回复里应能读到这串字。
     */
    fun makeProbeImageBase64(): String? {
        return try {
            val w = 480; val h = 200
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            canvas.drawColor(android.graphics.Color.WHITE)
            val paint = android.graphics.Paint().apply {
                color = android.graphics.Color.BLACK
                textSize = 64f
                isAntiAlias = true
                textAlign = android.graphics.Paint.Align.CENTER
            }
            canvas.drawText("CP-1234", w / 2f, h / 2f + 22f, paint)
            toBase64JpegForAi(bmp, maxSide = 480, quality = 85).also { bmp.recycle() }
        } catch (e: Exception) {
            android.util.Log.e("ImageUtils", "自检图生成失败", e)
            null
        }
    }

    /** 保存 bitmap 为 JPEG（85 压缩）到 cacheDir 子目录；失败返回空串。 */
    fun saveJpeg(context: Context, dirName: String, prefix: String, bitmap: Bitmap): String {
        return try {
            val dir = File(context.cacheDir, dirName)
            dir.mkdirs()
            val file = File(dir, "${prefix}_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
            file.absolutePath
        } catch (e: Exception) {
            android.util.Log.e("ImageUtils", "保存图片失败", e)
            ""
        }
    }
}
