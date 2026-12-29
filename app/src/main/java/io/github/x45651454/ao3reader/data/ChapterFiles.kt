package io.github.x45651454.ao3reader.data

import java.io.File
import java.io.IOException
import java.util.UUID

/** Called under the download lock. Only published chapter paths are visible to readers. */
internal fun replaceChapterFiles(dir: File, chapters: List<Chapter>, publish: (List<File>) -> Unit) {
    require(chapters.isNotEmpty()) { "作品没有可下载的章节" }
    val version = File(dir, UUID.randomUUID().toString())
    if (!version.mkdirs()) throw IOException("无法创建章节目录")
    try {
        val files = chapters.mapIndexed { index, chapter ->
            File(version, "$index.html").apply { writeText(chapter.html) }
        }
        publish(files)
    } catch (failure: Throwable) {
        version.deleteRecursively()
        throw failure
    }

    // This also collects legacy flat files and unfinished generations from a previous process.
    dir.listFiles()?.filter { it != version }?.forEach { it.deleteRecursively() }
}
