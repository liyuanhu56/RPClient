package me.kafuuneko.rpclient.libs.preset

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/** 预设条目快照与 JSON 的互转；解析失败按空列表处理，不让旧数据阻断页面。 */
object StPresetEntryCodec {
    private val mGson = Gson()

    private val mListType = object : TypeToken<List<StPresetEntry>>() {}.type

    /** 序列化条目列表；空列表写成空串，与数据库默认值保持一致。 */
    fun toJson(entries: List<StPresetEntry>): String =
        if (entries.isEmpty()) "" else mGson.toJson(entries)

    /** 反序列化条目列表；字段缺失或类型不符的条目按解析结果容忍。 */
    fun fromJson(json: String): List<StPresetEntry> {
        if (json.isBlank()) return emptyList()
        return runCatching { mGson.fromJson<List<StPresetEntry>>(json, mListType).orEmpty() }
            .getOrDefault(emptyList())
    }
}
