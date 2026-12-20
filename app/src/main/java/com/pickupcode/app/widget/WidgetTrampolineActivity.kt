package com.pickupcode.app.widget

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import com.pickupcode.app.App
import com.pickupcode.app.MainActivity
import com.pickupcode.app.data.AppDatabase
import com.pickupcode.app.service.CodeCompletion
import com.pickupcode.app.util.IdentityCodeLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 桌面卡片点击动作的无感中转 Activity：
 * - ListView 单模板同时承载「跳转详情」与「一键已取」两类 fillInIntent；
 * - 三家身份码（淘宝 / 菜鸟 / 拼多多）需从前台 Activity 发起跨应用跳转，
 *   以兼容 Android 14+ BAL 限制及国内 ROM 的跨应用跳转确认弹窗。
 */
class WidgetTrampolineActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        finish()
        disableTransition()
    }

    private fun handleIntent(intent: Intent?) {
        val action = intent?.getStringExtra(PickupWidgetIntents.EXTRA_TRAMPOLINE_ACTION) ?: return
        when (action) {
            PickupWidgetIntents.ACTION_OPEN_DETAIL -> {
                val codeId = intent.getLongExtra(PickupWidgetIntents.EXTRA_CODE_ID, -1L)
                val target = Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    if (codeId > 0) {
                        putExtra(PickupWidgetIntents.EXTRA_OPEN_CODE_ID, codeId)
                    } else {
                        putExtra(PickupWidgetIntents.EXTRA_OPEN_HOME, true)
                    }
                }
                startActivity(target)
            }

            PickupWidgetIntents.ACTION_MARK_DONE -> {
                val codeId = intent.getLongExtra(PickupWidgetIntents.EXTRA_CODE_ID, -1L)
                if (codeId > 0) {
                    val appCtx = applicationContext
                    App.appScope.launch(Dispatchers.IO) {
                        try {
                            val repo = AppDatabase.getInstance(appCtx).repository
                            CodeCompletion.markDone(appCtx, repo, codeId)
                        } catch (e: Exception) {
                            Log.e(TAG, "桌面卡片标记已取失败", e)
                            withContext(Dispatchers.Main) {
                                Toast.makeText(appCtx, "标记已取失败", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }

            PickupWidgetIntents.ACTION_OPEN_IDENTITY_PLATFORM -> {
                val platform = intent.getStringExtra(PickupWidgetIntents.EXTRA_IDENTITY_PLATFORM)
                val result = when (platform) {
                    PickupWidgetIntents.PLATFORM_TAOBAO -> IdentityCodeLauncher.openTaobao(this)
                    PickupWidgetIntents.PLATFORM_CAINIAO -> IdentityCodeLauncher.openCainiao(this)
                    PickupWidgetIntents.PLATFORM_PINDUODUO -> IdentityCodeLauncher.openPinduoduo(this)
                    else -> null
                }
                if (result != null) {
                    IdentityCodeLauncher.resultMessage(result)?.let { msg ->
                        Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun disableTransition() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        private const val TAG = "WidgetTrampoline"
    }
}
