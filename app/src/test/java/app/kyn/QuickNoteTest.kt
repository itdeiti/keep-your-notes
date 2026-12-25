package app.kyn

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickNoteTest {
    private val root: File = Files.createTempDirectory("kyn-quicknote").toFile()

    @Test fun savesToInboxNamedAfterFirstLine() {
        val path = QuickNote.write(root, "\n# Idee: Balkon\nTomaten pflanzen\n")
        assertEquals("inbox/Idee Balkon.md", path)
        val n = Vault.read(root, File(root, path))
        assertEquals("# Idee: Balkon\nTomaten pflanzen\n", n.body)
        assertTrue(n.front.single().startsWith("created: "))
    }

    @Test fun neverOverwritesAnExistingNote() {
        assertEquals("inbox/Idee.md", QuickNote.write(root, "Idee"))
        assertEquals("inbox/Idee 2.md", QuickNote.write(root, "Idee"))
        assertEquals("Idee\n", Vault.read(root, File(root, "inbox/Idee.md")).body)
    }

    @Test fun textWithoutUsableTitleStillGetsAName() {
        val path = QuickNote.write(root, "???")
        assertTrue(path, Regex("""inbox/.+\.md""").matches(path))
        assertTrue(File(root, path).exists())
    }
}
