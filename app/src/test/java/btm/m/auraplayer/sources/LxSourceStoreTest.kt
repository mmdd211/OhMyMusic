package btm.m.auraplayer.sources

import btm.m.auraplayer.catalog.MusicPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class LxSourceStoreTest {
    @get:Rule val temp = TemporaryFolder(File("build/tmp/lx-source-store-tests").apply { mkdirs() })

    private fun script(version: String, body: String = "void 0"): LxScript = LxScript.read(
        "/**\n * @name Synthetic catalog\n * @author Test\n * @version $version\n */\n$body".toByteArray(),
        "fallback",
    )

    private fun openStore(folder: File): LxSourceStore = LxSourceStore(
        folder,
        readFile = { file -> if (file.isFile) file.readBytes() else null },
        writeFile = { file, bytes ->
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) {
                file.writeBytes(bytes)
                temp.delete()
            }
        },
    )

    @Test fun failedReplacementKeepsPreviousScriptAndReloadsFromDisk() {
        val folder = File(temp.root, "sources")
        val store = openStore(folder)
        val capabilities = LxCapabilities(mapOf(MusicPlatform.NETEASE to setOf(LxQuality.STANDARD)))
        val first = script("1.0")
        val installed = store.install(first, capabilities, "https://example.org/source.js", SourceNetworkPermission())
        store.change(installed.id) { it.copy(enabled = true, independentPlayback = true) }
        val confirmed = store.sources.value.single()

        val invalid = assertThrows(IOException::class.java) {
            openStore(folder).install(LxScript.read("void 0".toByteArray(), "fallback"),
                capabilities, null, SourceNetworkPermission(), confirmed)
        }
        assertTrue(invalid.message.orEmpty().contains("source metadata"))
        assertEquals(confirmed, openStore(folder).sources.value.single())
        assertEquals(first.text, openStore(folder).script(confirmed))

        val duplicate = assertThrows(IOException::class.java) {
            openStore(folder).install(first, capabilities, null, SourceNetworkPermission())
        }
        assertTrue(duplicate.message.orEmpty().contains("already installed"))
        assertEquals(confirmed, openStore(folder).sources.value.single())
    }

    @Test fun changedScriptClearsConfirmationAndKeepsEnabledState() {
        val folder = File(temp.root, "sources")
        val store = openStore(folder)
        val capabilities = LxCapabilities(mapOf(MusicPlatform.NETEASE to setOf(LxQuality.STANDARD)))
        val first = script("1.0")
        val installed = store.install(first, capabilities, null, SourceNetworkPermission())
        store.change(installed.id) { it.copy(enabled = true, independentPlayback = true) }
        val confirmed = store.sources.value.single()

        val changed = script("2.0", "const updated = true;")
        val replaced = store.install(changed, capabilities, null, SourceNetworkPermission(), confirmed)
        assertEquals(confirmed.id, replaced.id)
        assertTrue(replaced.enabled)
        assertFalse(replaced.independentPlayback)
        assertEquals(changed.text, store.script(replaced))
        assertEquals(changed.sha256, store.sources.value.single().sha256)

        store.change(replaced.id) { it.copy(independentPlayback = true) }
        val reconfirmed = store.sources.value.single()
        val sameScript = store.install(changed, capabilities, null, SourceNetworkPermission(), reconfirmed)
        assertTrue(sameScript.independentPlayback)
        assertEquals(changed.text, store.script(sameScript))
    }
}
