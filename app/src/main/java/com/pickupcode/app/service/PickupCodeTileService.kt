package com.pickupcode.app.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import java.util.concurrent.RejectedExecutionException

/**
 * 快捷设置磁贴：点击 → 触发截图识别。
 *
 * 触发链路（与双音量键完全同路径）：置 [PickupCodeAccessibilityService.triggerRequested] 标记，
 * 常驻无障碍服务的心跳（3 秒）/ 系统事件 / 服务重连消费标记后执行截图 OCR。
 *
 * 修复要点（v1.0.8 起「点击磁贴但没有识别」的根因之一）：
 * 旧版只查 Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES 字符串。Xiaomi/HyperOS 杀进程、
 * 省电冻结后常常「设置里仍显示开启、服务实际未连接」——标记无处消费，点击静默失效。
 * 因此：
 *  - [onClick] 分三支：真连接 → 置标记并 Toast 确认；假连接 → 明示并引导重开；未开启 → 引导设置。
 *  - [onStartListening] 磁贴灰态以「真实连接」为准，不再"看起来开着其实没反应"。
 */
class PickupCodeTileService : TileService() {

    // 回主线程更新磁贴用（updateTile 必须在主线程）
    private val mainHandler = Handler(Looper.getMainLooper())

    // 磁贴状态检查用单线程执行器（复用，替代每次 onStartListening new 裸 Thread；daemon 不阻止进程退出）
    private val stateExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "tile-state").apply { isDaemon = true }
    }

    override fun onClick() {
        super.onClick()
        val enabledInSettings = isEnabledInSettings()
        // 用同进程的 connected 标志判断真实连接（vivo 等 ROM 上
        // AccessibilityManager.getEnabledAccessibilityServiceList 对已绑定服务会假阴性，误判"未开启"）
        val reallyConnected = PickupCodeAccessibilityService.connected
        when {
            // ① 服务真实连接：武装触发标记，由常驻服务在「控制面板收起后」自动截图识别；
            //    Toast 即时指引，避免"点了没反应"和"截到控制面板"两类困惑
            enabledInSettings && reallyConnected -> {
                PickupCodeAccessibilityService.armManual(fromPanel = true)
                Log.d(TAG_TILE, "触发标记已设置（服务已连接，等待面板收起扫描）")
                toast("已就绪：滑出控制面板，停留在取件码界面后自动识别", long = true)
            }
            // ② 设置里开着但服务实际没连上（国内 ROM 杀进程后常见，或冷启动 binding 尚未建立）：
            //    延迟复查 1.5s——binding 建立好了就直接触发；仍没连上才明示并引导重开
            enabledInSettings && !reallyConnected -> {
                Log.w(TAG_TILE, "无障碍服务设置开启但未连接，延迟复查 1.5s")
                runOnStateExecutor {
                    var reconnected = false
                    for (i in 0 until 3) {
                        try { Thread.sleep(500) } catch (_: InterruptedException) { break }
                        if (PickupCodeAccessibilityService.connected) {
                            reconnected = true
                            break
                        }
                    }
                    mainHandler.post {
                        if (reconnected) {
                            PickupCodeAccessibilityService.armManual(fromPanel = true)
                            Log.d(TAG_TILE, "延迟复查后服务已连接，触发标记已设置")
                            toast("已就绪：滑出控制面板，停留在取件码界面后自动识别", long = true)
                        } else {
                            Log.w(TAG_TILE, "服务仍未连接，跳转设置引导重开")
                            toast("无障碍服务未在运行，请重新开启", long = true)
                            startAccessibilitySettings()
                        }
                    }
                }
            }
            // ③ 未开启：引导设置（M4）
            else -> {
                Log.d(TAG_TILE, "无障碍服务未开启，跳转设置")
                startAccessibilitySettings()
            }
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun startAccessibilitySettings() {
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            Log.e(TAG_TILE, "打开无障碍设置失败: ${e.message}")
        }
    }

    /** 设置字符串检查：仅判断「开关状态」，不能代表服务真实连接。 */
    private fun isEnabledInSettings(): Boolean {
        val enabledServices = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val target = ComponentName(this, PickupCodeAccessibilityService::class.java)
        return enabledServices.split(':').any {
            ComponentName.unflattenFromString(it.trim()) == target
        }
    }

    private fun runOnStateExecutor(task: () -> Unit) {
        if (stateExecutor.isShutdown) return
        try {
            stateExecutor.execute(task)
        } catch (_: RejectedExecutionException) {
            // 服务销毁竞态下静默丢弃
        }
    }

    private var listenGeneration = 0

    override fun onStartListening() {
        super.onStartListening()
        val gen = ++listenGeneration
        for (delayMs in longArrayOf(0L, 1500L, 3000L)) {
            mainHandler.postDelayed({
                if (gen != listenGeneration) return@postDelayed
                runOnStateExecutor {
                    val ok = isEnabledInSettings() && PickupCodeAccessibilityService.connected
                    mainHandler.post {
                        if (gen != listenGeneration) return@post
                        qsTile?.apply {
                            val target = if (ok) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                            if (state != target) {
                                state = target
                                updateTile()
                            }
                        }
                    }
                }
            }, delayMs)
        }
    }

    override fun onStopListening() {
        ++listenGeneration
        mainHandler.removeCallbacksAndMessages(null)
        super.onStopListening()
    }

    private fun toast(msg: String, long: Boolean = false) {
        try {
            val duration = if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
            Toast.makeText(applicationContext, msg, duration).show()
        } catch (e: Exception) {
            Log.w(TAG_TILE, "Toast 失败: ${e.message}")
        }
    }

    override fun onDestroy() {
        ++listenGeneration
        mainHandler.removeCallbacksAndMessages(null)
        stateExecutor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val TAG_TILE = "PickupCodeTile"
    }
}