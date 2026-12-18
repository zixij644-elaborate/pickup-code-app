package com.pickupcode.app

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock.elapsedRealtimeNanos
import android.widget.TextView
import com.pickupcode.app.extractor.*
import com.pickupcode.app.ocr.OCREngine
import com.pickupcode.app.util.ImageUtils
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class Batch : Activity() {
    private val stations = StationEvidence()
    private val job = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    override fun onDestroy() {
        job.cancel()
        super.onDestroy()
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val label = TextView(this).apply { textSize = 20f; keepScreenOn = true }
        setContentView(label)
        job.launch {
            val output = File(filesDir, "out")
            output.writeText("")
            for (id in 1..57) {
                withContext(Dispatchers.Main) { label.text = "离线地址实验  $id / 57" }
                val input = File(filesDir, "$id.img")
                val row = try { evaluate(input) } catch (e: Exception) {
                    JSONObject().put("error",e.javaClass.simpleName)
                }
                output.appendText(row.put("id",id).toString()+"\n")
                input.delete()
            }
            File(filesDir,"done").writeText("ok")
            withContext(Dispatchers.Main) { label.text = "实验完成" }
        }
    }
    private suspend fun evaluate(file: File): JSONObject {
        val start = elapsedRealtimeNanos()
        val bmp = checkNotNull(ImageUtils.decodeSampledBitmap(this,Uri.fromFile(file)))
        val t0 = elapsedRealtimeNanos()
        val lines = OCREngine.recognize(bmp)
        val t1 = elapsedRealtimeNanos()
        val coupon = CouponDetector.detect(bmp).any {
            val raw = it.rawValue?.trim()
            !raw.isNullOrBlank() && CodeValidator.isValidCouponPayload(raw)
        }
        val height = bmp.height
        bmp.recycle()
        val low = predict(lines,coupon)
        val baseEnd = elapsedRealtimeNanos()
        rank(low,lines)
        val evidence = mutableListOf<String>()
        for (i in 0 until low.length()) {
            val row = low.getJSONObject(i)
            val normalized = stations.normalize(row.getString("rank"))
            row.put("normalized", normalized).put("history", stations.restore(normalized))
            if (row.getString("type") == "pickup_parcel") evidence.add(normalized)
        }

        val rankEnd = elapsedRealtimeNanos()
        val anchors = lines.filter { Regex("取件|取货|待取|代收点|凭.{1,14}到").containsMatchIn(it.text) }
            .mapNotNull { it.boundingBox }
        val markers = lines.count { "取件码" in it.text || "取件出示" in it.text }
        val retry = !coupon && stations.shouldRetry(markers,parcelCount(low),evidence.any { it.isBlank() })
        val fused = JSONArray(low.toString())
        var added = 0
        var filled = 0
        if (retry) {
            val original = checkNotNull(android.graphics.BitmapFactory.decodeFile(file.path))
            val scale = original.height.toDouble()/height
            val padding = (original.width*0.48).toInt()
            val top = maxOf(0, ((anchors.minOfOrNull { it.top } ?: 0)*scale).toInt()-padding)
            val bottom = minOf(original.height, ((anchors.maxOfOrNull { it.bottom } ?: height)*scale).toInt()+padding)
            val crop = android.graphics.Bitmap.createBitmap(original,0,top,original.width,bottom-top)
            val hd = try { OCREngine.recognize(crop) } finally {
                if(crop !== original) crop.recycle()
                original.recycle()
            }
            val candidates = predict(hd,false)
            rank(candidates,hd)
            val first = parcelMap(fused)
            val second = parcelMap(candidates)
            for ((code, row) in first) {
                val candidate = second[code] ?: continue
                val originalAddress = row.getString("history")
                val result = stations.fill(originalAddress,stations.normalize(candidate.getString("rank")))
                if (result != originalAddress) {
                    row.put("history",result)
                    filled++
                }
            }
            if (stations.allowExtras(first.keys,second.keys,markers)) {
                for ((code,row) in second) {
                    if (code in first || row.getDouble("confidence") < 0.75) continue
                    val address = stations.fill("",stations.normalize(row.getString("rank")))
                    if (address.isBlank()) continue
                    fused.put(row.put("history",address))
                    added++
                }
            }
        }
        stations.observeFrame(evidence)
        val fusionEnd = elapsedRealtimeNanos()
        val repaired = JSONArray()
        val normalizedLines = lines.map { it.copy(text=stations.normalize(it.text)) }
        val codes = parcelMap(fused).keys.toList()
        for (i in 0 until fused.length()) {
            val row = fused.getJSONObject(i)
            val code = row.getString("code")
            val address = row.getString("history")
            if (row.getString("type")=="pickup_parcel" && CardRepair.isVerification(lines,code,row.optString("window"))) continue
            val updated = if (fused.length()==1 && codes.size==1 && markers<=1)
                CardRepair.repair(normalizedLines,address,stations.normalize(row.optString("window"))) else address
            repaired.put(JSONObject(row.toString()).put("repair",updated))
        }
        val end = elapsedRealtimeNanos()
        return JSONObject().put("ocr",(t1-t0)/1e6).put("ms",(baseEnd-start)/1e6)
            .put("rankMs",(rankEnd-baseEnd)/1e6).put("hdMs",(fusionEnd-rankEnd)/1e6)
            .put("repairMs",(end-fusionEnd)/1e6).put("repaired",repaired)
            .put("retry",retry).put("used",added+filled>0).put("fused",fused)
            .put("added",added).put("filled",filled)
            .put("lines",lines.size).put("coupon",coupon).put("pred",low)
    }

    private fun parcelMap(rows:JSONArray) = (0 until rows.length()).map { rows.getJSONObject(it) }
        .filter { it.getString("type")=="pickup_parcel" }
        .associateBy { it.getString("code").uppercase() }

    private fun parcelCount(rows:JSONArray) = (0 until rows.length()).count {
        rows.getJSONObject(it).getString("type")=="pickup_parcel"
    }

    private fun rank(rows:JSONArray, lines:List<OCREngine.TextLine>) {
        val codes=(0 until rows.length()).map { rows.getJSONObject(it).getString("code") }
        codes.forEachIndexed { i,code ->
            val row=rows.getJSONObject(i)
            val card=if(codes.size==1) lines else AddressExtractor.cardLinesForCode(lines,code,codes)
            row.put("rank",AddressRanker.choose(card,code,row.getString("on")))
        }
    }

    private fun predict(lines:List<OCREngine.TextLine>,coupon:Boolean):JSONArray {
        val text = lines.joinToString(" ") { it.text }
        val full = AddressExtractor.extractAddressFromStores(this,lines,text)
        val results = if(coupon) emptyList() else CodeExtractor.extract(lines,context=this,source="share")
            .filter { it.confidence >= 0.5f }
        val ordered = OCREngine.sortReadingOrder(lines)
        val codes = results.map { it.code }
        val unique = results.distinctBy { it.code.uppercase() to it.type }
        val multi = unique.size > 1
        val rows = JSONArray()
        for (r in unique) {
            val local = AddressExtractor.extractAddressForCode(ordered,r.code,codes)
            val on = AddressExtractor.resolveAddress(ordered,text,local,full,multi)
            rows.put(JSONObject().put("code",r.code).put("type",r.type.name)
                .put("confidence",r.confidence).put("window",local)
                .put("on",on).put("off",full).put("relaxed",local.ifBlank { full }))
        }
        return rows
    }
}
