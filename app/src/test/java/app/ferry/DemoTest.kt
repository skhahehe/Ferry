package app.ferry

import app.ferry.core.TarExtractor
import app.ferry.core.TarStreamer
import app.ferry.core.WaApp
import app.ferry.settings.Prefs
import app.ferry.transfer.Demo
import app.ferry.transfer.Preflight
import app.ferry.transfer.PreflightResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() { Prefs.init(context); Prefs.saveDemoMode(false) }
    @After fun tearDown() { Prefs.saveDemoMode(false) }

    @Test fun dummyChatsAreExactlyTheSizeAskedForAndSurviveAMove() {
        val bytes = 30L shl 20
        val root = File(Files.createTempDirectory("demo").toFile(), WaApp.DEMO.folderName)
        Demo.fill(root, bytes)
        val files = root.walkTopDown().filter { it.isFile }.toList()
        assertEquals(bytes, files.sumOf { it.length() })
        assertTrue(File(root, "Databases/msgstore.db.crypt15").length() > 0)

        val archive = File.createTempFile("demo", ".tar")
        val manifest = archive.outputStream().use { TarStreamer.stream(WaApp.DEMO, root, it, false) { _, _ -> } }
        val target = Files.createTempDirectory("new").toFile()
        val report = archive.inputStream().use { TarExtractor.extract(WaApp.DEMO, target, it) { _, _ -> } }
        assertTrue(report.ok)
        assertEquals(files.size, report.verifiedFiles)
        assertEquals(manifest.rootHash, report.actualRoot)
    }

    @Test fun demoAndRealChatsNeverMix() {
        assertFalse("a normal phone must refuse dummy data", Preflight.isInstalled(context, WaApp.DEMO))
        Prefs.saveDemoMode(true)
        assertTrue(Preflight.isInstalled(context, WaApp.DEMO))
        assertFalse("a demo phone must refuse real chats", Preflight.isInstalled(context, WaApp.WHATSAPP))
        val refused = PreflightResult(WaApp.WHATSAPP, installed = false, freeBytes = 1L shl 40, neededBytes = 1, hasExistingChats = false)
        assertFalse(refused.ready)
        assertTrue(refused.problem!!.contains("demo mode"))
    }

    @Test fun dummyDataStaysOutOfWhatsAppsFolder() {
        assertTrue(WaApp.DEMO.rootPath.startsWith("/storage/emulated/0/Android/data/app.ferry/"))
    }
}
