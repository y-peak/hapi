package app.hapi.companion.feature.sessions

import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Test

class PeakFolderTest {
    private val path = "/Codex/2026-12-19/new-chat"
    @Test fun sameMac() {
        assertEquals(folderKey("one",path,true),folderKey("two","$path/",true))
        assertEquals("日常对话",macFolderLabels(setOf(path))[path])
    }
    @Test fun separateHostsAndPaths() {
        assertNotEquals(folderKey("one",path,false),folderKey("two",path,false))
        assertNotEquals(folderKey("one",path,true),folderKey("one",path,false))
        assertNotEquals(folderKey("one",path,true),folderKey("two","/repo",true))
    }
    @Test fun distinguishDatesAndNames() {
        val names=macFolderLabels(setOf(path,"/Codex/2026-12-20/new-chat","/one/api","/two/api","/code/hapi"))
        assertEquals(5,names.values.toSet().size)
        assertEquals("hapi",names["/code/hapi"])
        assertEquals("日常对话 · 2026-12-19",names[path])
    }
}
