package com.pickupcode.app.extractor

import android.graphics.Bitmap
import android.util.Log
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 券码检测器：用纯 Java 的 ZXing（QRCodeMultiReader / QRCodeReader）检测并解码图片中的二维码。
 * 只认二维码（三定位角结构），避免普通数字/文本误报；相比 ML Kit barcode-scanning 省去 ~5.4 MB 原生库与模型。
 * 返回解码出的结果列表；空列表 = 未检测到。支持无障碍截图与分享图片两条路径共用。
 */
object CouponDetector {

    private const val TAG = "CouponDetector"
    private const val MAX_DIM = 1200

    private val HINTS: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
        DecodeHintType.ALSO_INVERTED to true
    )

    /** 纯内存实现，无需释放 native 客户端（保留签名以兼容服务销毁回调）。 */
    @Suppress("RedundantSuspendModifier")
    suspend fun close() {
        // no-op
    }

    data class CouponResult(
        val rawValue: String?   // 解码内容（码值）
    )

    /** 检测并解码 bitmap 中的二维码，返回解码结果；异常或未检测到返回空列表。 */
    suspend fun detect(bitmap: Bitmap): List<CouponResult> = withContext(Dispatchers.Default) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return@withContext emptyList()
        var tempSoft: Bitmap? = null
        var scaled: Bitmap? = null
        try {
            withTimeoutOrNull(10_000L) {
                // HARDWARE 位图不支持 getPixels() 与软件 Canvas 缩放，需先转为 ARGB_8888
                val readable = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
                    bitmap.config == Bitmap.Config.HARDWARE
                ) {
                    bitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { tempSoft = it }
                        ?: return@withTimeoutOrNull emptyList()
                } else {
                    bitmap
                }
                val maxSide = maxOf(readable.width, readable.height)
                val work = if (maxSide > MAX_DIM) {
                    val ratio = MAX_DIM.toFloat() / maxSide
                    val w = (readable.width * ratio).toInt().coerceAtLeast(1)
                    val h = (readable.height * ratio).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(readable, w, h, true).also { scaled = it }
                } else {
                    readable
                }
                val w = work.width
                val h = work.height
                val pixels = IntArray(w * h)
                work.getPixels(pixels, 0, w, 0, 0, w, h)
                detectPixels(w, h, pixels) { coroutineContext.ensureActive() }
            } ?: emptyList()
        } catch (e: CancellationException) {
            throw e   // H2: 协程取消必须重抛，不能吞
        } catch (e: Exception) {
            Log.e(TAG, "二维码检测失败", e)
            emptyList()
        } finally {
            scaled?.let { if (!it.isRecycled && it !== bitmap && it !== tempSoft) it.recycle() }
            tempSoft?.let { if (!it.isRecycled && it !== bitmap) it.recycle() }
        }
    }

    /** 纯像素数组解码入口（同时供 JVM 单元测试直接验证）。 */
    internal fun detectPixels(
        width: Int,
        height: Int,
        pixels: IntArray,
        checkActive: () -> Unit = {}
    ): List<CouponResult> {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return emptyList()
        val source = RGBLuminanceSource(width, height, pixels)

        // 1) 多码 + HybridBinarizer（最适合带图/复杂背景的手机截屏）
        checkActive()
        val multiHybrid = tryDecodeMulti(BinaryBitmap(HybridBinarizer(source)))
        if (multiHybrid.isNotEmpty()) return multiHybrid

        // 2) 多码 + GlobalHistogramBinarizer 兜底（高对比度/大面积纯色背景）
        checkActive()
        val multiGlobal = tryDecodeMulti(BinaryBitmap(GlobalHistogramBinarizer(source)))
        if (multiGlobal.isNotEmpty()) return multiGlobal

        // 3) 单码兜底（部分紧凑排版下 QRCodeReader 比 MultiFinder 更宽松）
        checkActive()
        val singleHybrid = tryDecodeSingle(BinaryBitmap(HybridBinarizer(source)))
        if (singleHybrid.isNotEmpty()) return singleHybrid

        // 4) 反色兜底（深色模式下白码黑底二维码；QRCodeMultiReader/QRCodeReader 不直接处理 ALSO_INVERTED）
        checkActive()
        val inverted = source.invert()
        val invertedMulti = tryDecodeMulti(BinaryBitmap(HybridBinarizer(inverted)))
        if (invertedMulti.isNotEmpty()) return invertedMulti
        checkActive()
        return tryDecodeSingle(BinaryBitmap(HybridBinarizer(inverted)))
    }

    private fun tryDecodeMulti(bitmap: BinaryBitmap): List<CouponResult> {
        return try {
            QRCodeMultiReader().decodeMultiple(bitmap, HINTS)
                .mapNotNull { it.text?.takeIf { t -> t.isNotBlank() } }
                .distinct()
                .map { CouponResult(rawValue = it) }
        } catch (_: ReaderException) {
            emptyList()
        }
    }

    private fun tryDecodeSingle(bitmap: BinaryBitmap): List<CouponResult> {
        return try {
            val text = QRCodeReader().decode(bitmap, HINTS).text
            if (!text.isNullOrBlank()) listOf(CouponResult(rawValue = text)) else emptyList()
        } catch (_: ReaderException) {
            emptyList()
        }
    }
}
