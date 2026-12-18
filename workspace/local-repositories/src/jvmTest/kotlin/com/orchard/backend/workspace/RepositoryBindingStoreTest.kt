package com.orchard.backend.workspace

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RepositoryBindingStoreTest {
    @Test
    fun `only the clean worktree for the exact command and revision is reusable after restart`() {
        val root = createTempDirectory("orchard-bound-checkout-")
        try {
            val source = Files.createDirectory(root.resolve("source"))
            fun git(vararg args: String) {
                val process = ProcessBuilder("git", "-C", source.toString(), *args).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().use { it.readText() }
                assertEquals(0, process.waitFor(), output)
            }
            git("init", "--initial-branch=main")
            git("-c", "user.name=Orchard Test", "-c", "user.email=orchard@example.test",
                "commit", "--allow-empty", "-m", "base")
            val state = root.resolve("state")
            val store = FileRepositoryBindingStore(state)
            store.bind(1, source.toString())
            val base = assertNotNull(store.resolveHead(1))
            val checkout = store.reserveGreenfieldBuildWorkspace(1, 7, base)
            val recovered = FileRepositoryBindingStore(state)
            assertEquals(checkout.path, recovered.verifiedGreenfieldBuildWorkspace(7, base.commitHash))
            assertNull(recovered.verifiedGreenfieldBuildWorkspace(8, base.commitHash))
            assertNull(recovered.verifiedGreenfieldBuildWorkspace(7, "0".repeat(40)))
            Files.writeString(Path.of(checkout.path, "untracked"), "changed")
            assertNull(recovered.verifiedGreenfieldBuildWorkspace(7, base.commitHash))
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
