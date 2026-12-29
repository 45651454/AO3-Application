package io.github.x45651454.ao3reader.data

import kotlinx.serialization.json.*
import java.io.File
import java.io.IOException

// 和首章放在同一版本目录，避免 SQLite 单行大小限制。旧版平铺的章节也适用。
internal fun saveMetadata(firstChapter: File, work: WorkDetail) {
    if (!work.hasMetadata) return
    val data = buildJsonObject {
        put("id", work.id)
        put("summary", work.summary)
        putJsonArray("tags") {
            for (tag in work.tags) addJsonObject {
                put("name", tag.name)
                put("href", tag.href)
                put("category", tag.category)
            }
        }
        putJsonObject("stats") {
            for ((key, value) in work.stats) put(key, value)
        }
    }
    val dir = requireNotNull(firstChapter.parentFile)
    val temp = File.createTempFile("details", ".tmp", dir)
    try {
        temp.writeText(data.toString())
        val target = File(dir, "details.json")
        // Android 可直接替换，部分文件系统不允许覆盖已损坏的旧文件。
        if (!temp.renameTo(target) && !(target.isFile && target.delete() && temp.renameTo(target))) {
            throw IOException("保存作品详情失败")
        }
    } finally {
        temp.delete()
    }
}

internal fun restoreMetadata(firstChapter: File, work: WorkDetail): WorkDetail {
    val file = File(firstChapter.parentFile, "details.json")
    return try {
        val data = Json.parseToJsonElement(file.readText()).jsonObject
        require(data.getValue("id").jsonPrimitive.long == work.id)
        work.copy(
            summary = data.getValue("summary").jsonPrimitive.content,
            tags = data.getValue("tags").jsonArray.map { item ->
                val tag = item.jsonObject
                Tag(
                    tag.getValue("name").jsonPrimitive.content,
                    tag.getValue("href").jsonPrimitive.content,
                    tag.getValue("category").jsonPrimitive.content,
                )
            },
            stats = data.getValue("stats").jsonObject.mapValues { it.value.jsonPrimitive.content },
            hasMetadata = true,
        )
    } catch (_: Exception) {
        // 详情缺失或损坏时仍能打开本地正文，下次联网再补齐。
        work.copy(hasMetadata = false)
    }
}
