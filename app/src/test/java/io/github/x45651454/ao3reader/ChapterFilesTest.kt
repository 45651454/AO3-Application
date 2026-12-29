package io.github.x45651454.ao3reader

import io.github.x45651454.ao3reader.data.Chapter
import io.github.x45651454.ao3reader.data.replaceChapterFiles
import io.github.x45651454.ao3reader.data.restoreMetadata
import io.github.x45651454.ao3reader.data.saveMetadata
import io.github.x45651454.ao3reader.data.Tag
import io.github.x45651454.ao3reader.data.WorkDetail
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ChapterFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun metadataPreservesTagOrderLinksAndCategoriesAndExcludesChapterBody() {
        val first = temp.newFile("0.html")
        val detail = WorkDetail(
            101, "标题", "作者", summary = "第一段\n\n第二段 \"🌙\"",
            tags = listOf(Tag("甲/乙", "/tags/A*s*B/works", "relationship"), Tag("甲", "/tags/A", "character")),
            stats = mapOf("language" to "中文", "words" to "12,345"),
            chapters = listOf(Chapter("", "private-body")),
        )
        val base = detail.copy(summary = "", tags = emptyList(), stats = emptyMap())
        assertFalse(restoreMetadata(first, base).hasMetadata)
        saveMetadata(first, detail)
        assertEquals(detail, restoreMetadata(first, base))
        assertFalse(restoreMetadata(first, base.copy(id = 202)).hasMetadata)
        val metadata = File(first.parentFile, "details.json")
        assertFalse(metadata.readText().contains("private-body"))
        metadata.writeText("{broken")
        assertEquals(base.copy(hasMetadata = false), restoreMetadata(first, base))
        saveMetadata(first, base)
        assertEquals(base, restoreMetadata(first, base))
    }

    @Test fun failedPublicationKeepsPreviousDownload() {
        val dir = temp.newFolder()
        val original = File(dir, "0.html").apply { writeText("legacy") }
        assertThrows(IOException::class.java) {
            replaceChapterFiles(dir, listOf(Chapter("", "new"))) { files ->
                assertEquals("new", files.single().readText())
                assertEquals("legacy", original.readText())
                throw IOException("database commit failed")
            }
        }
        assertEquals(listOf(original), dir.listFiles()!!.toList())
        assertEquals("legacy", original.readText())
    }

    @Test fun publishesAllChaptersBeforeRetiringOldFiles() {
        val dir = temp.newFolder()
        val legacy = File(dir, "0.html").apply { writeText("old") }
        var active = emptyList<File>()
        replaceChapterFiles(dir, listOf(Chapter("", "one"), Chapter("", "two"))) {
            assertTrue(legacy.isFile)
            assertEquals(listOf("one", "two"), it.map { file -> file.readText() })
            active = it
        }
        assertFalse(legacy.exists())
        assertEquals("two", active.last().readText())
        val previous = active
        replaceChapterFiles(dir, listOf(Chapter("", "replacement"))) { active = it }
        assertTrue(previous.none { it.exists() })
        assertEquals("replacement", active.single().readText())
    }
}
