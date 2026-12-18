package com.pickupcode.app

/** Experimental cache. Count a string only once per input, never learn from corrections. */
class StationEvidence {
    private val counts = mutableMapOf<String,Int>()
    private val shop = Regex("专卖店|旗舰店|专营店|商品详情")
    private val landmark = Regex("路|街|卫生所|诊所|医院|宿舍|中心|校区|巷|小区|广场|公寓")
    private val precision = Regex("对面|旁边|路口|门口|楼后|[0-9]+号柜|[东南西北]段店")
    private val critical = Regex("[A-Za-z0-9]+|[东南西北左右前后一二三四五六七八九十]|号柜|楼|栋")
    private val noise = Regex("电话|联系|投诉|收货|收件|待取|取件|订单|展开|[0-9]{6,}")
    private val fixes = mapOf("交又口" to "交叉口", "宿含楼" to "宿舍楼",
        "洗洛中心" to "洗浴中心", "选浴中心" to "洗浴中心",
        "杜区卫生所" to "社区卫生所", "菜乌驿站" to "菜鸟驿站",
        "免喜生活" to "兔喜生活", "申逼快递" to "申通快递")

    fun normalize(value:String):String {
        if (shop.containsMatchIn(value)) return ""
        return fixes.entries.fold(value) { text,(bad,good) -> text.replace(bad,good) }
    }

    private fun reliable(s:String) = s.length in 7..40 &&
        landmark.containsMatchIn(s) && precision.containsMatchIn(s) &&
        !noise.containsMatchIn(s) && !shop.containsMatchIn(s)

    fun observeFrame(values:List<String>) {
        values.distinct().filter(::reliable).forEach { counts[it]=(counts[it] ?: 0)+1 }
    }

    // Restricted edit distance: at most one insertion, deletion or substitution.
    private fun close(a:String,b:String):Boolean {
        if (kotlin.math.abs(a.length-b.length)>1) return false
        if (critical.findAll(a).map { it.value }.toList()!=critical.findAll(b).map { it.value }.toList()) return false
        val i=a.commonPrefixWith(b).length
        if (i==minOf(a.length,b.length)) return true
        return a.drop(i+if(a.length>=b.length) 1 else 0)==b.drop(i+if(b.length>=a.length) 1 else 0)
    }

    fun restore(value:String):String {
        if (value.length !in 7..40 || noise.containsMatchIn(value)) return value
        return counts.filter { (s,n) -> n>=2 && close(s,value) }.keys.singleOrNull() ?: value
    }

    fun shouldRetry(markers:Int, parcels:Int, missing:Boolean) =
        markers > parcels || (parcels > 0 && missing)

    fun allowExtras(low:Set<String>, hd:Set<String>, markers:Int) =
        hd.containsAll(low) && hd.size in (low.size+1)..markers

    fun fill(current:String, alternative:String):String =
        if (current.isBlank() && reliable(alternative)) alternative else current
}
