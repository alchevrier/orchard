package com.orchard.backend.ledger

import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RecoverableJsonlTest {
    @Test
    fun `interior corruption never truncates subsequent authority`() {
        val path = createTempDirectory().resolve("events.jsonl")
        val original = "1\ninvalid\n\n3\n"
        Files.writeString(path, original)
        assertFailsWith<IllegalStateException> {
            loadRecoverableJsonl(path, "events") { line, _ -> line.toInt() }
        }
        assertEquals(original, Files.readString(path))
    }

    @Test
    fun `invalid tail is quarantined and replay retains original record numbers`() {
        val directory = createTempDirectory()
        val path = directory.resolve("events.jsonl")
        Files.writeString(path, "4\n\n8\npartial\n")
        fun replay() = loadRecoverableJsonl(path, "events") { line, index -> index to line.toInt() }
        assertEquals(listOf(1 to 4, 2 to 8), replay())
        assertEquals("4\n\n8\n", Files.readString(path))
        assertEquals(listOf(1 to 4, 2 to 8), replay())
        val tail = Files.newDirectoryStream(directory, "events.corrupt-*.jsonl").use { it.single() }
        assertEquals("partial\n", Files.readString(tail))
    }
}
