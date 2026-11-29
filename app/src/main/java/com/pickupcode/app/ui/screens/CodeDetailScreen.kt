package com.pickupcode.app.ui.screens

import android.content.Intent
import android.util.Log
import android.util.LruCache
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.BitmapFactory
import com.pickupcode.app.data.CodeHistory
import com.pickupcode.app.extractor.CodeExtractor
import com.pickupcode.app.extractor.CodeValidator
import com.pickupcode.app.learner.CommonStationStore
import com.pickupcode.app.learner.PatternLearner
import com.pickupcode.app.ui.components.BrandBadge
import com.pickupcode.app.ui.components.BrandLogo
import com.pickupcode.app.ui.components.IconText
import com.pickupcode.app.ui.components.IdentityCodeTopBarActions
import com.pickupcode.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Medium-5: 确认/标记错误状态（含异步加载的初始值），避免组合期同步读 SharedPreferences。 */
private data class DetailConfirmState(
    val codeConfirmed: Boolean = false,
    val codeIncorrect: Boolean = false,
    val sourceConfirmed: Boolean = false,
    val sourceIncorrect: Boolean = false,
    val addrConfirmed: Boolean = false,
    val addrIncorrect: Boolean = false
)

private fun PatternLearner.ConfirmFlags.toDetailState() = DetailConfirmState(
    codeConfirmed = codeConfirmed,
    codeIncorrect = codeIncorrect,
    sourceConfirmed = sourceConfirmed,
    sourceIncorrect = sourceIncorrect,
    addrConfirmed = addrConfirmed,
    addrIncorrect = addrIncorrect
)

/** 截屏宽高比内存缓存：二次进入详情页时首帧即可按精确比例占位，避免图片加载后卡片高度突变。 */
private val screenshotAspectCache = LruCache<String, Float>(32)

private data class ScreenshotLoadState(
    val exists: Boolean = true,
    val bitmap: android.graphics.Bitmap? = null
)

/** 详情页可编辑字段（M20：编辑走定向 UPDATE，避免整行覆盖丢更新）。
 *  命名用 EditField，避免与下方同名 Composable 函数 EditableField 产生声明冲突。 */
enum class EditField { CODE, SOURCE, CABINET, ADDRESS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodeDetailScreen(
    item: CodeHistory,
    onBack: () -> Unit,
    onUpdateField: (EditField, String) -> Unit,
    onMarkDone: ((Long) -> Unit)? = null
) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    // 优先复用首页预热的内存缓存（零 IO），使首帧即呈现真实状态，避免 InlineConfirm 按钮行 1~2 帧后坍缩跳动；
    // 冷恢复（如进程重建直接进详情页）时走 IO 线程异步回填（保留 Medium-5）。
    val cachedConfirm = remember(item.id) { PatternLearner.peekConfirmFlags(item.id)?.toDetailState() }
    var confirmState by remember(item.id) { mutableStateOf(cachedConfirm ?: DetailConfirmState()) }
    var confirmLoaded by remember(item.id) { mutableStateOf(cachedConfirm != null) }
    LaunchedEffect(item.id) {
        if (!confirmLoaded) {
            val loaded = withContext(Dispatchers.IO) {
                PatternLearner.loadConfirmFlags(ctx, item.id).toDetailState()
            }
            if (confirmState == DetailConfirmState()) {
                confirmState = loaded
            }
            confirmLoaded = true
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "详情",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
                // 身份码跳转：三家分开、各带 logo（用户要求放在标题栏右侧）
                actions = { IdentityCodeTopBarActions() },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 2026-09-15 用户要求：删掉「类型」卡片（码值类型在主页列表已有筛选/徽标体现，详情页里冗余）
            EditableField(label = "码值", value = item.code, displayFontSize = 28.sp, displayFontWeight = FontWeight.Bold,
                onSave = { newCode ->
                    onUpdateField(EditField.CODE, newCode)
                })
            if (item.isActive) {
                InlineConfirm("码值正确", confirmed = confirmState.codeConfirmed, incorrect = confirmState.codeIncorrect,
                    onCorrect = {
                        confirmState = confirmState.copy(codeConfirmed = true)
                        PatternLearner.setCodeConfirmed(ctx, item.id, true)
                        scope.launch(Dispatchers.IO) {
                            PatternLearner.recordVerified(ctx, CodeValidator.getPatternId(item.code))
                            // 用户确认"这个码是对的" → 1 条即成规（详见 PatternLearner 的"用户确认通道"）
                            PatternLearner.learnFromConfirmedCode(ctx, item.code, item.type)
                        }
                    },
                    onIncorrect = {
                        confirmState = confirmState.copy(codeIncorrect = true)
                        PatternLearner.setCodeIncorrect(ctx, item.id, true)
                        scope.launch(Dispatchers.IO) {
                            PatternLearner.recordCodeIncorrect(ctx, CodeValidator.getPatternId(item.code))
                            // A3: 该码值加入可学习排除，之后识别不再把它当取件码。
                            // 注意：不把误报文本喂入学习池(unmatched_samples)——否则会学生出与"排除"矛盾的新规则。
                            PatternLearner.addExclude(ctx, item.code)
                            // 回喂已学规则：给匹配到该码的规则加 badCount，累积 ≥3 自动停用
                            PatternLearner.markLearnedRuleBad(ctx, item.code)
                        }
                    }
                )
            }

            EditableField(label = "来源", value = item.source, displayFontSize = 18.sp,
                onSave = { onUpdateField(EditField.SOURCE, it) },
                leadingIcon = {
                    // 品牌单色图标（未收录的品牌不显示，仅文字）；容器+配色与主页卡统一（BrandBadge）
                    val lr = BrandLogo.logoRes(item.source, item.shareSourceName, item.shareSourcePkg)
                    if (lr != null) {
                        BrandBadge(
                            res = lr,
                            contentDescription = item.source,
                            boxSize = 32.dp
                        )
                    }
                },
                trailingAction = {
                    // 跳转来源 App（与取件地址卡的导航图标同布局：右端图标）
                    if (item.shareSourcePkg.isNotBlank()) {
                        IconButton(onClick = { com.pickupcode.app.share.ShareReceiver.openApp(ctx, item.shareSourcePkg) }) {
                            Image(
                                painter = painterResource(R.drawable.ic_door_open),
                                contentDescription = "打开来源应用",
                                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                })
            if (item.isActive) {
                InlineConfirm("来源正确", confirmed = confirmState.sourceConfirmed, incorrect = confirmState.sourceIncorrect,
                    onCorrect = {
                        confirmState = confirmState.copy(sourceConfirmed = true)
                        PatternLearner.setSourceConfirmed(ctx, item.id, true)
                        scope.launch(Dispatchers.IO) {
                            PatternLearner.recordSourceMatch(ctx, item.source)
                        }
                    },
                    onIncorrect = {
                        confirmState = confirmState.copy(sourceIncorrect = true)
                        PatternLearner.setSourceIncorrect(ctx, item.id, true)
                        scope.launch(Dispatchers.IO) {
                            PatternLearner.recordSourceIncorrect(ctx, item.source)
                        }
                    }
                )
            }

            if (item.cabinetNumber.isNotBlank()) {
                EditableField(label = "柜号", value = item.cabinetNumber, displayFontSize = 16.sp,
                    onSave = { onUpdateField(EditField.CABINET, it) })
            }

            if (item.pickupAddress.isNotBlank()) {
                EditableField(label = "取件地址", value = item.pickupAddress, displayFontSize = 16.sp,
                    onSave = { onUpdateField(EditField.ADDRESS, it) },
                    trailingAction = {
                        // 唤起导航：用 geo: URI 让系统地图应用弹出选择（与分享来源卡片的「打开来源」同布局）
                        IconButton(onClick = { launchNavigation(ctx, item.pickupAddress) }) {
                            Image(
                                painter = painterResource(R.drawable.ic_map_pin),
                                contentDescription = "导航到取件地址",
                                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    })

                // C2: 常用取件点提示（优先读首页预热的内存缓存，避免首帧缺席、1~2 帧后突然插入顶开下方布局；
                // 编辑地址后也会在 producer 重跑时同步刷新）
                val cachedFreq = remember(item.pickupAddress) {
                    if (CommonStationStore.isPickupPointsCacheReady()) {
                        CommonStationStore.peekFrequentPickupPoint(item.pickupAddress)
                    } else null
                }
                val freqPoint by produceState<CommonStationStore.PickupPoint?>(cachedFreq, item.pickupAddress) {
                    value = if (CommonStationStore.isPickupPointsCacheReady()) {
                        CommonStationStore.peekFrequentPickupPoint(item.pickupAddress)
                    } else {
                        withContext(Dispatchers.IO) { CommonStationStore.isFrequentPickupPoint(ctx, item.pickupAddress) }
                    }
                }
                val freq = freqPoint  // 捕获局部值，便于智能转换
                if (freq != null) {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip(
                            onClick = {},
                            label = {
                                IconText(R.drawable.ic_house, "常用取件点 · 已取 ${freq.count} 次",
                                    iconSize = 13.dp,
                                    style = MaterialTheme.typography.labelSmall)
                            },
                            colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                        )
                    }
                }

                // Show geo verification badge
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (item.geoVerified) {
                        AssistChip(
                            onClick = {},
                            label = {
                                IconText(R.drawable.ic_map_pin, "地图已验证",
                                    iconSize = 13.dp,
                                    style = MaterialTheme.typography.labelSmall)
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                        if (item.geoFormattedAddress.isNotBlank() && item.geoFormattedAddress != item.pickupAddress) {
                            Text(
                                item.geoFormattedAddress,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }
                }
                if (item.isActive) {
                    InlineConfirm("地址正确", confirmed = confirmState.addrConfirmed, incorrect = confirmState.addrIncorrect,
                        onCorrect = {
                            confirmState = confirmState.copy(addrConfirmed = true)
                            PatternLearner.setAddrConfirmed(ctx, item.id, true)
                            scope.launch(Dispatchers.IO) {
                                PatternLearner.recordAddressVerified(ctx, item.pickupAddress, 1.0f)
                            }
                        },
                        onIncorrect = {
                            confirmState = confirmState.copy(addrIncorrect = true)
                            PatternLearner.setAddrIncorrect(ctx, item.id, true)
                            scope.launch(Dispatchers.IO) {
                                PatternLearner.recordAddressIncorrect(ctx, item.pickupAddress)
                            }
                        }
                    )
                }
            }

            var showFullscreen by remember { mutableStateOf(false) }
            if (item.screenshotPath.isNotBlank()) {
                val cachedAspect = remember(item.screenshotPath) { screenshotAspectCache.get(item.screenshotPath) }
                val screenshotState by produceState(initialValue = ScreenshotLoadState(), item.screenshotPath) {
                    val loaded = withContext(Dispatchers.IO) {
                        if (!File(item.screenshotPath).exists()) {
                            ScreenshotLoadState(exists = false, bitmap = null)
                        } else {
                            // M3: 大图降采样解码，避免 4K 截图 BitmapFactory.decodeFile 直接 OOM
                            val bmp = decodeSampledBitmap(item.screenshotPath, 1600)
                            if (bmp != null && bmp.height > 0) {
                                screenshotAspectCache.put(item.screenshotPath, bmp.width.toFloat() / bmp.height.toFloat())
                            }
                            ScreenshotLoadState(exists = bmp != null, bitmap = bmp)
                        }
                    }
                    value = loaded
                }
                // 不手动 recycle：Compose 的 Bitmap.asImageBitmap() 与状态共享受管理时，手动 recycle 可能造成
                // 「已回收位图仍在绘制」崩溃（Canvas 绘制期 native 已释放）。交由 GC/Compose 生命周期管理。
                if (screenshotState.exists) {
                    val bitmap = screenshotState.bitmap
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = bitmap != null) { showFullscreen = true },
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Column(Modifier.padding(16.dp).animateContentSize()) {
                            IconText(R.drawable.ic_camera, "截屏（点击放大）",
                                iconSize = 15.dp,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(8.dp))
                            if (bitmap != null) {
                                Image(bitmap = bitmap.asImageBitmap(), contentDescription = "截屏",
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.FillWidth)
                            } else {
                                // 解码完成前先按缓存比例或默认高度占位，避免从 0dp 瞬间撑开推挤下方卡片
                                val placeholderModifier = if (cachedAspect != null && cachedAspect > 0f) {
                                    Modifier.fillMaxWidth().aspectRatio(cachedAspect)
                                } else {
                                    Modifier.fillMaxWidth().height(200.dp)
                                }
                                Box(
                                    modifier = placeholderModifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                                )
                            }
                            IconText(R.drawable.ic_pointer, "点击放大查看",
                                iconSize = 13.dp,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    if (showFullscreen) {
                        // 无边框全屏预览：黑底 + 完整图片（含长宽比）居中，点任意处关闭
                        androidx.compose.ui.window.Dialog(
                            onDismissRequest = { showFullscreen = false },
                            properties = androidx.compose.ui.window.DialogProperties(
                                dismissOnBackPress = true,
                                dismissOnClickOutside = true,
                                usePlatformDefaultWidth = false  // 铺满全屏，去掉 AlertDialog 的默认宽度限制与卡片边框
                            )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black)
                                    .clickable { showFullscreen = false },
                                contentAlignment = Alignment.Center
                            ) {
                                bitmap?.let { bmp ->
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "截屏全屏",
                                        modifier = Modifier.fillMaxSize().padding(12.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("OCR 原始文本", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(item.rawTextSnippet.ifBlank { "（无原始数据）" }, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 20.sp)
                }
            }

            Text(formatTimestamp(item.timestamp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (item.isActive) {
                val appCtx = ctx.applicationContext
                val confirmAll: () -> Unit = {
                    if (!confirmState.codeConfirmed && !confirmState.codeIncorrect) {
                        confirmState = confirmState.copy(codeConfirmed = true)
                        PatternLearner.setCodeConfirmed(appCtx, item.id, true)
                        com.pickupcode.app.App.appScope.launch(Dispatchers.IO) {
                            PatternLearner.recordVerified(appCtx, CodeValidator.getPatternId(item.code))
                            PatternLearner.learnFromConfirmedCode(appCtx, item.code, item.type)
                        }
                    }
                    if (!confirmState.sourceConfirmed && !confirmState.sourceIncorrect) {
                        confirmState = confirmState.copy(sourceConfirmed = true)
                        PatternLearner.setSourceConfirmed(appCtx, item.id, true)
                        com.pickupcode.app.App.appScope.launch(Dispatchers.IO) { PatternLearner.recordSourceMatch(appCtx, item.source) }
                    }
                    if (item.pickupAddress.isNotBlank() && !confirmState.addrConfirmed && !confirmState.addrIncorrect) {
                        confirmState = confirmState.copy(addrConfirmed = true)
                        PatternLearner.setAddrConfirmed(appCtx, item.id, true)
                        com.pickupcode.app.App.appScope.launch(Dispatchers.IO) { PatternLearner.recordAddressVerified(appCtx, item.pickupAddress, 1.0f) }
                    }
                }
                if (onMarkDone != null) {
                    Button(
                        onClick = {
                            confirmAll()
                            // C2: 标记已取时把取件地址登记为常用取件点（挂到 App.appScope，避免 onMarkDone→onBack 销毁页面取消 IO）
                            if (item.pickupAddress.isNotBlank()) {
                                com.pickupcode.app.App.appScope.launch(Dispatchers.IO) {
                                    CommonStationStore.registerPickupPoint(appCtx, item.pickupAddress)
                                }
                            }
                            onMarkDone(item.id)
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        IconText(
                            R.drawable.ic_package, "标记已取", iconSize = 16.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                            iconTint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
                // C3: 稍后提醒（1 小时后推通知）
                Row(Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            com.pickupcode.app.notification.CodeNotificationManager.remindLater(
                                ctx, item.code,
                                when (item.type) { "pickup_parcel" -> com.pickupcode.app.extractor.CodeExtractor.CodeType.pickup_parcel; "coupon" -> com.pickupcode.app.extractor.CodeExtractor.CodeType.coupon; else -> com.pickupcode.app.extractor.CodeExtractor.CodeType.pickup_food },
                                item.source
                            )
                            android.widget.Toast.makeText(ctx, "已设置 1 小时后稍后提醒", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
                    ) {
                        IconText(R.drawable.ic_alarm_clock, "稍后提醒", iconSize = 16.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineConfirm(label: String, confirmed: Boolean, incorrect: Boolean, onCorrect: () -> Unit, onIncorrect: () -> Unit) {
    if (confirmed || incorrect) {
        if (confirmed) {
            IconText(
                R.drawable.ic_check,
                label,
                iconSize = 13.dp,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            Text(
                "已标记错误",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onCorrect,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
        TextButton(
            onClick = onIncorrect,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
        ) {
            Text("标记错误", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun EditableField(label: String, value: String, displayFontSize: androidx.compose.ui.unit.TextUnit,
                          displayFontWeight: FontWeight? = null, onSave: (String) -> Unit,
                          leadingIcon: (@Composable () -> Unit)? = null,
                          trailingAction: (@Composable () -> Unit)? = null) {
    var editing by remember { mutableStateOf(false) }
    var editedValue by remember(value) { mutableStateOf(value) }
    val scope = rememberCoroutineScope()
    // 卡片背景与首页/设置页一致（纯白 surface + 浅灰 background 分层 + 18dp 大圆角）
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            Modifier.padding(16.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 前置图标（如：来源行的品牌 logo），可空则不占位
            if (leadingIcon != null) {
                Box(Modifier.padding(end = 12.dp), contentAlignment = Alignment.Center) {
                    leadingIcon()
                }
            }
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                if (editing) {
                    OutlinedTextField(editedValue, { editedValue = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { editing = false }) { Text("取消") }
                        TextButton(onClick = { editing = false; scope.launch { onSave(editedValue) } }) { Text("保存") } }
                } else {
                    // H9: 深色模式下黑字不可读，改用 onSurface
                    Text(value, fontSize = displayFontSize, fontWeight = displayFontWeight, color = MaterialTheme.colorScheme.onSurface)
                    TextButton(
                        onClick = { editing = true; editedValue = value },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                    ) { Text("编辑") }
                }
            }
            // 右侧尾部动作（如：地址卡片的 📍 唤起导航），可空则只占左侧
            if (trailingAction != null) {
                trailingAction()
            }
        }
    }
}

private val DETAIL_TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private fun formatTimestamp(epochMillis: Long): String {
    return ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault()).format(DETAIL_TIMESTAMP_FORMATTER)
}

/** 唤起系统导航：Geo URI → 弹出已装地图 App（高德/百度/腾讯等）匹配导航。 */
private fun launchNavigation(context: android.content.Context, address: String) {
    if (address.isBlank()) return
    try {
        val encoded = android.net.Uri.encode(address, ",，，。. ")
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=$encoded"))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (e: Exception) {
        Log.w("CodeDetail", "唤起导航失败: ${e.message}")
        android.widget.Toast.makeText(context, "无法打开导航应用", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/** M3: 大图降采样解码（目标最长边 maxDim px，取 2 的幂采样），避免位图 OOM。 */
private fun decodeSampledBitmap(path: String, maxDim: Int): android.graphics.Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        var w = bounds.outWidth
        var h = bounds.outHeight
        while (w / 2 >= maxDim || h / 2 >= maxDim) { w /= 2; h /= 2; sample *= 2 }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeFile(path, opts)
    } catch (_: Exception) {
        null
    }
}
