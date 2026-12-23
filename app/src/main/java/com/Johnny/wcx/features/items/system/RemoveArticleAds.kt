package com.Johnny.wcx.features.items.system

import com.Johnny.wcx.dexkit.abc.IResolveDex
import com.Johnny.wcx.dexkit.dsl.dexMethod
import com.Johnny.wcx.features.api.net.WePacketManager
import com.Johnny.wcx.features.api.net.WeProtoData
import com.Johnny.wcx.features.api.net.abc.IWePacketInterceptor
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.utils.TargetProcesses
import com.Johnny.wcx.utils.WeLogger
import org.json.JSONArray
import org.json.JSONObject

@Feature(name = "去除文章广告", categories = ["公众号"], description = "数据层：过滤文章接口中的广告数据；关闭后新请求不再过滤，已有页面需重新打开")
object RemoveArticleAds : SwitchFeature(), IWePacketInterceptor, IResolveDex {

    override val underArticleAdMaster: Boolean = true

    // Keep a lightweight listener registered in the host; every response reads the current
    // saved choice, so toggling from a different process cannot leave filtering enabled.
    override val keepControllerEnabled: Boolean = true

    private const val TAG = "RemoveArticleAds"

    override val shouldLoadInCurrentProcess: Boolean
        get() = TargetProcesses.isInMain || TargetProcesses.currentType == TargetProcesses.PROC_TOOLS

    private val transferResult by dexMethod(allowFailure = true) {
        matcher {
            usingEqStrings("MicroMsg.BaseTransferRequest")
            paramTypes("com.tencent.mm.plugin.brandservice.api.TransferResultInfo")
            returnType("void")
        }
    }

    private val transferLogged = java.util.concurrent.atomic.AtomicBoolean()
    private val articleUrl = Regex("""https?://mp\.weixin\.qq\.com/(?:s(?:/[A-Za-z0-9_-]+)?/?|mp/appmsg/show)(?:[?#].*)?""")

    override fun onEnable() {
        if (TargetProcesses.isInMain) WePacketManager.addInterceptor(this)
        if (transferResult.isPlaceholder) return
        transferResult.hookBefore {
            if (!isMasterGroupEnabled) return@hookBefore
            val callback = thisObject ?: return@hookBefore
            val result = args.firstOrNull() ?: return@hookBefore
            runCatching { filterArticleTransfer(callback, result) }
                .onFailure { WeLogger.w(TAG, "article transfer skipped: " + it.javaClass.simpleName) }
        }
    }

    // 8.0.81 的 BaseTransferRequest 同时服务其他网页。先确认 h5Url，再处理响应 JSON。
    private fun filterArticleTransfer(callback: Any, result: Any) {
        val request = callback.javaClass.declaredFields.singleOrNull {
            it.type.name == "com.tencent.mm.plugin.brandservice.api.TransferRequestInfo"
        }?.apply { isAccessible = true }?.get(callback) ?: return
        val url = request.javaClass.getField("e").get(request) as? String ?: return
        if (!articleUrl.matches(url)) return

        val payload = result.javaClass.getField("f").get(result) ?: return
        val jsonField = payload.javaClass.getField("f")
        val raw = jsonField.get(payload) as? String ?: return
        if (!raw.contains("\"ad_slot_data\"") && !raw.contains("\"advertisement_info\"")) return
        val cleaned = cleanAdJson(raw, requireSlots = true) ?: return
        jsonField.set(payload, cleaned)
        if (transferLogged.compareAndSet(false, true)) {
            WeLogger.i(TAG, "已过滤文章网页回调中的广告数据")
        }
    }

    override fun onDisable() {
        WePacketManager.removeInterceptor(this)
    }

    override fun onResponse(uri: String, cgiId: Int, respBytes: ByteArray): ByteArray? {
        if (!isMasterGroupEnabled) return null
        if (cgiId != 21909) return null

        try {
            val data = WeProtoData.fromBytes(respBytes)
            val json = data.toJsonObject()

            // WeProtoData 将重复字段表示为数组，保持每个字段原有的顺序和类型。
            val groups = json.optJSONArray("2") ?: JSONArray().put(json.optJSONObject("2") ?: return null)
            var modified = false
            for (i in 0 until groups.length()) {
                val group = groups.optJSONObject(i) ?: continue
                val entries = group.optJSONArray("3")
                if (entries == null) {
                    val cleaned = cleanAdJson(group.opt("3")) ?: continue
                    group.put("3", cleaned)
                    modified = true
                } else {
                    for (j in 0 until entries.length()) {
                        val cleaned = cleanAdJson(entries.opt(j)) ?: continue
                        entries.put(j, cleaned)
                        modified = true
                    }
                }
            }
            if (modified) {
                data.applyViewJson(json, true)
                WeLogger.d(TAG, "cleared article ads")
                return data.toPacketBytes()
            }

        } catch (e: Exception) {
            WeLogger.e(TAG, "onResponse failed", e)
        }

        return null
    }

    private fun cleanAdJson(value: Any?, requireSlots: Boolean = false): String? {
        if (value !is String || !value.trimStart().startsWith("{")) return null
        val adJson = runCatching { JSONObject(value) }.getOrNull() ?: return null
        var modified = false
        if (requireSlots && !adJson.has("ad_slot_data") && !adJson.has("advertisement_info")) return null
        // 清空广告数组
        if (adJson.has("ad_slot_data")) {
            adJson.put("ad_slot_data", JSONArray())
            modified = true
        }

        if (adJson.has("advertisement_info")) {
            adJson.put("advertisement_info", JSONArray())
            modified = true
        }

        // 广告数量设置为0
        if (adJson.has("advertisement_num")) {
            adJson.put("advertisement_num", 0)
            modified = true
        }

        // 清空广告曝光相关
        if (adJson.has("no_ad_indicator_info")) {
            adJson.put("no_ad_indicator_info", JSONArray())
            modified = true
        }

        // 清空广告响应
        if (adJson.has("check_ad_resp")) {
            adJson.put("check_ad_resp", JSONObject().apply {
                put("aid", "0")
                put("del_aid", JSONArray())
                put("offline_aid", JSONArray())
                put("online_aid", JSONArray())
            })
            modified = true
        }

        return if (modified) adJson.toString() else null
    }
}
