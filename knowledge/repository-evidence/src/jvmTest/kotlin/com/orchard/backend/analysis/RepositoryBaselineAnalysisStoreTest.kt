package com.orchard.backend.analysis

import com.orchard.backend.ledger.sha256Utf8
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class RepositoryBaselineAnalysisStoreTest {
    @Test
    fun `version one baseline history remains replayable but unpinned`() {
        val state = createTempDirectory("orchard-baseline-v1-")
        val json = Json { encodeDefaults = true }
        val section = RepositoryBaselineSection(
            BASELINE_STAGE_STRUCTURE,
            "Legacy structure summary.",
            listOf("primary", "secondary").map { suffix ->
                RepositoryCapabilityClaim("structure-$suffix", "Legacy $suffix finding.", CLAIM_UNESTABLISHED)
            },
            model = "legacy-model",
            promptHash = "a".repeat(64),
            outputHash = "b".repeat(64),
        )
        val unsigned = LegacyBaseline(
            1,
            1,
            1,
            "c".repeat(40),
            listOf(section),
            complete = false,
            analyzedAt = "2026-01-01T00:00:00Z",
            hash = "",
        )
        val legacy = unsigned.copy(hash = sha256Utf8(json.encodeToString(unsigned)))
        val payload = json.encodeToString(legacy)
        val line = json.encodeToString(LegacyEnvelope(value = legacy, checksum = sha256Utf8(payload))) + "\n"
        Files.writeString(state.resolve("repository-baseline-analyses.jsonl"), line)

        val loaded = FileRepositoryBaselineAnalysisStore(state).load().single()

        assertEquals("", loaded.graphHash)
        assertEquals(0, loaded.graphCoverage.trackedFileCount)
        assertEquals(listOf(section), loaded.sections)
    }

    @Serializable
    private data class LegacyBaseline(
        val analysisId: Long,
        val projectId: Int,
        val genesisRevision: Int,
        val repositoryRevision: String,
        val sections: List<RepositoryBaselineSection>,
        val complete: Boolean,
        val analyzedAt: String,
        val hash: String,
    )

    @Serializable
    private data class LegacyEnvelope(
        val version: Int = 1,
        val value: LegacyBaseline,
        val checksum: String,
    )
}
