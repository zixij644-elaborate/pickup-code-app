package com.pickupcode.app.share

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.pickupcode.app.BuildConfig
import com.pickupcode.app.data.AppDatabase
import com.pickupcode.app.data.CodeHistory
import com.pickupcode.app.extractor.AIExtractor
import com.pickupcode.app.extractor.AddressExtractor
import com.pickupcode.app.extractor.AddressRanker
import com.pickupcode.app.extractor.BrandResolver
import com.pickupcode.app.extractor.CardRepair
import com.pickupcode.app.extractor.CodeExtractor
import com.pickupcode.app.extractor.CodeValidator
import com.pickupcode.app.extractor.CouponDetector
import com.pickupcode.app.extractor.StationEvidence
import com.pickupcode.app.geocoder.GeocoderVerifier
import com.pickupcode.app.kuaidi100.Kuaidi100Verifier
import com.pickupcode.app.ocr.OCREngine
import com.pickupcode.app.preferences.AppPreferences
import com.pickupcode.app.service.PostVerifier
import com.pickupcode.app.service.RecognitionPipeline
import com.pickupcode.app.util.ImageUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

object ShareReceiver {

    private const val TAG = "ShareReceiver"

    /**
     * 分享/划词识别的实时状态（供主页顶部状态条订阅，彻底消除「分享后不知道在干什么 / 静默失败」）。
     * 每次新分享递增 [id]，UI 自动收起时携带 [id] 避免误关新一轮状态。
     */
    sealed class ShareStatus {
        data object Idle : ShareStatus()
        data class Running(val id: Long, val stage: String, val detail: String = "") : ShareStatus()
        data class Success(val id: Long, val summary: String, val detail: String = "") : ShareStatus()
        data class Failed(val id: Long, val reason: String, val detail: String = "") : ShareStatus()
    }

    private val runSeq = AtomicLong(0L)
    private val _status = MutableStateFlow<ShareStatus>(ShareStatus.Idle)
    val status: StateFlow<ShareStatus> = _status.asStateFlow()

    /** 手动关闭或定时收起状态条（仅当仍为同一轮 [id] 时生效，防止误关新分享）。 */
    fun dismissStatus(id: Long? = null) {
        val cur = _status.value
        val curId = when (cur) {
            is ShareStatus.Running -> cur.id
            is ShareStatus.Success -> cur.id
            is ShareStatus.Failed -> cur.id
            ShareStatus.Idle -> return
        }
        if (id == null || curId == id) {
            _status.value = ShareStatus.Idle
        }
    }

    /** 构造「无最终结果」的可读原因与排查说明（纯函数，便于单测）。 */
    internal fun buildNoResultFeedback(
        ocrLineCount: Int,
        filteredByTypeCount: Int,
        filteredByConfCount: Int,
        aiEnabled: Boolean,
        aiNote: String
    ): Pair<String, String> {
        if (filteredByTypeCount > 0) {
            return "识别到码值，但对应类型开关已关闭" to "请在设置中开启取件码/取餐码/券码识别"
        }
        if (filteredByConfCount > 0) {
            val suffix = if (aiNote.isNotBlank()) " · $aiNote" else ""
            return "候选码置信度低于阈值" to "可在设置中调低识别置信度阈值$suffix"
        }
        val parts = mutableListOf<String>()
        if (ocrLineCount > 0) parts += "已读出 $ocrLineCount 行文字"
        parts += "正则未命中"
        when {
            aiNote.isNotBlank() -> parts += aiNote
            !aiEnabled -> parts += "AI 未开启"
        }
        return "未识别到取件码/取餐码" to parts.joinToString(" · ")
    }

    /** 构造「识别成功」的标题与副标题（纯函数，便于单测）。 */
    internal fun buildSuccessFeedback(
        saved: List<RecognitionPipeline.SavedCode>,
        aiWarning: String = ""
    ): Pair<String, String> {
        val summary = if (saved.size == 1) {
            val s = saved.first()
            if (s.existed) "已存在相同记录：${s.code}" else "已识别：${s.code}"
        } else {
            "已识别 ${saved.size} 个码：${saved.joinToString("、") { it.code }}"
        }
        val parts = mutableListOf<String>()
        if (saved.size == 1) {
            val s = saved.first()
            if (s.source.isNotBlank() && s.source != "unknown") parts += s.source
            if (s.address.isNotBlank()) parts += s.address
            if (s.existed) parts += "已更新原记录"
        }
        if (aiWarning.isNotBlank()) parts += aiWarning
        return summary to parts.joinToString(" · ")
    }

    private fun postToast(context: Context, message: String, longDuration: Boolean = false) {
        try {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(
                    context,
                    message,
                    if (longDuration) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Toast 显示失败: ${e.message}")
        }
    }

    private fun failShare(context: Context, runId: Long, reason: String, detail: String = "") {
        _status.value = ShareStatus.Failed(runId, reason, detail)
        val toastText = if (detail.isNotBlank()) "$reason：$detail" else reason
        postToast(context, toastText, longDuration = true)
    }

    // 常见分享来源 app 包名 → 可读名（无包名的兜底映射）
    private val KNOWN_SOURCE_PACKAGES = mapOf(
        "com.tencent.mm" to "微信",
        "com.tencent.mobileqq" to "QQ",
        "com.sankuai.meituan" to "美团",
        "com.sankuai.meituan.takeoutnew" to "美团外卖",
        "me.ele" to "饿了么",
        "com.taobao.taobao" to "淘宝",
        "com.xingin.xhs" to "小红书",
        "com.ss.android.ugc.aweme" to "抖音",
        "com.tencent.wework" to "企业微信",
        "com.android.bluetooth" to "蓝牙",
        "com.android.gallery3d" to "相册",
        "com.miui.gallery" to "相册",
        "com.huawei.photos" to "相册",
        "com.vivo.gallery" to "相册",
        "com.oppo.gallery" to "相册",
        "com.android.documentsui" to "文件",
        "com.google.android.apps.photos" to "Google相册",
        "com.samsung.android.app.simplesharing" to "三星分享"
    )

    /**
     * 解析本次分享的来源 App（包名 + 可读名）。
     * 优先用 ClipData 中 content URI 的 authority 查 provider 包名；
     * 兜底用 EXTRA_REFERRER 的 host。拿不到则返回空对。
     */
    private data class ShareSource(val pkg: String, val name: String)

    /** 兼容 API 33 前取 Parcelable 分享流：新签名需 API 33，老设备回退旧重载（minSdk 26）。 */
    @Suppress("DEPRECATION")
    private fun getStreamUri(intent: Intent): Uri? =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    private fun resolveShareSource(context: Context, intent: Intent?): ShareSource {
        if (intent == null) return ShareSource("", "")
        val pm = context.packageManager
        var pkg = ""

        // 1) ClipData 中第一个 content URI 的 authority → 查提供方 provider 包名
        try {
            val clip = intent.clipData
            val streamUri: Uri? = getStreamUri(intent)
            val uri: Uri? = when {
                clip != null && clip.itemCount > 0 -> clip.getItemAt(0).uri
                streamUri != null -> streamUri
                else -> null
            }
            if (uri != null && uri.scheme == "content" && !uri.authority.isNullOrBlank()) {
                val auth = uri.authority
                if (auth != null) {
                    val provider = pm.resolveContentProvider(auth, 0)
                    val pk = provider?.packageName
                    if (!pk.isNullOrBlank()) pkg = pk
                }
            }
        } catch (_: Exception) {
        }

        // 2) authority 本身含包名（部分系统 provider）
        if (pkg.isBlank()) {
            try {
                val clip = intent.clipData
                val authority = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).uri?.authority else null
                if (!authority.isNullOrBlank() && authority.contains(".") && isPackageInstalled(pm, authority)) pkg = authority
            } catch (_: Exception) {
            }
        }
        // 3) EXTRA_REFERRER host
        if (pkg.isBlank()) {
            try {
                // 带 Class 参数的重载仅 API 33+；老设备走旧重载，否则抛 NoSuchMethodError（LinkageError，catch 不到）
                val referrer = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_REFERRER, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_REFERRER)
                }
                // B2: host 可能是任意字符串（非包名），须校验已安装，否则后续 getLaunchIntentForPackage 静默返回 null
                val host = referrer?.host
                if (!host.isNullOrBlank() && isPackageInstalled(pm, host)) pkg = host
            } catch (_: Exception) {
            }
        }
        if (pkg.isBlank()) return ShareSource("", "")
        return ShareSource(pkg, packageLabel(pm, pkg))
    }

    private fun isPackageInstalled(pm: PackageManager, pkg: String): Boolean {
        return try { pm.getApplicationInfo(pkg, 0); true } catch (_: Exception) { false }
    }

    /** 包名 → 可读 app 名（优先已知映射表，回退已安装 label，最后回退包名） */
    private fun packageLabel(pm: PackageManager, pkg: String): String {
        KNOWN_SOURCE_PACKAGES[pkg]?.let { return it }
        return try {
            val info: ApplicationInfo = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info)?.toString() ?: pkg
        } catch (_: Exception) {
            pkg
        }
    }

    /**
     * 公开：启动指定包名的 App（供卡片/详情页的 🚪 跳转使用）。
     * 包名为空或未安装时静默失败。
     */
    fun openApp(context: Context, pkg: String) {
        if (pkg.isBlank()) return
        val pm = context.packageManager

        // 兜底：尝试启动目标包；launch intent 存在则启动，否则返回 false
        fun launchFromPkg(target: String): Boolean {
            return try {
                val intent = pm.getLaunchIntentForPackage(target)
                if (intent != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    Log.i(TAG, "openApp launched: $target")
                    true
                } else {
                    Log.w(TAG, "openApp: no launcher intent for $target")
                    false
                }
            } catch (e: Exception) {
                Log.w(TAG, "openApp launch failed for $target: ${e.message}")
                false
            }
        }

        // 1) 直接启动来源包（最常见）
        if (launchFromPkg(pkg)) return

        // 2) 媒体/文档 provider（无主 Activity 的系统服务提供者）→ 映射到真实相册类 App
        val mediaProviders = setOf(
            "com.google.android.providers.media.module", // AOSP/Google
            "com.android.providers.media",
            "com.android.providers.media.documents",
            "com.google.android.apps.photos"
        )
        if (pkg in mediaProviders) {
            val galleryCandidates = listOf(
                "com.google.android.apps.photos", // 自家
                "com.miui.gallery",               // 小米
                "com.huawei.photos",              // 华为
                "com.vivo.gallery",               // vivo/iQOO
                "com.oppo.gallery",               // OPPO
                "com.android.gallery3d"           // AOSP 兜底
            )
            for (c in galleryCandidates) {
                if (launchFromPkg(c)) return
            }
        }

        // 3) 终极兜底：让系统挑一个能处理相册的 App
        try {
            val selector = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
            selector.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(selector)
            Log.i(TAG, "openApp: launched gallery fallback")
        } catch (e: Exception) {
            Log.w(TAG, "openApp fallback gallery failed: ${e.message}")
        }
    }

    // Handle share/drag-drop intents from other apps.
    // Reads settings asynchronously -- does not block the caller.
    //
    // Supports:
    // - ACTION_PROCESS_TEXT: selected text (text selection menu, vivo Atomic Island drag)
    // - ACTION_SEND text/plain: direct text extraction
    // - ACTION_SEND image: OCR recognition
    fun handle(context: Context, intent: Intent?, scope: CoroutineScope) {
        if (intent == null) return
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_PROCESS_TEXT && action != Intent.ACTION_SEND_MULTIPLE) return

        val runId = runSeq.incrementAndGet()
        val appCtx = context.applicationContext

        // 多图分享暂不支持：明确提示一条通知 + 主页状态条，不再静默丢弃无感知
        if (action == Intent.ACTION_SEND_MULTIPLE) {
            failShare(appCtx, runId, "暂不支持多图分享", "请一次分享一张图片")
            showMultiShareHint(appCtx)
            return
        }

        _status.value = ShareStatus.Running(runId, "已收到分享内容，正在准备识别…")

        scope.launch {
            try {
                val settings = withContext(Dispatchers.IO) {
                    AppPreferences.observe(appCtx).first()
                }
                val isShare = action == Intent.ACTION_SEND
                val isProcessText = action == Intent.ACTION_PROCESS_TEXT
                if (isShare && !settings.enableIntentReceive) {
                    Log.d(TAG, "Intent receive disabled, skip")
                    failShare(appCtx, runId, "分享接收已关闭", "请在设置中开启「接收外部分享」")
                    return@launch
                }
                if (isProcessText && !settings.enableShareDetection) {
                    Log.d(TAG, "Share detection disabled, skip")
                    failShare(appCtx, runId, "划词识别已关闭", "请在设置中开启「划词/文字选择识别」")
                    return@launch
                }
                Log.d(TAG, "Received: action=$action, type=${intent.type}")
                dispatch(appCtx, intent, isProcessText, scope, runId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "分享处理异常", e)
                failShare(appCtx, runId, "分享处理出错", e.message?.take(80) ?: e.javaClass.simpleName)
            }
        }
    }

    private suspend fun dispatch(context: Context, intent: Intent, isProcessText: Boolean, scope: CoroutineScope, runId: Long) {
        val src = resolveShareSource(context, intent)
        if (isProcessText) {
            val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            if (!text.isNullOrBlank()) {
                processText(context, text, "TextSelection", scope, src, runId)
            } else {
                failShare(context, runId, "未获取到选中文字", "请重新选中包含取件码的文本")
            }
        } else when {
            intent.type?.startsWith("text/") == true -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!text.isNullOrBlank()) {
                    processText(context, text, "SharedText", scope, src, runId)
                } else {
                    failShare(context, runId, "分享的文本为空", "未读取到可识别的文字内容")
                }
            }
            intent.type?.startsWith("image/") == true -> {
                val uri: Uri? = getStreamUri(intent)
                if (uri != null) {
                    processImage(context, uri, "SharedImage", scope, src, runId)
                } else {
                    failShare(context, runId, "无法读取分享图片", "系统未提供有效的图片地址")
                }
            }
            else -> {
                failShare(context, runId, "不支持的分享类型", intent.type ?: "未知类型")
            }
        }
    }

    private suspend fun processText(
        context: Context, text: String, sourceLabel: String, scope: CoroutineScope,
        shareSource: ShareSource?, runId: Long
    ) {
        _status.value = ShareStatus.Running(runId, "正在分析分享文本…")
        // Low-4: 分享文本可能极长（整页复制/长文），截断到 20000 字符再处理，避免 OCR/正则/存储无界增长
        val clipped = text.take(20000)
        val lines = clipped.lines().map { line ->
            OCREngine.TextLine(text = line.trim(), boundingBox = null, confidence = 1.0f)
        }.filter { it.text.isNotBlank() }
        if (lines.isEmpty()) {
            failShare(context, runId, "分享文本无有效内容", "")
            return
        }
        val allText = lines.joinToString(" ") { it.text }
        val address = AddressExtractor.extractAddressFromStores(context, lines, allText)
        extractAndNotify(context, lines, "$sourceLabel | ${lines.joinToString(" ") { it.text }}", "", address, scope, shareSource = shareSource, runId = runId)
    }

    private suspend fun processImage(
        context: Context, uri: Uri, sourceLabel: String, scope: CoroutineScope,
        shareSource: ShareSource?, runId: Long
    ) {
        _status.value = ShareStatus.Running(runId, "正在读取分享图片…")
        val bitmap = withContext(Dispatchers.IO) {
            try {
                ImageUtils.decodeSampledBitmap(context, uri)
            } catch (e: Exception) {
                Log.e(TAG, "Read image failed: ${e.message}")
                null
            }
        }
        if (bitmap == null) {
            failShare(context, runId, "无法读取图片", "图片可能已损坏或无访问权限")
            return
        }

        // OCR + 券码检测（都在 recycle 前用同一张 bitmap）
        var lines: List<OCREngine.TextLine> = emptyList()
        var coupons: List<CouponDetector.CouponResult> = emptyList()
        var ocrError = false
        try {
            val settings = withContext(Dispatchers.IO) { AppPreferences.observe(context).first() }
            _status.value = ShareStatus.Running(runId, "正在 OCR 识别图片文字与二维码…")
            withContext(Dispatchers.Default) {
                try {
                    lines = OCREngine.recognize(bitmap)
                    if (settings.enableCouponCodes) {
                        coupons = CouponDetector.detect(bitmap)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "OCR failed", e)
                    ocrError = true
                }
            }
            if (ocrError) {
                failShare(context, runId, "图片文字识别出错", "请重试，或换一张更清晰的截图")
                return
            }
            if (lines.isEmpty() && coupons.isEmpty()) {
                Log.w(TAG, "分享图片识别无结果——OCR和条码检测均未返回内容")
                failShare(context, runId, "图片中未识别到文字或二维码", "请确认截图清晰且包含取件码/取餐码")
                return
            }

            val allText = lines.joinToString(" ") { it.text }
            // 主动分享由用户显式发起，不做身份码文字拦截（身份码防护仅作用于无障碍后台自动扫描）。

            // AI 图片通道：必须在 recycle 之前把图压成 base64（用户要求「发给 AI 的是照片」）。
            // 只有 AI 已启用、配置了 API Key、开启「AI 读取图片」且无券码时才压，避免白耗 CPU。
            val aiImage: String? = if (coupons.isEmpty() && settings.enableAI && settings.enableAiImage && settings.apiKey.isNotBlank()) {
                _status.value = ShareStatus.Running(runId, "正在准备图片发给 AI 识别…", "OCR 已读出 ${lines.size} 行文字")
                withContext(Dispatchers.IO) { ImageUtils.toBase64JpegForAi(bitmap) }
            } else {
                null
            }

            // 识别到结果才保存共享图片（详情页截图用）
            val pass1Size = bitmap.width to bitmap.height
            val screenshotPath = withContext(Dispatchers.IO) {
                ImageUtils.saveJpeg(context, "shared_images", "share", bitmap)
            }

            val address = AddressExtractor.extractAddressFromStores(context, lines, allText)
            val snippet = "$sourceLabel | ${lines.joinToString(" ") { it.text }}"
            extractAndNotify(
                context = context,
                lines = lines,
                rawSnippet = snippet,
                screenshotPath = screenshotPath,
                address = address,
                scope = scope,
                coupons = coupons,
                shareSource = shareSource,
                aiImageBase64 = aiImage,
                runId = runId,
                sourceImageUri = uri,
                pass1Size = pass1Size
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private suspend fun extractAndNotify(
        context: Context,
        lines: List<OCREngine.TextLine>,
        rawSnippet: String,
        screenshotPath: String = "",
        address: String = "",
        scope: CoroutineScope,
        coupons: List<CouponDetector.CouponResult> = emptyList(),
        shareSource: ShareSource? = null,
        aiImageBase64: String? = null,
        runId: Long = runSeq.incrementAndGet(),
        sourceImageUri: Uri? = null,
        pass1Size: Pair<Int, Int>? = null
    ) {
        val shareSourcePkg = shareSource?.pkg ?: ""
        val shareSourceName = shareSource?.name ?: ""
        val allText = lines.joinToString(" ") { it.text }

        val db = AppDatabase.getInstance(context)
        val settings = withContext(Dispatchers.IO) { AppPreferences.observe(context).first() }
        val allResults = mutableListOf<CodeExtractor.ExtractedCode>()
        // AI（视觉通道）读到的地址/柜号：code → 值，稍后交给管线在本地取不到时填空
        val aiAddressHints = mutableMapOf<String, String>()
        val aiCabinetHints = mutableMapOf<String, String>()
        // 选择性高清局部复扫补全的快递地址（仅填首轮空地址，不覆盖已有地址）
        val hdAddressHints = mutableMapOf<String, String>()

        // 券码：检测到二维码/条码并解码，code = 解码内容；不需要正则
        var hasCoupon = false
        if (settings.enableCouponCodes) {
            for (c in coupons) {
                val v = c.rawValue?.trim()
                if (v.isNullOrBlank()) continue
                if (!CodeValidator.isValidCouponPayload(v)) {
                    Log.d(TAG, "券码载荷不合规，已丢弃（长度 ${v.length}）")
                    continue
                }
                if (allResults.any { it.code == v && it.type == CodeExtractor.CodeType.coupon }) continue
                allResults.add(CodeExtractor.ExtractedCode(v, CodeExtractor.CodeType.coupon, "券码", 1.0f))
                hasCoupon = true
            }
        }

        var aiUsedImage = false
        var filteredByConfCount = 0
        var filteredByTypeCount = 0
        var aiNote = ""
        var aiWarning = ""
        // 识别到券码后互斥：不再做取餐码/取件码的识别与标注（避免券码+OCR码重复/误标）
        if (!hasCoupon) {
            _status.value = ShareStatus.Running(runId, "正在本地正则匹配…", "已读出 ${lines.size} 行文字")
            // 正则主路径先行（问题3：分享路径接入 AI，但不阻塞）
            val regexResults = withContext(Dispatchers.Default) { CodeExtractor.extract(lines, context = context, source = "share") }
            // 诊断日志（候选码值/来源/阈值属 PII，仅 DEBUG 输出；release 不落）
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "正则提取结果 ${regexResults.size} 条，置信度阈值=${settings.confidenceThreshold}，" +
                    "取件=${settings.enableParcelCodes}/取餐=${settings.enableFoodCodes}/券=${settings.enableCouponCodes}")
            }
            for (re in regexResults) {
                val confOk = re.confidence >= settings.confidenceThreshold
                val typeOk = !isTypeDisabled(re.type, settings)
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "正则候选 code=${re.code} type=${re.type} conf=${re.confidence} " +
                        "src=${re.source} → confOK=$confOk typeOK=$typeOk " +
                        if (confOk && typeOk) "【通过】" else "【被拒：${buildString {
                            if (!confOk) append("置信度${re.confidence}<阈值${settings.confidenceThreshold};")
                            if (!typeOk) append("类型${re.type}已关闭;")
                        }}】")
                }
                if (confOk && typeOk) {
                    allResults.add(re)
                } else {
                    if (!typeOk) filteredByTypeCount++
                    else if (!confOk) filteredByConfCount++
                }
            }

            // 选择性高清局部二次 OCR 复扫（仅在分享图片疑似漏码或快递码缺地址时触发，受 BitmapRegionDecoder 内存上限保护）
            if (sourceImageUri != null && pass1Size != null && settings.enableParcelCodes) {
                runSelectiveHdRescan(
                    context = context,
                    uri = sourceImageUri,
                    pass1Size = pass1Size,
                    pass1Lines = lines,
                    pass1FullAddress = address,
                    allResults = allResults,
                    hdAddressHints = hdAddressHints,
                    settings = settings,
                    runId = runId
                )
            }

            // AI 补识别：与短信路径对齐，设超时预算，超时仅用正则结果，绝不拖死落库/通知。
            // 图片通道（用户要求"发给 AI 的是照片"）：把整张图交给视觉模型，它直接读图并给出
            // 码值/品牌/地址；图片比文本慢，预算放宽到 25s；模型不支持图片时内部自动回退文本。
            if (settings.enableAI && settings.apiKey.isNotBlank()) {
                val imageMode = !aiImageBase64.isNullOrBlank()
                val budget = if (imageMode) 25_000L else 8_000L
                val aiStage = if (imageMode) "正在调用 AI 读图识别…" else "正在调用 AI 文本识别…"
                val aiDetail = if (allResults.isNotEmpty()) {
                    "本地正则已命中 ${allResults.size} 个码，等待 AI 补全地址与漏码"
                } else {
                    "本地正则暂未命中，等待 AI 识别（最多 ${budget / 1000} 秒）"
                }
                _status.value = ShareStatus.Running(runId, aiStage, aiDetail)

                val aiText = AddressExtractor.formatTextForAi(lines).ifBlank { allText }
                val aiRes = kotlinx.coroutines.withTimeoutOrNull(budget) {
                    if (imageMode) {
                        AIExtractor.extractFromImage(
                            imageBase64 = aiImageBase64!!,
                            apiKey = settings.apiKey,
                            apiBaseUrl = settings.apiBaseUrl,
                            model = settings.apiModel,
                            fallbackText = aiText
                        )
                    } else {
                        AIExtractor.extract(aiText, settings.apiKey, settings.apiBaseUrl, settings.apiModel)
                    }
                }
                if (aiRes != null) {
                    if (aiRes.error != null) {
                        Log.w(TAG, "AI 识别失败: ${aiRes.error}")
                        val errCat = AIExtractor.categorizeError(aiRes.error)
                        aiNote = "AI 未参与：$errCat"
                        aiWarning = aiNote
                    } else if (aiRes.results.isEmpty()) {
                        aiNote = "AI 已返回（未发现有效码）"
                    }
                    aiUsedImage = aiRes.usedImage
                    Log.i(TAG, "AI 返回 ${aiRes.results.size} 条（图片通道=${aiRes.usedImage}）" +
                        (if (BuildConfig.DEBUG) ": " + aiRes.results.joinToString { "${it.code}(${it.type})@${it.address}" } else ""))
                    val mergedPairs = allResults.map { it.code to it.type }.toMutableList()
                    val mergedSources = allResults.associate { it.code to it.source }.toMutableMap()
                    val beforeSize = mergedPairs.size
                    RecognitionPipeline.mergeAiResults(
                        aiRes.results, settings, mergedPairs, mergedSources, aiAddressHints, aiCabinetHints
                    )
                    for (idx in beforeSize until mergedPairs.size) {
                        val (c, t) = mergedPairs[idx]
                        allResults.add(CodeExtractor.ExtractedCode(c, t, mergedSources[c] ?: "unknown", 1.0f))
                    }
                } else {
                    Log.w(TAG, "AI 超时未返回（预算 ${budget}ms，图片通道=$imageMode），仅用正则结果")
                    aiNote = "AI 服务超时（${budget / 1000} 秒）"
                    aiWarning = "AI 未参与：$aiNote"
                }
            } else {
                // 诊断：把"为什么没跑"写到 Info 级（不含 PII）
                if (settings.enableAI && settings.apiKey.isBlank()) {
                    aiNote = "AI 已开启但读不到 API Key（请在设置中重新填写）"
                    aiWarning = aiNote
                }
                Log.i(TAG, "AI 识别未运行：enableAI=${settings.enableAI}, " +
                    if (settings.apiKey.isBlank()) "读不到 API Key（可能是 AndroidKeyStore 密钥丢失，需重新录入）" else "apiKey 已配置")
            }
        }

        if (allResults.isEmpty()) {
            Log.d(TAG, "最终识别结果为空 —— 正则与 AI 均未产出可入库的码（详见上方逐条候选日志）")
            if (screenshotPath.isNotBlank()) {
                withContext(Dispatchers.IO) { runCatching { java.io.File(screenshotPath).delete() } }
            }
            val (reason, detail) = buildNoResultFeedback(
                ocrLineCount = lines.size,
                filteredByTypeCount = filteredByTypeCount,
                filteredByConfCount = filteredByConfCount,
                aiEnabled = settings.enableAI,
                aiNote = aiNote
            )
            failShare(context, runId, reason, detail)
            return
        }

        _status.value = ShareStatus.Running(runId, "正在保存识别结果…", "共识别 ${allResults.size} 个码")
        // 逐码落库 + 站点学习（三路径共用管线）
        val saved = RecognitionPipeline.finalize(
            context = context,
            allResults = allResults.map { it.code to it.type },
            codeSources = allResults.associate { it.code to it.source },
            lines = lines,
            allText = allText,
            fullAddress = address,
            rawSnippet = rawSnippet,
            screenshotPath = screenshotPath,
            shareSourcePkg = shareSourcePkg,
            shareSourceName = shareSourceName,
            aiAddressHints = aiAddressHints,
            aiCabinetHints = aiCabinetHints,
            aiUsedImage = aiUsedImage,
            hdAddressHints = hdAddressHints,
            repo = db.repository
        )
        if (saved.isEmpty()) {
            failShare(context, runId, "识别结果未入库", "可能被过滤规则跳过")
            return
        }
        val (summary, detail) = buildSuccessFeedback(saved, aiWarning)
        _status.value = ShareStatus.Success(runId, summary, detail)
        if (aiWarning.isNotBlank()) {
            postToast(context, aiWarning, longDuration = true)
        }
        // 通知（同码同 type 已存在 → 重复提示；否则正常通知）
        for (s in saved) {
            RecognitionPipeline.notifySaved(context, { db.repository.countDuplicateGroups() },
                s.code, s.type, s.source, s.id, s.existed)
            RecognitionPipeline.logSaved(TAG, s.code, s.type, s.source, address, s.existed)
        }

        // 后置异步验证：地图地理编码 + 快递100 多运单号反查
        RecognitionPipeline.runPostVerifiers(
            context = context,
            scope = scope,
            settings = settings,
            saved = saved,
            allText = allText,
            allResults = allResults.map { it.code to it.type },
            repo = db.repository
        )
    }

    private val HD_ANCHOR_REGEX = Regex("取件|取货|待取|代收点|凭.{1,14}到")

    /**
     * 选择性高清局部二次 OCR 复扫：
     * 仅在「取件标签数 > 已识别快递码数」或「快递码存在空地址」时触发，
     * 借 [ImageUtils.decodeHighResRegion] 按锚点裁带解码（受内存上限保护），
     * 保守融合：只补空地址，且仅在高清结果完整保留首轮所有快递码且不超标签数时补充高置信（≥0.75）新码。
     */
    private suspend fun runSelectiveHdRescan(
        context: Context,
        uri: Uri,
        pass1Size: Pair<Int, Int>,
        pass1Lines: List<OCREngine.TextLine>,
        pass1FullAddress: String,
        allResults: MutableList<CodeExtractor.ExtractedCode>,
        hdAddressHints: MutableMap<String, String>,
        settings: AppPreferences.Settings,
        runId: Long
    ) {
        val (pass1W, pass1H) = pass1Size
        if (pass1W <= 0 || pass1H <= 0) return

        val ordered1 = OCREngine.sortReadingOrder(pass1Lines)
        val allCodes1 = allResults.map { it.code }
        val multi1 = allResults.distinctBy { it.code.uppercase() to it.type }.size > 1
        val text1 = ordered1.joinToString(" ") { it.text }
        val parcels1 = allResults
            .filter { it.type == CodeExtractor.CodeType.pickup_parcel }
            .distinctBy { it.code.uppercase() }
            .filterNot { r ->
                val win = AddressExtractor.extractAddressForCode(ordered1, r.code, allCodes1)
                CardRepair.isVerification(ordered1, r.code, win)
            }

        val pass1Addresses = LinkedHashMap<String, String>(parcels1.size)
        for (r in parcels1) {
            val local = AddressExtractor.extractAddressForCode(ordered1, r.code, allCodes1)
            val resolved = AddressExtractor.resolveAddress(ordered1, text1, local, pass1FullAddress, multi1)
            val card = if (!multi1) ordered1 else AddressExtractor.cardLinesForCode(ordered1, r.code, allCodes1)
            val ranked = AddressRanker.choose(card, r.code, resolved)
            pass1Addresses[r.code.uppercase()] = StationEvidence.normalize(ranked)
        }

        val markers = pass1Lines.count { "取件码" in it.text || "取件出示" in it.text }
        val missingAddress = pass1Addresses.values.any { it.isBlank() }
        if (!StationEvidence.shared.shouldRetry(markers, parcels1.size, missingAddress)) return

        val anchors = pass1Lines.filter { HD_ANCHOR_REGEX.containsMatchIn(it.text) }.mapNotNull { it.boundingBox }
        val paddingPx = pass1W * 0.48f
        val topPx = ((anchors.minOfOrNull { it.top } ?: 0) - paddingPx).coerceAtLeast(0f)
        val bottomPx = ((anchors.maxOfOrNull { it.bottom } ?: pass1H) + paddingPx).coerceAtMost(pass1H.toFloat())
        val topRatio = topPx / pass1H
        val bottomRatio = bottomPx / pass1H

        _status.value = ShareStatus.Running(runId, "正在高清局部复扫补全地址与漏码…")
        val hdBitmap = withContext(Dispatchers.IO) {
            ImageUtils.decodeHighResRegion(context, uri, topRatio, bottomRatio, maxOf(pass1W, pass1H))
        } ?: return

        val hdLines = try {
            withContext(Dispatchers.Default) { OCREngine.recognize(hdBitmap) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "高清局部 OCR 失败，保留首轮结果: ${e.message}")
            return
        } finally {
            if (!hdBitmap.isRecycled) hdBitmap.recycle()
        }
        if (hdLines.isEmpty()) return

        val hdOrdered = OCREngine.sortReadingOrder(hdLines)
        val hdText = hdOrdered.joinToString(" ") { it.text }
        val hdFullAddr = AddressExtractor.extractAddressFromStores(context, hdOrdered, hdText)
        val hdExtracted = withContext(Dispatchers.Default) {
            CodeExtractor.extract(hdLines, context = context, source = "share")
        }.filter {
            it.type == CodeExtractor.CodeType.pickup_parcel &&
                it.confidence >= settings.confidenceThreshold
        }.distinctBy { it.code.uppercase() }

        val hdCodesList = hdExtracted.map { it.code }
        val hdMulti = hdExtracted.size > 1
        val hdParcelMap = LinkedHashMap<String, Pair<CodeExtractor.ExtractedCode, String>>()
        for (r in hdExtracted) {
            val local = AddressExtractor.extractAddressForCode(hdOrdered, r.code, hdCodesList)
            if (CardRepair.isVerification(hdOrdered, r.code, local)) continue
            val resolved = AddressExtractor.resolveAddress(hdOrdered, hdText, local, hdFullAddr, hdMulti)
            val card = if (!hdMulti) hdOrdered else AddressExtractor.cardLinesForCode(hdOrdered, r.code, hdCodesList)
            val ranked = StationEvidence.normalize(AddressRanker.choose(card, r.code, resolved))
            hdParcelMap[r.code.uppercase()] = r to ranked
        }

        var filled = 0
        for ((codeUpper, pass1Addr) in pass1Addresses) {
            val hdAddr = hdParcelMap[codeUpper]?.second ?: continue
            val candidate = StationEvidence.shared.fill(pass1Addr, hdAddr)
            if (candidate != pass1Addr) {
                hdAddressHints[codeUpper] = candidate
                filled++
            }
        }

        var added = 0
        if (StationEvidence.shared.allowExtras(pass1Addresses.keys, hdParcelMap.keys, markers)) {
            for ((codeUpper, pair) in hdParcelMap) {
                if (codeUpper in pass1Addresses) continue
                val (extracted, hdAddr) = pair
                if (extracted.confidence < 0.75f) continue
                val reliableAddr = StationEvidence.shared.fill("", hdAddr)
                if (reliableAddr.isBlank()) continue
                if (allResults.none { it.code.equals(extracted.code, ignoreCase = true) && it.type == extracted.type }) {
                    allResults.add(extracted)
                    hdAddressHints[codeUpper] = reliableAddr
                    added++
                }
            }
        }
        if (BuildConfig.DEBUG && (filled > 0 || added > 0)) {
            Log.d(TAG, "高清局部复扫生效：补空地址=$filled，补漏码=$added")
        }
    }

    /** 该类型是否被用户关闭（统一走 RecognitionPipeline，避免三份 switch 漂移） */
    private fun isTypeDisabled(type: CodeExtractor.CodeType, settings: AppPreferences.Settings): Boolean =
        !RecognitionPipeline.isTypeEnabled(type, settings)

    /** 多图分享提示（ACTION_SEND_MULTIPLE 暂不支持逐张处理，明确告知用户）。 */
    private fun showMultiShareHint(context: Context) {
        // Android 13+ 无通知权限时静默（与主通知路径一致）
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            val nm = context.getSystemService(android.app.NotificationManager::class.java) ?: return
            nm.createNotificationChannel(android.app.NotificationChannel(
                "share_hint", "分享提示", android.app.NotificationManager.IMPORTANCE_DEFAULT))
            nm.notify(
                "share_multi".hashCode() and 0x7fffffff,
                androidx.core.app.NotificationCompat.Builder(context, "share_hint")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("码上闪记")
                    .setContentText("暂不支持多图分享，请一次分享一张图片")
                    .setAutoCancel(true)
                    .setTimeoutAfter(5000)
                    .build()
            )
        } catch (e: Exception) {
            Log.w(TAG, "多图提示通知失败: ${e.message}")
        }
    }
}
