package com.pickupcode.app

import android.os.Build
import android.content.Intent
import android.util.Log
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.pickupcode.app.data.AppDatabase
import com.pickupcode.app.data.CodeHistory
import com.pickupcode.app.extractor.CodeExtractor
import com.pickupcode.app.learner.CommonStationStore
import com.pickupcode.app.learner.PatternLearner
import com.pickupcode.app.service.CodeCompletion
import com.pickupcode.app.preferences.AppPreferences
import com.pickupcode.app.share.ShareReceiver
import com.pickupcode.app.service.PickupCodeAccessibilityService
import com.pickupcode.app.ui.components.LocalAnimatedVisibilityScope
import com.pickupcode.app.ui.components.LocalSharedTransitionScope
import com.pickupcode.app.ui.components.ManualCodeDialog
import com.pickupcode.app.ui.components.UpdateAvailableDialog
import com.pickupcode.app.util.UpdateChecker
import com.pickupcode.app.widget.PickupWidgetIntents
import com.pickupcode.app.ui.screens.CodeDetailScreen
import com.pickupcode.app.ui.screens.EditField
import com.pickupcode.app.ui.screens.DedupScreen
import com.pickupcode.app.ui.screens.IdentityCodeScreen
import com.pickupcode.app.ui.screens.RulesScreen
import com.pickupcode.app.ui.screens.SavedAddressScreen
import com.pickupcode.app.ui.screens.SettingsScreen
import com.pickupcode.app.ui.screens.StatsScreen
import com.pickupcode.app.ui.screens.home.HomeScreen
import com.pickupcode.app.ui.screens.trash.TrashScreen
import com.pickupcode.app.ui.theme.PickupCodeTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var hasNotificationPermission by mutableStateOf(false)
    private var isAccessibilityEnabled by mutableStateOf(false)
    private var isAccessibilityConnected by mutableStateOf(false)
    // Medium-1: currentScreen/selectedCodeId/showManualDialog 已移至 setContent 内用 rememberSaveable 管理（旋转不丢状态）
    // B3: showDuplicate 通知点击后待处理的去重入口跳转（onCreate/onNewIntent 置位，组合期消费）
    private var pendingDedup by mutableStateOf(false)
    // 收到新的分享/划词 Intent 时切回主页，确保用户立刻看到实时识别进度与结果状态条
    private var pendingShareHome by mutableStateOf(false)
    // 桌面卡片直达目标（详情 / 手动录入 / 身份码页），在组合期 LaunchedEffect 消费后立即复位
    private var pendingDetailCodeId by mutableLongStateOf(-1L)
    private var pendingManualDialog by mutableStateOf(false)
    private var pendingIdentityCode by mutableStateOf(false)
    // 开屏异步检测到的可用新版本（非空时弹出更新提示对话框）
    private var availableUpdate by mutableStateOf<UpdateChecker.ReleaseInfo?>(null)

    enum class Screen { Home, Settings, Detail, Trash, Stats, Dedup, SavedAddress, IdentityCode, Rules }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasNotificationPermission = granted }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // 处理外部分享/拖放 Intent（首次启动时）
        ShareReceiver.handle(this, intent, App.appScope)
        // B3: 消费通知导航 extra（showDuplicate 的 show_dedup）
        consumeNotificationExtras(intent)

        hasNotificationPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } else true

        // Medium-2: 组合期不再同步读无障碍状态（每次重组重复 binder 调用）；onCreate 先赋值一次，onResume 持续刷新
        refreshAccessibilityStates()
        // 冷启动竞态：无障碍服务绑定可能晚于 Activity 创建（几百 ms~秒级），1.5s 后补刷一次
        Handler(Looper.getMainLooper()).postDelayed({ refreshAccessibilityStates() }, 1500)

        // 开屏异步检测 GitHub Releases 新版本（静默后台执行，不阻塞启动）
        checkUpdateOnLaunch()

        setContent {
            // Medium-1: 导航状态用 rememberSaveable 管理，旋转屏幕不丢失
            var currentScreen by rememberSaveable { mutableStateOf(Screen.Home.name) }
            var selectedCodeId by rememberSaveable { mutableLongStateOf(-1L) }
            // 主页点击时顺带缓存内存快照，作为详情页 Flow 首帧初始值，避免闪 1~2 帧「加载中...」
            var selectedCodeSnapshot by remember { mutableStateOf<CodeHistory?>(null) }
            var showManualDialog by rememberSaveable { mutableStateOf(false) }
            val screen = Screen.valueOf(currentScreen)

            val settings by AppPreferences.observe(this)
                .collectAsState(initial = AppPreferences.Settings())

            BackHandler(enabled = screen != Screen.Home) {
                currentScreen = when (screen) {
                    Screen.SavedAddress, Screen.Rules, Screen.Stats -> Screen.Settings.name
                    else -> Screen.Home.name
                }
            }

            // B3: 消费通知 extra 驱动的去重页跳转（组合期用 LaunchedEffect 置状态，避免直接改路由）
            LaunchedEffect(pendingDedup) {
                if (pendingDedup) {
                    currentScreen = Screen.Dedup.name
                    pendingDedup = false
                }
            }
            LaunchedEffect(pendingShareHome) {
                if (pendingShareHome) {
                    currentScreen = Screen.Home.name
                    pendingShareHome = false
                }
            }
            LaunchedEffect(pendingDetailCodeId) {
                val targetId = pendingDetailCodeId
                if (targetId > 0) {
                    selectedCodeId = targetId
                    selectedCodeSnapshot = null
                    currentScreen = Screen.Detail.name
                    pendingDetailCodeId = -1L
                }
            }
            LaunchedEffect(pendingManualDialog) {
                if (pendingManualDialog) {
                    currentScreen = Screen.Home.name
                    showManualDialog = true
                    pendingManualDialog = false
                }
            }
            LaunchedEffect(pendingIdentityCode) {
                if (pendingIdentityCode) {
                    currentScreen = Screen.IdentityCode.name
                    pendingIdentityCode = false
                }
            }

            @OptIn(ExperimentalSharedTransitionApi::class)
            PickupCodeTheme(darkMode = settings.darkMode) {
                SharedTransitionLayout {
                    CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                        AnimatedContent(
                            targetState = screen,
                            transitionSpec = {
                                if (
                                    (initialState == Screen.Home && targetState == Screen.Detail) ||
                                    (initialState == Screen.Detail && targetState == Screen.Home)
                                ) {
                                    fadeIn(animationSpec = tween(220)) togetherWith
                                        fadeOut(animationSpec = tween(180))
                                } else {
                                    fadeIn(animationSpec = tween(180)) togetherWith
                                        fadeOut(animationSpec = tween(150))
                                }
                            },
                            label = "screen_transition"
                        ) { targetScreen ->
                            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                when (targetScreen) {
                                    Screen.Home -> HomeScreen(
                                        hasNotificationPermission = hasNotificationPermission,
                                        isAccessibilityEnabled = isAccessibilityConnected,
                                        accessibilityEnabledInSettings = isAccessibilityEnabled,
                                        hideAccessibilityCard = settings.hideAccessibilityCard,
                                        hideGuideCard = settings.hideGuideCard,
                                        onRequestNotificationPermission = {
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                notificationPermissionLauncher.launch(
                                                    android.Manifest.permission.POST_NOTIFICATIONS
                                                )
                                            }
                                        },
                                        onEnableAccessibility = { openAccessibilitySettings() },
                                        onHideAccessibilityCard = {
                                            lifecycleScope.launch(Dispatchers.IO) {
                                                AppPreferences.setHideAccessibilityCard(this@MainActivity, true)
                                            }
                                        },
                                        onHideGuideCard = {
                                            lifecycleScope.launch(Dispatchers.IO) {
                                                AppPreferences.setHideGuideCard(this@MainActivity, true)
                                            }
                                        },
                                        onSettingsClick = { currentScreen = Screen.Settings.name },
                                        onItemClick = { item ->
                                            selectedCodeId = item.id
                                            selectedCodeSnapshot = item
                                            currentScreen = Screen.Detail.name
                                        },
                                        onFabClick = { showManualDialog = true },
                                        onTrashClick = { currentScreen = Screen.Trash.name },
                                        onDedupClick = { currentScreen = Screen.Dedup.name }
                                    )
                                    Screen.Settings -> SettingsScreen(
                                        onBack = { currentScreen = Screen.Home.name },
                                        onStatsClick = { currentScreen = Screen.Stats.name },
                                        onSavedAddressClick = { currentScreen = Screen.SavedAddress.name },
                                        onRulesClick = { currentScreen = Screen.Rules.name }
                                    )
                                    Screen.Detail -> DetailScreenWrapper(
                                        codeId = selectedCodeId,
                                        initialItem = selectedCodeSnapshot?.takeIf { it.id == selectedCodeId },
                                        onBack = { currentScreen = Screen.Home.name }
                                    )
                                    Screen.Trash -> TrashScreen(
                                        onBack = { currentScreen = Screen.Home.name }
                                    )
                                    Screen.Stats -> StatsScreen(
                                        onBack = { currentScreen = Screen.Settings.name }
                                    )
                                    Screen.Dedup -> DedupScreen(
                                        onBack = { currentScreen = Screen.Home.name }
                                    )
                                    Screen.SavedAddress -> SavedAddressScreen(
                                        onBack = { currentScreen = Screen.Settings.name }
                                    )
                                    Screen.IdentityCode -> IdentityCodeScreen(
                                        onBack = { currentScreen = Screen.Home.name }
                                    )
                                    Screen.Rules -> RulesScreen(
                                        onBack = { currentScreen = Screen.Settings.name }
                                    )
                                }
                            }
                        }
                    }
                }

                if (showManualDialog) {
                    ManualCodeDialog(
                        onDismiss = { showManualDialog = false },
                        onConfirm = { code, type, source, pickupAddress ->
                            saveManualCode(code, type, source, pickupAddress)
                            showManualDialog = false
                        }
                    )
                }

                availableUpdate?.let { release ->
                    UpdateAvailableDialog(
                        release = release,
                        currentVersion = BuildConfig.VERSION_NAME,
                        onDismiss = { availableUpdate = null },
                        onIgnoreVersion = { ver ->
                            lifecycleScope.launch(Dispatchers.IO) {
                                AppPreferences.setIgnoredUpdateVersion(this@MainActivity, ver)
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_SEND ||
            intent.action == Intent.ACTION_PROCESS_TEXT ||
            intent.action == Intent.ACTION_SEND_MULTIPLE
        ) {
            pendingShareHome = true
        }
        // 处理外部分享/拖放 Intent（App已在运行中时）
        ShareReceiver.handle(this, intent, App.appScope)
        // B3: 消费通知导航 extra（showDuplicate 的 show_dedup）
        consumeNotificationExtras(intent)
    }

    /** B3 + 桌面卡片：读取并消费通知/小组件导航 extra，消费后移除避免旋转/重建重复触发。 */
    private fun consumeNotificationExtras(intent: Intent) {
        if (intent.getBooleanExtra("show_dedup", false)) {
            intent.removeExtra("show_dedup")
            pendingDedup = true
        }
        val widgetCodeId = intent.getLongExtra(PickupWidgetIntents.EXTRA_OPEN_CODE_ID, -1L)
        if (widgetCodeId > 0) {
            intent.removeExtra(PickupWidgetIntents.EXTRA_OPEN_CODE_ID)
            pendingDetailCodeId = widgetCodeId
        }
        if (intent.getBooleanExtra(PickupWidgetIntents.EXTRA_OPEN_MANUAL, false)) {
            intent.removeExtra(PickupWidgetIntents.EXTRA_OPEN_MANUAL)
            pendingManualDialog = true
        }
        if (intent.getBooleanExtra(PickupWidgetIntents.EXTRA_OPEN_IDENTITY, false)) {
            intent.removeExtra(PickupWidgetIntents.EXTRA_OPEN_IDENTITY)
            pendingIdentityCode = true
        }
        if (intent.getBooleanExtra(PickupWidgetIntents.EXTRA_OPEN_HOME, false)) {
            intent.removeExtra(PickupWidgetIntents.EXTRA_OPEN_HOME)
            pendingShareHome = true
        }
    }

    override fun onResume() {
        super.onResume()
        refreshAccessibilityStates()
    }

    /** 刷新无障碍两种状态：设置里是否开启（字符串）+ 本进程服务是否真实连接（connected 标志）。 */
    private fun refreshAccessibilityStates() {
        isAccessibilityEnabled = isAccessibilityServiceEnabled()
        isAccessibilityConnected = isAccessibilityEnabled && PickupCodeAccessibilityService.connected
    }

    @Composable
    private fun DetailScreenWrapper(
        codeId: Long,
        initialItem: CodeHistory?,
        onBack: () -> Unit
    ) {
        val db = remember { AppDatabase.getInstance(this) }
        val itemFlow = remember(codeId) { db.repository.getById(codeId) }
        val item by itemFlow.collectAsState(initial = initialItem)

        item?.let { code ->
            CodeDetailScreen(
                item = code,
                onBack = onBack,
                onUpdateField = { field, value ->
                    lifecycleScope.launch(Dispatchers.IO) {
                        // 定向更新对应列，避免整行 update 用旧快照覆盖快速连改的其它字段（M20）
                        when (field) {
                            EditField.CODE -> {
                                val result = CodeCompletion.changeCode(this@MainActivity, db.repository, codeId, value)
                                if (result == CodeCompletion.EditCodeResult.SAVED) {
                                    PatternLearner.learnFromConfirmedCode(this@MainActivity, value.trim(), code.type)
                                } else {
                                    val message = when (result) {
                                        CodeCompletion.EditCodeResult.INVALID -> "码值格式无效"
                                        CodeCompletion.EditCodeResult.DUPLICATE -> "该码值已有待取记录"
                                        CodeCompletion.EditCodeResult.MISSING -> "记录已不存在"
                                        else -> ""
                                    }
                                    withContext(Dispatchers.Main) {
                                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            EditField.SOURCE -> db.repository.updateSource(codeId, value)
                            EditField.CABINET -> db.repository.updateCabinet(codeId, value)
                            EditField.ADDRESS -> db.repository.updatePickupAddress(codeId, value)
                        }
                    }
                },
                onMarkDone = { id ->
                    lifecycleScope.launch(Dispatchers.IO) {
                        try {
                            val done = com.pickupcode.app.service.CodeCompletion.markDone(
                                this@MainActivity, db.repository, id
                            )
                            if (done != null) withContext(Dispatchers.Main) { onBack() }
                        } catch (e: Exception) {
                            Log.e("MainActivity", "标记已取失败", e)
                        }
                    }
                }
            )
        } ?: Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            Text("加载中...", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    private fun saveManualCode(code: String, type: String, source: String, pickupAddress: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val db = AppDatabase.getInstance(this@MainActivity)
            val codeType = when (type) {
                "pickup_food" -> CodeExtractor.CodeType.pickup_food
                "pickup_parcel" -> CodeExtractor.CodeType.pickup_parcel
                else -> CodeExtractor.CodeType.pickup_food // 手动录入只支持取餐/取件；默认取餐
            }
            val cleanAddress = pickupAddress.trim()
            // 统一走 Repository（saveOrUpdate），与三条识别路径同一去重语义
            val save = db.repository.save(
                CodeHistory(
                    code = code,
                    type = codeType.name,
                    source = source,
                    pickupAddress = cleanAddress,
                    rawTextSnippet = "手动输入"
                )
            )
            if (cleanAddress.isNotBlank()) {
                CommonStationStore.recordCode(this@MainActivity, cleanAddress)
            }
            // 必须传入 historyId，否则通知栏「已取」无法归档（DoneReceiver 要求 historyId > 0）
            // 重复录入走去重提示，与识别路径 notifySaved 语义一致
            if (save.existed) {
                val dupCount = db.repository.countDuplicateGroups()
                com.pickupcode.app.notification.CodeNotificationManager
                    .showDuplicate(this@MainActivity, code, codeType, source, save.id, dupCount)
            } else {
                com.pickupcode.app.notification.CodeNotificationManager
                    .show(this@MainActivity, code, codeType, source, historyId = save.id)
            }
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val target = android.content.ComponentName(this, PickupCodeAccessibilityService::class.java)
        return enabledServices.split(':').any {
            android.content.ComponentName.unflattenFromString(it.trim()) == target
        }
    }

    /** 开屏异步检测更新：延后到首帧之后再发请求，避免冷启动期初始化网络栈抢占资源。 */
    private fun checkUpdateOnLaunch() {
        if (hasCheckedUpdateOnLaunch) return
        hasCheckedUpdateOnLaunch = true
        lifecycleScope.launch(Dispatchers.IO) {
            delay(2500L)
            try {
                val result = UpdateChecker.checkLatest(BuildConfig.VERSION_NAME)
                if (result is UpdateChecker.CheckResult.Available) {
                    val ignored = AppPreferences.getIgnoredUpdateVersion(this@MainActivity)
                    if (ignored != result.release.versionName) {
                        withContext(Dispatchers.Main) {
                            availableUpdate = result.release
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("MainActivity", "开屏检测更新失败", e)
            }
        }
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            // 无障碍列表里有两条：主服务「码上闪记」和「码上闪记（音量键快捷识别）」——
            // 必须开启不带括号的主服务，括号那条只是音量键快捷方式的触发通道
            Toast.makeText(this, "开启列表里不带括号的「码上闪记」；（音量键快捷方式）那条不是主功能", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开无障碍设置", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        @Volatile
        private var hasCheckedUpdateOnLaunch = false
    }
}

// Removed old MainScreen/CodeHistoryCard/TrashScreen composables
// Now in ui/screens/home/ and ui/screens/trash/
