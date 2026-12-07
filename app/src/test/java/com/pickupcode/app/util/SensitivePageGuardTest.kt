package com.pickupcode.app.util

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * 身份码 / 出库码页面拦截（隐私红线）。
 * 这条判断决定"会不会把取件凭证截图并入库"，必须锁住语义。
 */
class SensitivePageGuardTest {

    @Test
    @DisplayName("身份码/出库码页面：识别为敏感（不读不截不入库）")
    fun detectsIdentityPages() {
        assertTrue(SensitivePageGuard.isIdentityCodePage("我的身份码"))
        assertTrue(SensitivePageGuard.isIdentityCodePage("菜鸟出库码"))
        assertTrue(SensitivePageGuard.isIdentityCodePage("请向驿站出示身份条形码"))
        assertTrue(SensitivePageGuard.isIdentityCodePage("身份码 7-1-2233 请勿外传"))
        // 真正的身份码页即使底部带有「如何查看身份码」帮助文案，仍必须拦截
        assertTrue(SensitivePageGuard.isIdentityCodePage("我的身份码 每分钟自动刷新 常见问题：如何查看身份码"))
        // 本应用自己的「身份码」入口说明页仍保持拦截
        assertTrue(SensitivePageGuard.isIdentityCodePage("身份码 淘宝身份码 菜鸟出库码 拼多多身份码 请勿截图外传"))
    }

    @Test
    @DisplayName("普通取件页仅含「查看身份码」等跳转入口按钮时不得误拦")
    fun doesNotBlockEntryLinkOnPickupListPage() {
        // 拼多多「取快递」页真机案例：顶部横幅带「查看身份码」链接，下方是正常取件码
        val pddPage = "取快递 今日有 1 个快递待取 查看身份码 支持退换货 极兔速递 科技学院洗浴中心楼后背靠背 电话 取件码 81-3-1029 极兔速递 JT5554697180099 查看全部快递"
        assertFalse(SensitivePageGuard.isIdentityCodePage(pddPage))
        // OCR 拆出空格或带修饰词的入口按钮
        assertFalse(SensitivePageGuard.isIdentityCodePage("今日有 2 个快递待取 查看 身份码 取件码 3-1-2045"))
        assertFalse(SensitivePageGuard.isIdentityCodePage("点击查看我的身份码 取件码 3-1-2045"))
        assertFalse(SensitivePageGuard.isIdentityCodePage("打开出库码 取件码 3-1-2045"))
        assertFalse(SensitivePageGuard.isIdentityCodePage("获取取件身份码 取件码 3-1-2045"))
    }

    @Test
    @DisplayName("普通取件码/取餐码文本不得被误拦（不能把主功能砍掉）")
    fun doesNotBlockNormalPickupText() {
        assertFalse(SensitivePageGuard.isIdentityCodePage("【菜鸟驿站】您的取件码 3-7-4162 已到"))
        assertFalse(SensitivePageGuard.isIdentityCodePage("您的取餐码 A-3-315 请取餐"))
        assertFalse(SensitivePageGuard.isIdentityCodePage("包裹已放入快递柜，凭取件码 8-1-2233 取件"))
        assertFalse(SensitivePageGuard.isIdentityCodePage("验证码 618008，请勿告知他人"))
    }

    @Test
    @DisplayName("空文本安全")
    fun blankIsSafe() {
        assertFalse(SensitivePageGuard.isIdentityCodePage(""))
        assertFalse(SensitivePageGuard.isIdentityCodePage("   "))
    }
}
