package com.orchard.backend.attention

import com.orchard.backend.agent.CodingContextFile
import com.orchard.backend.agent.CodingRepositoryContext
import com.orchard.backend.analysis.AnalysisExecutionProvenance
import com.orchard.backend.analysis.ExecutableWorkPackage
import com.orchard.backend.analysis.ExecutionPlanOperation
import com.orchard.backend.analysis.ExecutionPlanScopeCoverage
import com.orchard.backend.analysis.PLAN_OPERATION_MODIFY
import com.orchard.backend.analysis.RepositoryAnalysisPlanContent
import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.analysis.RepositoryIntelligenceCoverage
import com.orchard.backend.analysis.RepositoryIntelligenceEdge
import com.orchard.backend.analysis.RepositoryIntelligenceGraph
import com.orchard.backend.analysis.RepositoryIntelligenceNode
import com.orchard.backend.analysis.RepositoryRelationship
import com.orchard.backend.analysis.deriveRepositoryRelationships
import com.orchard.backend.reasoning.RelationshipReview
import com.orchard.backend.reasoning.RelationshipStep
import com.orchard.backend.reasoning.relationshipStep
import com.orchard.backend.analysis.WorkPackageCheck
import com.orchard.backend.analysis.WorkPackageDesignAuthority
import com.orchard.backend.analysis.WorkPackageEvidenceAuthority
import com.orchard.backend.analysis.WorkPackageEvidenceCitation
import com.orchard.backend.analysis.WorkPackageIntentAuthority
import com.orchard.backend.analysis.WorkPackageOperation
import com.orchard.backend.analysis.WorkPackageOperationAuthority
import com.orchard.backend.analysis.WorkPackageOwnershipBoundary
import com.orchard.backend.analysis.WorkPackageSource
import com.orchard.backend.workspace.ExperienceContract
import com.orchard.backend.workspace.ArchitectureComponent
import com.orchard.backend.workspace.GENESIS_READY
import com.orchard.backend.workspace.ProjectGenesisRevision
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AttentionFrameTest {
    @Test
    fun `runtime controls bind to the same artifact instance policy and relevant environment`() {
        val binding = RuntimeBinding("b".repeat(40), "a".repeat(64), "instance-1", "c".repeat(64))
        val outcome = compileOutcomeAttention("d".repeat(64), binding.revision, listOf("Record result"),
            setOf("src/answer.flux"), null, null)
        val obligations = outcome.runtimeIndexes.map { outcome.open[it] }
        val access = obligations.first()
        val environments = obligations.associateWith { "e".repeat(64) }
        val receipts = obligations.flatMapIndexed { index, obligation ->
            RuntimeControl.entries.map { control ->
                RuntimeObservation(binding, obligation, environments.getValue(obligation), control,
                    com.orchard.backend.workspace.stagedPlanHash("$index:$control"), true)
            }
        }
        fun evaluate(observed: List<RuntimeObservation>, target: RuntimeBinding = binding,
                     scope: Map<OutcomeHypothesis, String> = environments) =
            compileRuntimeAttention(binding.revision, obligations, target, scope, observed)
        val complete = evaluate(receipts)
        assertEquals(AttentionDecision.RETAIN, complete.evaluation.decision)
        assertTrue(complete.outstanding.isEmpty())
        for (stale in listOf(binding.copy(revision = "0".repeat(40)), binding.copy(artifactHash = "0".repeat(64)),
            binding.copy(instance = "replacement"), binding.copy(policyHash = "0".repeat(64)))) {
            assertEquals(obligations, evaluate(receipts, stale).outstanding)
        }
        for (control in RuntimeControl.entries) {
            val missing = receipts.filterNot { it.obligation == access && it.control == control }
            assertEquals(listOf(access), evaluate(missing).outstanding)
        }
        val drift = evaluate(receipts, scope = environments + (access to "0".repeat(64)))
        assertEquals(listOf(access), drift.outstanding)
        assertEquals(listOf(1), drift.evaluation.transitionFrom(complete.evaluation).changedOrders)
        val first = receipts.first()
        assertEquals(AttentionDecision.OWNER_REVIEW, evaluate(receipts.drop(1) + first.copy(conforms = false)).evaluation.decision)
        assertEquals(AttentionDecision.INVESTIGATE, evaluate(receipts + first.copy(conforms = false)).evaluation.decision)
        assertEquals(obligations, evaluate(receipts.map { it.copy(evidenceHash = first.evidenceHash) }).outstanding)
        assertEquals(null, outcome.assignment(coding = true))
        assertEquals(null, outcome.copy(open = obligations, runtimeIndexes = obligations.indices.toList()).assignment(coding = false))
    }

    @Test
    fun `outcome reasoning infers shared obligations without source links or extra edit authority`() {
        val owner = ArchitectureComponent("writer", "Writer", "Record the result",
            dependsOn = listOf("archive"), requirementIds = listOf("durability"), repositoryPaths = listOf("src"))
        val archive = ArchitectureComponent("archive", "Archive", "Keep protected records")
        val reader = ArchitectureComponent("reader", "Reader", "Recover the result after restart",
            requirementIds = listOf("durability"), repositoryPaths = listOf("elsewhere"))
        val unrelated = ArchitectureComponent("other", "Other", "Display status",
            repositoryPaths = listOf("sr"))
        val purpose = projectPurpose("a".repeat(64)).copy(components = listOf(owner, reader, archive, unrelated),
            experience = ExperienceContract(audience = "local operators"))
        val frame = compileCodingAttentionFrame("CODING", 9, plan(), workPackage(), scopeKinds(), purpose)
        assertTrue(verifyCodingAttentionFrame(frame, plan(), workPackage(), purpose).adequate)
        val outcome = requireNotNull(frame.outcome)
        assertEquals("local operators", outcome.audience)
        val implicit = outcome.open.single { "durability" in it.subject }
        assertTrue("writer" in implicit.subject && "reader" in implicit.subject && "restart" in implicit.prediction)
        assertTrue(implicit.support != implicit.refutation)
        val crossing = outcome.open.filter { it.subject == "writer -> archive" }
        val runtime = outcome.runtimeIndexes.map { outcome.open[it] }
        assertEquals(listOf(crossing.first()), runtime.filter { it.subject == "writer -> archive" })
        assertTrue(crossing.any { "protected records" in it.prediction && "denied" in it.support })
        assertTrue(crossing.any { "archive is omitted" in it.support && "independently" in it.refutation })
        assertTrue(outcome.open.none { "other" in it.subject || "API returns" in it.prediction })
        assertTrue(outcome.open.any { "denied access" in it.support })
        assertTrue(outcome.open.any { "without it" in it.refutation })
        assertTrue(outcome.open.any { it.prediction == "The function returns 42." })
        assertEquals(listOf("src/Main.kt"), frame.ownershipPaths)
        val stripped = frame.copy(outcome = outcome.copy(open = listOf(implicit))).let { it.copy(hash = attentionFrameHash(it)) }
        assertFalse(verifyCodingAttentionFrame(stripped, plan(), workPackage(), purpose).adequate)
    }

    @Test
    fun `matching the package is not enough when the package itself requests surplus authority`() {
        val original = workPackage()
        for (ownership in listOf(
            original.ownership.copy(allowedActions = original.ownership.allowedActions + "DELETE_FILE"),
            original.ownership.copy(paths = original.ownership.paths + "src/Api.kt"),
            original.ownership.copy(createPaths = original.ownership.paths),
        )) {
            val excessive = original.copy(ownership = ownership)
            val frame = compileCodingAttentionFrame("CODING", 9, plan(), excessive, scopeKinds())
            val blocker = requireNotNull(frame.outcome?.authorityBlocker)
            assertTrue(blocker in verifyCodingAttentionFrame(frame, plan(), excessive).diagnostics)
        }
        val conflicting = original.copy(evidence = WorkPackageEvidenceAuthority(
            original.evidence.citations.map { it.copy(compliantReadOnly = true) }))
        val blocked = compileCodingAttentionFrame("CODING", 9, plan(), conflicting, scopeKinds())
        assertTrue(verifyCodingAttentionFrame(blocked, plan(), conflicting).diagnostics.any { "read-only" in it })
    }

    @Test
    fun `unfamiliar sources derive scoped questions and only changed pairs reopen`() {
        val source = CodingContextFile("src/Answer.flux", """link "rules/Output.orbit" and 'rules/Format.nova' and "private/Other.txt" """)
        val output = CodingContextFile("rules/Output.orbit", "value : 42")
        val format = CodingContextFile("rules/Format.nova", "emit : text")
        val context = CodingRepositoryContext(listOf(source, output, format, CodingContextFile("private/Other.txt", "ignored")), 0)
        val base = analysisFrame()
        val frame = base.copy(correlations = listOf(
            base.correlations.first().copy(coordinatePaths = listOf(source.path), evidencePaths = listOf(source.path)),
            base.correlations.last().copy(coordinatePaths = listOf(output.path, format.path), evidencePaths = listOf(output.path, format.path)),
        ))
        val evidence = frame.correlations.associate { it.scope.id to it.evidencePaths }
        val references = deriveRepositoryRelationships(frame.repositoryRevision, evidence, context, setOf(source.path))
        assertEquals(listOf(format.path, output.path), references.map { it.target })
        fun evaluate(pinned: CodingRepositoryContext, revision: String = frame.repositoryRevision) =
            RelationshipReview(compileRelationshipAttention(frame.copy(repositoryRevision = revision), references, context, pinned), references)
        val partial = evaluate(CodingRepositoryContext(listOf(source, format), 1))
        assertEquals(null, partial.assignment)
        assertEquals("${source.path} mentions ${output.path}", partial.evaluation.nextObjective()?.requirement?.claim?.capability)
        val complete = evaluate(context)
        assertEquals(null, complete.missingEvidence)
        assertEquals(AttentionCondition.APPLICABLE, complete.evaluation.nextObjective()?.requirement?.claim?.condition)
        assertEquals(references, complete.assignment?.observations)
        assertFalse(requireNotNull(complete.assignment).retainedBy(context.copy(files = listOf(source.copy(content = "excerpt"), output, format))))
        assertEquals(listOf(2, 4), complete.evaluation.transitionFrom(partial.evaluation).changedOrders)
        assertTrue(evaluate(context, "b".repeat(40)).evaluation.transitionFrom(complete.evaluation).changedOrders.isEmpty())
        val changed = CodingRepositoryContext(listOf(source, format, CodingContextFile(output.path, "value : 43")), 0)
        assertEquals(listOf(2, 4), evaluate(changed, "c".repeat(40)).evaluation.transitionFrom(complete.evaluation).changedOrders)
        assertEquals(null, evaluate(context.copy(files = context.files + output)).assignment)
        assertEquals(null, evaluate(changed.copy(files = listOf(source, format, output.copy(content = "wrong")))).assignment)
        assertTrue(deriveRepositoryRelationships(frame.repositoryRevision, evidence, context.copy(files = listOf(source.copy(content = "no links"), output, format)),
            setOf(source.path)).isEmpty())
    }

    @Test
    fun `relationship reasoning reuses only complete pinned pairs and asks for scope before reading beyond limits`() {
        val frame = analysisFrame()
        val source = CodingContextFile("src/Main.kt", """read("docs/Contract.md")""")
        val target = CodingContextFile("docs/Contract.md", "Keep the result stable")
        val relationships = listOf(RepositoryRelationship("scope-1", source.path, target.path))
        val paths = setOf(source.path, target.path)
        fun decide(revision: String?, file: CodingContextFile = target, limit: Int = 2) =
            relationshipStep(frame, relationships, CodingRepositoryContext(listOf(source, file), 0), revision, paths, limit)

        val inspect = RelationshipStep.Inspect(frame.repositoryRevision, paths.toList())
        assertEquals(inspect, decide(null))
        assertEquals(inspect, decide("b".repeat(40)))
        assertEquals(inspect, decide(frame.repositoryRevision, target.copy(content = "excerpt")))
        assertTrue(decide(frame.repositoryRevision, limit = 1) is RelationshipStep.Clarify)
        val reuse = decide(frame.repositoryRevision)
        assertTrue(reuse is RelationshipReview)
        assertEquals(relationships, reuse.assignment?.observations)
        assertEquals(AttentionCondition.APPLICABLE, reuse.evaluation.nextObjective()?.requirement?.claim?.condition)
    }

    @Test
    fun `a novel incoming graph relationship raises an impact question without widening scope`() {
        val origin = CodingContextFile("docs/Contract.md", "External packaging contract")
        val target = CodingContextFile("src/Main.kt", "fun value() = 42")
        val context = CodingRepositoryContext(listOf(origin, target), 0)
        val frame = bindRepositoryAnalysisAttentionContext(analysisFrame(), emptyMap(), setOf(origin.path, target.path))
        val nodes = context.files.map { RepositoryIntelligenceNode(it.path, "artifact", it.path, it.path, it.contentHash) }
        val edge = RepositoryIntelligenceEdge("link", "ENCAPSULATES", origin.path, target.path, origin.path, "Observed packaging")
        val graph = RepositoryIntelligenceGraph(1, 1, frame.repositoryRevision, 1, "authority", nodes, listOf(edge),
            RepositoryIntelligenceCoverage(2, 2, 2, 0, 2, 1), hash = "graph")
        fun derive(input: RepositoryIntelligenceGraph) =
            deriveRepositoryRelationships(frame.repositoryRevision, frame.correlations.associate { it.scope.id to it.evidencePaths },
                context, setOf(target.path), input)
        val relationships = derive(graph)
        val assignment = requireNotNull(RelationshipReview(compileRelationshipAttention(frame, relationships, context, context), relationships).assignment)
        assertEquals(RepositoryRelationship("scope-1", origin.path, target.path, "ENCAPSULATES"), assignment.observations.single())
        assertEquals(setOf(target.path), compileAnalysisOutputDomain(frame, context).sourcePaths)
        assertTrue(derive(graph.copy(repositoryRevision = "stale")).isEmpty())
        assertTrue(derive(graph.copy(nodes = listOf(nodes.first().copy(contentHash = "old"), nodes.last()))).isEmpty())
    }

    @Test
    fun `new evidence invalidates only dependent attention and cannot silently rewrite admitted scope`() {
        val original = plan()
        val plan = original.copy(content = original.content.copy(operations = original.content.operations +
            ExecutionPlanOperation(3, PLAN_OPERATION_MODIFY, "src/Docs.kt", instruction = "Document usage.",
                acceptanceCriteria = listOf("Example is present."))))
        val claim = AttentionClaim("isolated service", AttentionCondition.NECESSARY, "verification", "isolation-v1", "local")
        val graph = plan.attentionGraph(listOf(AttentionRequirement(1, claim, false, listOf(0))))
        val first = AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.RESEARCH, "guide-1", CapabilityDecision.SUPPORTED))
        val before = graph.evaluate(listOf(first))
        val frame = compileCodingAttentionFrame("CODING", 9, plan, workPackage(), scopeKinds(), evaluation = before)
        assertTrue(verifyCodingAttentionFrame(frame, plan, workPackage(), evaluation = before).adequate)
        val orders = listOf(1, 2, 3)
        assertTrue(graph.evaluate(listOf(first, first)).changesSince(before.project(orders), orders).isEmpty())
        val observation = AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.LOCAL, "experiment-1", CapabilityDecision.CONTRADICTED))
        val after = graph.evaluate(listOf(observation))
        val change = graph.transition(listOf(first), listOf(observation))
        assertEquals(com.orchard.backend.workspace.stagedPlanHash(
            kotlinx.serialization.json.Json.encodeToString(before.project(orders))), change.beforeHash)
        assertEquals(listOf(1, 2), change.changedOrders)
        assertTrue(change.beforeHash != change.afterHash)
        assertEquals(DependencyAction.SIMPLIFY, change.objective?.action)
        val replay = graph.transition(listOf(observation), listOf(observation, observation))
        assertTrue(replay.changedOrders.isEmpty())
        assertEquals(change.afterHash, replay.afterHash)
        val objective = requireNotNull(after.nextObjective())
        assertEquals(1, objective.requirement.order)
        assertEquals(listOf(1, 2), objective.suspendedOrders)
        assertEquals(listOf("experiment-1"), objective.evidenceReferences)
        assertEquals(listOf(1, 2), after.changesSince(before.project(orders), orders))
        assertEquals(listOf(1, 2), after.project(listOf(2)).map { it.order })
        assertEquals(AttentionDecision.REPLAN, after.project(listOf(2)).last().decision)
        assertEquals(before.project(listOf(3)), after.project(listOf(3)))
        assertEquals(AttentionDecision.INVESTIGATE, graph.evaluate(listOf(first, observation)).project(listOf(1)).single().decision)
        val stale = verifyCodingAttentionFrame(frame, plan, workPackage(), evaluation = after)
        assertFalse(stale.adequate)
        val refreshed = compileCodingAttentionFrame("CODING", 9, plan, workPackage(), scopeKinds(), evaluation = after)
        assertFalse(verifyCodingAttentionFrame(refreshed, plan, workPackage(), evaluation = after).adequate)
        assertEquals(frame.objective, refreshed.objective)
        assertEquals(frame.checks, refreshed.checks)
        assertEquals(frame.ownershipPaths, refreshed.ownershipPaths)
        assertTrue(frame.hash != refreshed.hash)
        val repaired = graph.evaluate(listOf(AttentionEvidence(claim,
            AttentionFact(AttentionEvidenceKind.VERIFIED_DISCOVERY, "experiment-2", CapabilityDecision.SUPPORTED))))
        assertFalse(verifyCodingAttentionFrame(frame, plan, workPackage(), evaluation = repaired).adequate)
        val admitted = compileCodingAttentionFrame("CODING", 9, plan, workPackage(), scopeKinds(), evaluation = repaired)
        assertTrue(verifyCodingAttentionFrame(admitted, plan, workPackage(), evaluation = repaired).adequate)
        assertEquals(null, repaired.nextObjective())
    }

    @Test
    fun `mandatory conflicts require owner review and stale evidence is not a contradiction`() {
        val claim = AttentionClaim("isolated service", AttentionCondition.APPLICABLE, "verification", "probe-v1", "local")
        val graph = plan().attentionGraph(listOf(AttentionRequirement(1, claim, true, listOf(0))))
        val unavailable = AttentionFact(AttentionEvidenceKind.LOCAL, "measurement", CapabilityDecision.CONTRADICTED)
        fun decision(observed: AttentionClaim) =
            graph.evaluate(listOf(AttentionEvidence(observed, unavailable))).project(listOf(2)).last().decision
        assertEquals(AttentionDecision.OWNER_REVIEW, decision(claim))
        assertEquals(AttentionDecision.INVESTIGATE, decision(claim.copy(environment = "shared")))
        assertEquals(AttentionDecision.INVESTIGATE, decision(claim.copy(method = "probe-v2")))
        assertEquals(AttentionDecision.INVESTIGATE, decision(claim.copy(condition = AttentionCondition.AVAILABLE)))
    }

    @Test
    fun `quality dimensions and failed compilation reports are independent and reproducible without inference`() {
        val context = com.orchard.backend.agent.CodingRepositoryContext(listOf(com.orchard.backend.agent.CodingContextFile("src/Main.kt", "fun answer() = 42\n")), 0)
        val frame = bindRepositoryAnalysisAttentionContext(analysisFrame(), emptyMap(), setOf("src/Main.kt"))
        val serialized = kotlinx.serialization.json.Json.parseToJsonElement(kotlinx.serialization.json.Json.encodeToString(AnalysisAttentionFrame.serializer(), frame)) as kotlinx.serialization.json.JsonObject
        val binding = com.orchard.backend.vector.ModelBindingProfile("test", "test", "gpt-oss:120b", 10000, emptySet(), mapOf("protocol" to "OPENAI_COMPATIBLE"))
        val input = com.orchard.backend.vector.accountModelInput("hello world", binding)
        val report = compileContextQualityReport(serialized, context, setOf("src/Main.kt", "src/Missing.kt"), input, 1000)
        assertEquals(ContextQualityStatus.PASS, report.validity)
        assertEquals(ContextQualityStatus.PASS, report.relevance)
        assertEquals(ContextQualityStatus.FAIL, report.adequacy)
        assertEquals(ContextQualityStatus.UNKNOWN, report.capacity)
        assertEquals(ContextQualityStatus.NOT_ATTEMPTED, report.downstream)
        assertEquals(listOf("src/Missing.kt"), report.missingPaths)
        assertEquals(listOf("docs/Contract.md"), report.deferredPaths)
        assertEquals(listOf("scope-1"), report.evidence.single().supportedScopes)
        assertEquals(context.files.single().contentHash, report.evidence.single().sourceHash)
        assertEquals(contextQualityReportHash(report), contextQualityReportHash(compileContextQualityReport(serialized, context, setOf("src/Main.kt", "src/Missing.kt"), input, 1000)))
        val overBudget = compileContextQualityReport(serialized, context, setOf("src/Main.kt"), com.orchard.backend.vector.accountModelInput("hello world", binding.copy(configuration = emptyMap())), 1)
        assertEquals(ContextQualityStatus.PASS, overBudget.adequacy)
        assertEquals(ContextQualityStatus.FAIL, overBudget.capacity)
        val decoded = kotlinx.serialization.json.Json.decodeFromString(ContextQualityReport.serializer(), kotlinx.serialization.json.Json.encodeToString(ContextQualityReport.serializer(), report))
        assertEquals(report, decoded)
    }

    @Test
    fun `canonical model references preserve pinned authority and reject missing or ambiguous identities`() {
        val context = com.orchard.backend.agent.CodingRepositoryContext(listOf(
            com.orchard.backend.agent.CodingContextFile("src/Main.kt", "fun answer() = 42\n"),
            com.orchard.backend.agent.CodingContextFile("docs/Contract.md", "The answer is forty two.\n"),
        ), 0)
        val frame = bindRepositoryAnalysisAttentionContext(analysisFrame(), emptyMap(), context.files.map { it.path }.toSet())
        val serialized = kotlinx.serialization.json.Json.parseToJsonElement(kotlinx.serialization.json.Json.encodeToString(AnalysisAttentionFrame.serializer(), frame)) as kotlinx.serialization.json.JsonObject
        val projection = canonicalAttentionProjection(serialized, context)
        assertEquals(serialized, resolveCanonicalAttention(projection, context))
        assertEquals(1, projection.hashes.values.count { it == "1".repeat(64) })
        assertFalse(projection.frame.toString().contains("src/Main.kt"))
        assertFalse(projection.frame.toString().contains("docs/Contract.md"))
        assertTrue(runCatching { resolveCanonicalAttention(projection.copy(sources = emptyMap()), context) }.isFailure)
        assertTrue(runCatching { canonicalAttentionProjection(serialized, context.copy(files = context.files + context.files.first())) }.isFailure)
        assertTrue(runCatching { resolveCanonicalAttention(projection.copy(authorities = emptyMap()), context) }.isFailure)
    }

    @Test
    fun `large admitted analysis scope retains every coordinate through bounded serialized evidence`() {
        val paths = (1..100).map { "src/Owner$it.kt" }
        val definition = com.orchard.backend.workspace.WorkDefinitionManifest(
            definitionId = 8, revision = 1, workItemId = 9, createdAt = "2026-10-04T00:00:00Z",
            systemWorkflow = com.orchard.backend.workspace.DefaultSystemWorkflow.resolve(com.orchard.backend.workspace.ENTITY_TASK),
            definition = com.orchard.backend.workspace.WorkDefinitionSubmission(
                requestedOutcome = "Preserve every admitted scope.", currentBehavior = "Old behavior.", requiredBehavior = "New behavior.",
                scope = paths.map { "Modify `$it` behavior." }, nonGoals = emptyList(), constraints = emptyList(), acceptanceCriteria = emptyList(),
                repositoryCoordinates = paths.mapIndexed { index, path -> com.orchard.backend.workspace.RepositoryCoordinate("coordinate-$index", path, listOf(index)) },
            ),
            assessment = com.orchard.backend.workspace.DefinitionAssessment("READY", emptyList()), hash = "1".repeat(64),
        )
        val frame = compileRepositoryAnalysisAttentionFrame("repository-analysis", "a".repeat(40), definition, paths.indices.toSet())
        val bound = bindRepositoryAnalysisAttentionContext(frame, emptyMap(), paths.take(24).toSet())
        val serialized = kotlinx.serialization.json.Json.encodeToString(AnalysisAttentionFrame.serializer(), bound)
        val restored = kotlinx.serialization.json.Json.decodeFromString(AnalysisAttentionFrame.serializer(), serialized)

        assertEquals(100, restored.correlations.size)
        assertEquals(frame.correlations.map { it.scope }, restored.correlations.map { it.scope })
        assertEquals(paths, restored.correlations.flatMap { it.coordinatePaths })
        assertEquals(paths.take(24), restored.correlations.flatMap { it.evidencePaths })
        assertEquals(paths.drop(24), restored.correlations.flatMap { it.deferredPaths })
        assertEquals(76, restored.correlations.count { it.unresolved })
        assertEquals(listOf("READ_SOURCE", "PROPOSE_ANALYSIS"), restored.allowedActions)
        assertEquals(analysisAttentionFrameHash(restored), restored.hash)
        assertTrue(requireNotNull(analysisAttentionCandidateDiagnostic(restored, emptyList(), listOf(paths.last()))).contains("deferred or absent"))
    }

    @Test
    fun `compiler preserves bidirectional task code correlation and explicit deferred work`() {
        val plan = plan()
        val workPackage = workPackage()

        val frame = compileCodingAttentionFrame("DELIVER_CHANGE:CODING_PATCH", 9, plan, workPackage, scopeKinds())

        assertEquals(listOf(1), frame.slice.activeOperationOrders)
        assertEquals(listOf(2), frame.slice.deferredOperationOrders)
        assertFalse(frame.slice.completesObjective)
        assertEquals(listOf(1), frame.correlations.map { it.operationOrder }.distinct())
        assertEquals(listOf("src/Main.kt"), frame.correlations.flatMap { it.ownerPaths }.distinct())
        assertEquals(listOf("Return forty two."), frame.correlations.map { it.requirement.text })
        assertEquals(frame.hash, compileCodingAttentionFrame("DELIVER_CHANGE:CODING_PATCH", 9, plan, workPackage, scopeKinds()).hash)
        assertTrue(verifyCodingAttentionFrame(frame, plan, workPackage).adequate)
        assertTrue(codingAttentionContextQuery(frame).contains("Return 42."))
        assertFalse(codingAttentionContextQuery(frame).contains("Expose the answer through the API."))
    }

    @Test
    fun `verifier rejects rehashed changes to the active operation instruction`() {
        val plan = plan()
        val workPackage = workPackage()
        val valid = compileCodingAttentionFrame("DELIVER_CHANGE:CODING_PATCH", 9, plan, workPackage, scopeKinds())
        val changed = valid.copy(correlations = valid.correlations.map {
            it.copy(expectedBehavior = listOf("Redesign the entire module."))
        }).let { it.copy(hash = attentionFrameHash(it)) }

        assertTrue(verifyCodingAttentionFrame(changed, plan, workPackage).diagnostics.contains("Correlation 1 changes admitted behavior."))
    }

    @Test
    fun `verifier rejects orphan operations and omitted invariants`() {
        val plan = plan()
        val workPackage = workPackage()
        val valid = compileCodingAttentionFrame("DELIVER_CHANGE:CODING_PATCH", 9, plan, workPackage, scopeKinds())
        val invalid = valid.copy(correlations = emptyList(), invariants = emptyList(), hash = "")
            .let { it.copy(hash = attentionFrameHash(it)) }

        val report = verifyCodingAttentionFrame(invalid, plan, workPackage)

        assertFalse(report.adequate)
        assertTrue(report.diagnostics.contains("Active operations lack task correlation: 1."))
        assertTrue(report.diagnostics.contains("Attention frame changes mandatory governing authority."))
    }

    @Test
    fun `verifier rejects rehashed authority widening`() {
        val plan = plan()
        val workPackage = workPackage()
        val valid = compileCodingAttentionFrame("DELIVER_CHANGE:CODING_PATCH", 9, plan, workPackage, scopeKinds())
        val widened = valid.copy(
            ownershipPaths = valid.ownershipPaths + "src/Unrelated.kt",
            allowedActions = valid.allowedActions + "DELETE_FILE",
            hash = "",
        ).let { it.copy(hash = attentionFrameHash(it)) }

        assertEquals(
            listOf("Attention frame changes executable ownership or action authority."),
            verifyCodingAttentionFrame(widened, plan, workPackage).diagnostics,
        )
    }

    @Test
    fun `compiler represents transversal operational and security owners without losing reverse traceability`() {
        val plan = plan().let { original ->
            original.copy(content = original.content.copy(
                scopeCoverage = listOf(
                    ExecutionPlanScopeCoverage("Migrate persisted records and deployment recovery.", listOf("src/Main.kt", "src/Api.kt"), listOf(1, 2)),
                    ExecutionPlanScopeCoverage("Preserve ACL enforcement and denied-access auditing.", listOf("src/Main.kt", "src/Api.kt"), listOf(1, 2)),
                ),
            ))
        }
        val packageAuthority = workPackage().let { original ->
            original.copy(
                ownership = original.ownership.copy(
                    paths = listOf("src/Main.kt", "src/Api.kt"),
                    likelyImplementationPaths = listOf("src/Main.kt", "src/Api.kt"),
                    requiredImplementationPaths = listOf("src/Main.kt", "src/Api.kt"),
                ),
                operations = WorkPackageOperationAuthority(listOf(
                    original.operations.operations.single(),
                    WorkPackageOperation(2, PLAN_OPERATION_MODIFY, "src/Api.kt", "answerApi", "Expose the migrated answer securely.", listOf("Authorized access returns 42 and denied access is audited.")),
                )),
            )
        }

        val frame = compileCodingAttentionFrame(
            "DELIVER_CHANGE:CODING_PATCH",
            9,
            plan,
            packageAuthority,
            mapOf(0 to AttentionScopeKind.OPERATIONAL, 1 to AttentionScopeKind.SECURITY),
        )

        assertTrue(frame.slice.completesObjective)
        assertEquals(setOf(AttentionScopeKind.OPERATIONAL, AttentionScopeKind.SECURITY), frame.correlations.map { it.scopeKind }.toSet())
        assertEquals(setOf(1, 2), frame.correlations.mapNotNull { it.operationOrder }.toSet())
        assertEquals(setOf("src/Main.kt", "src/Api.kt"), frame.correlations.flatMap { it.ownerPaths }.toSet())
        assertTrue(verifyCodingAttentionFrame(frame, plan, packageAuthority).adequate)
    }

    @Test
    fun `compiler keeps compliant evidence visible without granting an operation`() {
        val plan = plan().let { original ->
            original.copy(content = original.content.copy(scopeCoverage = original.content.scopeCoverage +
                ExecutionPlanScopeCoverage("Document the unchanged compatibility contract.", listOf("docs/Contract.md"), compliantEvidencePaths = listOf("docs/Contract.md"))))
        }
        val packageAuthority = workPackage().let { original ->
            original.copy(evidence = WorkPackageEvidenceAuthority(original.evidence.citations +
                WorkPackageEvidenceCitation("docs/Contract.md", null, "The contract already documents compatibility.", "5".repeat(64), true)))
        }

        val frame = compileCodingAttentionFrame(
            "DELIVER_CHANGE:CODING_PATCH",
            9,
            plan,
            packageAuthority,
            scopeKinds() + (2 to AttentionScopeKind.DOCUMENTATION),
        )

        val evidenceOnly = frame.correlations.single { it.disposition == ATTENTION_DISPOSITION_EVIDENCE_ONLY }
        val identities = mapOf("docs/Contract.md" to "100644 blob ${"a".repeat(40)}")
        fun observe(files: Map<String, String>) = ProtectedFiles(plan.baseRevision, packageAuthority.repositoryRevision,
            identities.keys, identities, files)
        fun compile(proof: ProtectedFiles) = compileCodingAttentionFrame(
            "DELIVER_CHANGE:CODING_PATCH", 9, plan, packageAuthority,
            scopeKinds() + (2 to AttentionScopeKind.DOCUMENTATION), protection = proof)
        val proof = observe(identities)
        val verified = compile(proof)
        val before = requireNotNull(frame.outcome).open
        assertTrue(before.any { it.subject == "read-only evidence" })
        assertEquals(before.filterNot { it.subject == "read-only evidence" }, requireNotNull(verified.outcome).open)
        assertTrue(verifyCodingAttentionFrame(verified, plan, packageAuthority, protection = proof).adequate)
        assertFalse(verifyCodingAttentionFrame(verified, plan, packageAuthority).adequate)
        assertFalse(verifyCodingAttentionFrame(verified, plan, packageAuthority, protection = proof,
            observedRevision = "b".repeat(40)).adequate)
        for (invalid in listOf(observe(emptyMap()), observe(identities.mapValues { "100755 blob ${"a".repeat(40)}" }))) {
            val blocked = compile(invalid)
            assertFalse(verifyCodingAttentionFrame(blocked, plan, packageAuthority, protection = invalid).adequate)
            assertEquals(null, requireNotNull(blocked.outcome).assignment(coding = false))
        }
        assertEquals(null, evidenceOnly.operationOrder)
        assertEquals(listOf("docs/Contract.md"), evidenceOnly.ownerPaths)
        assertTrue(verifyCodingAttentionFrame(frame, plan, packageAuthority).adequate)
        assertEquals(listOf("src/Main.kt", "docs/Contract.md"), codingAttentionContextPaths(frame, plan))
        assertEquals(listOf("src/Main.kt"), frame.ownershipPaths)
        assertEquals(null, codingAttentionContextDiagnostic(frame, plan, setOf("src/Main.kt", "docs/Contract.md")))
        assertEquals(
            "Coding context omits Attention evidence: docs/Contract.md.",
            codingAttentionContextDiagnostic(frame, plan, setOf("src/Main.kt")),
        )
        assertEquals(
            "Proposed paths do not reverse-trace to the admitted objective: docs/Contract.md.",
            attentionOperationDiagnostic(frame, listOf(
                AttentionProposedOperation("REPLACE_LITERAL", "src/Main.kt"),
                AttentionProposedOperation("REWRITE_FILE", "docs/Contract.md"),
            )),
        )
    }

    @Test
    fun `actionable path guard rejects drift and incomplete forward coverage`() {
        val plan = plan()
        val workPackage = workPackage()
        val frame = compileCodingAttentionFrame("DELIVER_CHANGE:CODING_PATCH", 9, plan, workPackage, scopeKinds())

        assertEquals(null, attentionOperationDiagnostic(frame, listOf(AttentionProposedOperation("REPLACE_LITERAL", "src/Main.kt"))))
        assertEquals(
            "Proposed paths do not reverse-trace to the admitted objective: src/Unrelated.kt.",
            attentionOperationDiagnostic(frame, listOf(
                AttentionProposedOperation("REWRITE_FILE", "src/Main.kt"),
                AttentionProposedOperation("REWRITE_FILE", "src/Unrelated.kt"),
            )),
        )
        assertEquals(
            "Proposed operations omit actionable task-code correlations: src/Main.kt.",
            attentionOperationDiagnostic(frame, emptyList()),
        )
        assertEquals(
            "Proposed action DELETE_FILE on src/Main.kt does not reverse-trace to the admitted operation.",
            attentionOperationDiagnostic(frame, listOf(AttentionProposedOperation("DELETE_FILE", "src/Main.kt"))),
        )
    }

    @Test
    fun `scope classifier preserves security and operational impact`() {
        assertEquals(AttentionScopeKind.SECURITY, attentionScopeKind("Preserve ACL enforcement and authorization denial."))
        assertEquals(AttentionScopeKind.OPERATIONAL, attentionScopeKind("Provide deployment rollback and recovery metrics."))
        assertEquals(AttentionScopeKind.MIGRATION, attentionScopeKind("Maintain backward compatibility during migration."))
    }

    @Test
    fun `coding attention pins admitted project purpose`() {
        val plan = plan()
        val workPackage = workPackage()
        val purpose = projectPurpose("5".repeat(64))
        val frame = compileCodingAttentionFrame(
            "DELIVER_CHANGE:CODING_PATCH",
            9,
            plan,
            workPackage,
            scopeKinds(),
            purpose,
        )

        assertEquals("PROJECT_PURPOSE", frame.projectPurpose?.kind)
        assertEquals(purpose.hash, frame.projectPurpose?.sourceHash)
        assertTrue(verifyCodingAttentionFrame(frame, plan, workPackage, purpose).adequate)
        assertFalse(verifyCodingAttentionFrame(frame, plan, workPackage, projectPurpose("6".repeat(64))).adequate)
    }

    @Test
    fun `coding context includes prerequisite owners without selecting unrelated deferred work`() {
        val plan = plan()
        val original = workPackage()
        val packageAuthority = original.copy(
            ownership = original.ownership.copy(paths = listOf("src/Api.kt")),
            operations = WorkPackageOperationAuthority(listOf(
                WorkPackageOperation(2, PLAN_OPERATION_MODIFY, "src/Api.kt", "answerApi", "Expose the answer.", listOf("The API returns 42.")),
            )),
            evidence = WorkPackageEvidenceAuthority(emptyList()),
        )
        val frame = compileCodingAttentionFrame("DELIVER_CHANGE:CODING_PATCH", 9, plan, packageAuthority, scopeKinds())

        assertEquals(listOf(1), frame.slice.prerequisiteOperationOrders)
        assertEquals(listOf("src/Api.kt", "src/Main.kt"), codingAttentionContextPaths(frame, plan))
        assertEquals(listOf("src/Api.kt"), frame.ownershipPaths)
        assertEquals(
            "Proposed paths do not reverse-trace to the admitted objective: src/Main.kt.",
            attentionOperationDiagnostic(frame, listOf(
                AttentionProposedOperation("REPLACE_LITERAL", "src/Api.kt"),
                AttentionProposedOperation("REWRITE_FILE", "src/Main.kt"),
            )),
        )
    }

    @Test
    fun `analysis binding preserves scope coverage and excludes unrelated source`() {
        val frame = analysisFrame()
        val bound = bindRepositoryAnalysisAttentionContext(
            frame,
            mapOf("implementation" to listOf("src/Main.kt", "src/MainTest.kt")),
            setOf("src/Main.kt", "docs/Contract.md", "src/Unrelated.kt"),
        )

        assertEquals(listOf("src/Main.kt"), bound.correlations[0].evidencePaths)
        assertEquals(listOf("src/MainTest.kt"), bound.correlations[0].deferredPaths)
        assertEquals(listOf("docs/Contract.md"), bound.correlations[1].evidencePaths)
        assertFalse(bound.correlations.any { it.unresolved })
        assertEquals(listOf("READ_SOURCE", "PROPOSE_ANALYSIS"), bound.allowedActions)
        assertEquals(analysisAttentionFrameHash(bound), bound.hash)
        assertEquals(null, analysisAttentionCandidateDiagnostic(bound, listOf("src/Main.kt"), listOf("docs/Contract.md")))
        assertEquals(
            "Analysis source paths do not trace to candidate Attention evidence: docs/Contract.md.",
            analysisAttentionCandidateDiagnostic(bound, listOf("docs/Contract.md"), emptyList()),
        )
        assertEquals(
            "Analysis source paths do not trace to candidate Attention evidence: src/Unrelated.kt.",
            analysisAttentionCandidateDiagnostic(bound, listOf("src/Unrelated.kt"), emptyList()),
        )
    }

    @Test
    fun `analysis binding explicitly defers removed evidence and restores it without stale deferrals`() {
        val bound = bindRepositoryAnalysisAttentionContext(
            analysisFrame(), emptyMap(), setOf("src/Main.kt", "docs/Contract.md"),
        )
        val compacted = bindRepositoryAnalysisAttentionContext(bound, emptyMap(), setOf("src/Main.kt"))

        assertEquals(bound.correlations.map { it.scope }, compacted.correlations.map { it.scope })
        assertTrue(compacted.correlations[1].unresolved)
        assertEquals(listOf("docs/Contract.md"), compacted.correlations[1].deferredPaths)
        assertEquals(
            "Analysis citations refer to evidence deferred or absent from Attention context: docs/Contract.md.",
            analysisAttentionCandidateDiagnostic(compacted, listOf("src/Main.kt"), listOf("docs/Contract.md")),
        )
        val restored = bindRepositoryAnalysisAttentionContext(compacted, emptyMap(), setOf("src/Main.kt", "docs/Contract.md"))
        assertFalse(restored.correlations[1].unresolved)
        assertTrue(restored.correlations[1].deferredPaths.isEmpty())
        assertEquals(bound.hash, restored.hash)
    }

    private fun analysisFrame() = AnalysisAttentionFrame(
        workflowStepId = "repository-analysis",
        workItemId = 9,
        repositoryRevision = "a".repeat(40),
        objective = AttentionAuthorityReference("WORK_DEFINITION", "8", "1".repeat(64), "Return the answer."),
        correlations = listOf(
            AnalysisAttentionCorrelation(
                AttentionAuthorityReference("WORK_DEFINITION_SCOPE", "scope-1", "1".repeat(64), "Return forty two."),
                AttentionScopeKind.IMPLEMENTATION,
                ATTENTION_DISPOSITION_ANALYSIS_CANDIDATE,
                listOf("src/Main.kt"),
                listOf("implementation"),
            ),
            AnalysisAttentionCorrelation(
                AttentionAuthorityReference("WORK_DEFINITION_SCOPE", "scope-2", "1".repeat(64), "Inspect the compatibility contract."),
                AttentionScopeKind.DOCUMENTATION,
                ATTENTION_DISPOSITION_EVIDENCE_ONLY,
                listOf("docs/Contract.md"),
                emptyList(),
            ),
        ),
    )

    private fun scopeKinds() = mapOf(
        0 to AttentionScopeKind.IMPLEMENTATION,
        1 to AttentionScopeKind.API,
    )

    private fun projectPurpose(hash: String) = ProjectGenesisRevision(
        genesisId = 11,
        projectId = 1,
        revision = 5,
        phase = GENESIS_READY,
        productIntent = "Deliver governed software with justified completion.",
        experience = ExperienceContract(productPromise = "The governed outcome is demonstrable."),
        admitted = true,
        actor = "owner",
        hash = hash,
    )

    private fun plan(): RepositoryExecutionPlan = RepositoryExecutionPlan(
        planId = 4,
        runId = 2,
        revision = 1,
        projectId = 1,
        baseRevision = "a".repeat(40),
        content = RepositoryAnalysisPlanContent(
            disposition = "PARTIALLY_IMPLEMENTED",
            summary = "Return forty two and expose it through the API.",
            evidence = emptyList(),
            reuse = emptyList(),
            preservedInvariants = listOf("Keep the public function name."),
            nonGoals = listOf("Do not redesign the module."),
            scopeCoverage = listOf(
                ExecutionPlanScopeCoverage("Return forty two.", listOf("src/Main.kt"), listOf(1)),
                ExecutionPlanScopeCoverage("Expose the answer through the API.", listOf("src/Api.kt"), listOf(2)),
            ),
            operations = listOf(
                ExecutionPlanOperation(1, PLAN_OPERATION_MODIFY, "src/Main.kt", instruction = "Return 42.", acceptanceCriteria = listOf("The function returns 42.")),
                ExecutionPlanOperation(2, PLAN_OPERATION_MODIFY, "src/Api.kt", instruction = "Expose the answer.", acceptanceCriteria = listOf("The API returns 42."), dependsOnOrders = listOf(1)),
            ),
            verificationCommands = listOf("./gradlew test"),
        ),
        provenance = AnalysisExecutionProvenance("analysis", "b".repeat(64), "c".repeat(64), "d".repeat(64), "e".repeat(64), 3),
        hash = "f".repeat(64),
    )

    private fun workPackage(): ExecutableWorkPackage = ExecutableWorkPackage(
        packageId = 7,
        revision = 1,
        projectId = 1,
        runId = 2,
        repositoryRevision = "a".repeat(40),
        intent = WorkPackageIntentAuthority(8, 1, "1".repeat(64), "Return the answer.", "Returns one.", "Returns forty two.", listOf("Keep the API stable."), listOf("The answer is 42.")),
        design = WorkPackageDesignAuthority(4, 1, "f".repeat(64), "Change the owner.", listOf("Keep the public function name."), listOf("Do not redesign the module.")),
        ownership = WorkPackageOwnershipBoundary(listOf("src/Main.kt"), listOf("src/Main.kt"), emptyList(), listOf("READ_SOURCE", "REWRITE_FILE", "RUN_CHECK"), listOf("src/Main.kt")),
        evidence = WorkPackageEvidenceAuthority(listOf(WorkPackageEvidenceCitation("src/Main.kt", "answer", "The owner returns one.", "2".repeat(64), false))),
        operations = WorkPackageOperationAuthority(listOf(WorkPackageOperation(1, PLAN_OPERATION_MODIFY, "src/Main.kt", "answer", "Return 42.", listOf("The function returns 42.")))),
        expectedBehavior = listOf("Returns forty two."),
        unresolvedAuthorityQuestions = emptyList(),
        sources = listOf(WorkPackageSource("src/Main.kt", "fun answer() = 1\n", "3".repeat(64))),
        checks = listOf(WorkPackageCheck("check-1", "./gradlew test")),
        escalationConditions = listOf("STALE_REVISION", "SCOPE_REQUIRED", "MISSING_AUTHORITY", "DESIGN_CONTRADICTION"),
        hash = "4".repeat(64),
    )
}