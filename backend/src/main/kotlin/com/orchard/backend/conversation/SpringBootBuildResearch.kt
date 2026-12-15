package com.orchard.backend.conversation

import com.orchard.backend.agent.hasKotlinScriptCall
import com.orchard.backend.agent.kotlinScriptLiteralStrings
import com.orchard.backend.attention.AttentionClaim
import com.orchard.backend.attention.AttentionCondition
import com.orchard.backend.attention.AttentionDecision
import com.orchard.backend.attention.AttentionDependencyGraph
import com.orchard.backend.attention.AttentionEvidence
import com.orchard.backend.attention.AttentionEvidenceKind
import com.orchard.backend.attention.AttentionFact
import com.orchard.backend.attention.AttentionRequirement
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.workspace.GRADLE_ROOT_BUILD_PATH
import com.orchard.backend.workspace.stagedPlanHash
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readRemaining
import java.io.IOException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable

internal const val SPRING_BOOT_GRADLE_PLUGIN = "org.springframework.boot"
internal const val SPRING_BOOT_PLUGIN_METADATA =
    "https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-gradle-plugin/maven-metadata.xml"

@Serializable
data class SpringBootBuildResearch(
    val diagnostic: String,
    val sources: List<BuildResearchSource>,
    val supportedVersion: String? = null,
    val checkedGradle: String? = null,
    val checkedJdk: Int? = null,
) {
    internal fun decisionFor(gradle: String, jdk: Int): AttentionDecision {
        val version = supportedVersion?.takeIf { it.isNotBlank() } ?: return AttentionDecision.INVESTIGATE
        val publication = AttentionClaim("$SPRING_BOOT_GRADLE_PLUGIN:$version", AttentionCondition.AVAILABLE,
            "plugin", "release-metadata-v1", SPRING_BOOT_PLUGIN_METADATA)
        val support = publication.copy(condition = AttentionCondition.APPLICABLE,
            method = "published-requirements-v1", environment = "$gradle:$jdk")
        val graph = AttentionDependencyGraph(mapOf(1 to emptyList()), listOf(publication, support).map {
            AttentionRequirement(1, it, mandatory = false, criterionIndexes = emptyList())
        })
        val evidence = sources.mapNotNull { source ->
            val claim = when (source.url) {
                SPRING_BOOT_PLUGIN_METADATA -> publication
                requirementsSource(version) -> support.copy(environment = "$checkedGradle:$checkedJdk")
                else -> return@mapNotNull null
            }
            AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.RESEARCH, source.contentHash, CapabilityDecision.SUPPORTED))
        }
        return graph.evaluate(evidence).decision
    }
}

internal fun requirementsSource(version: String) =
    "https://raw.githubusercontent.com/spring-projects/spring-boot/v$version/" +
        "documentation/spring-boot-docs/src/docs/antora/modules/ROOT/pages/system-requirements.adoc"

@Serializable
data class BuildResearchSource(val url: String, val contentHash: String)

internal suspend fun researchSpringBootBuild(gradleVersion: String, jdkMajor: Int): SpringBootBuildResearch =
    HttpClient(CIO) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 4_000
            socketTimeoutMillis = 4_000
        }
    }.use { researchSpringBootBuild(it, gradleVersion, jdkMajor) }

internal suspend fun researchSpringBootBuild(
    http: HttpClient, gradleVersion: String, jdkMajor: Int,
): SpringBootBuildResearch {
    val sources = mutableListOf<BuildResearchSource>()
    suspend fun read(url: String): String = withTimeoutOrNull(8_000) {
        http.prepareGet(url).execute { response ->
            if (response.status != HttpStatusCode.OK) {
                throw IOException("Public source $url returned HTTP ${response.status.value}; redirects are not followed.")
            }
            val bytes = response.bodyAsChannel().readRemaining(MAX_PUBLIC_SOURCE_BYTES + 1L).readByteArray()
            if (bytes.size > MAX_PUBLIC_SOURCE_BYTES) throw IOException("Public source $url exceeded the response size limit.")
            bytes.decodeToString(throwOnInvalidSequence = true).also {
                sources += BuildResearchSource(url, stagedPlanHash(it))
            }
        }
    } ?: throw IOException("Public source $url did not respond within the research time limit.")

    fun unknown(reason: String) = SpringBootBuildResearch("UNKNOWN: $reason", sources.toList())

    return try {
        val metadata = read(SPRING_BOOT_PLUGIN_METADATA)
        val version = RELEASE.find(metadata)?.groupValues?.get(1)
            ?: return unknown("Maven Central did not identify a stable Spring Boot plugin release.")
        if ("<version>$version</version>" !in metadata) {
            return unknown("Maven Central did not list $version among the published Spring Boot plugin versions.")
        }
        val docs = read(requirementsSource(version))
        val javaSupport = JAVA_SUPPORT.find(docs)?.destructured
            ?: return unknown("The tagged Spring Boot $version documentation has no recognized Java support range.")
        val (minimumJava, maximumJava) = javaSupport
        val gradleSupport = GRADLE_SUPPORT.find(docs)?.groupValues?.get(1)
            ?: return unknown("The tagged Spring Boot $version documentation has no recognized Gradle support table.")
        val supportedGradle = gradleReleaseSupported(gradleVersion, gradleSupport)
            ?: return unknown("The Gradle support range or pinned wrapper version could not be interpreted.")
        if (!supportedGradle || jdkMajor !in minimumJava.toInt()..maximumJava.toInt()) {
            return unknown("Spring Boot $version documents Gradle $gradleSupport and Java $minimumJava through $maximumJava, " +
                "which do not cover the pinned Gradle $gradleVersion and JDK $jdkMajor.")
        }
        SpringBootBuildResearch(
            "Spring Boot $version is published and documents Gradle $gradleSupport and Java $minimumJava through $maximumJava. " +
                "This is support documentation, not a passing build.",
            sources.toList(), version, gradleVersion, jdkMajor,
        )
    } catch (error: IOException) {
        unknown(error.message ?: "An official public source could not be read.")
    }
}

internal fun declaredSpringBootVersion(files: List<GreenfieldBuildFile>): String? {
    val content = files.singleOrNull { it.path == GRADLE_ROOT_BUILD_PATH }?.content ?: return null
    val plugins = ROOT_PLUGINS.find(content)?.groupValues?.get(1) ?: return null
    if ("/*" in plugins) return null
    return SPRING_BOOT_DECLARATION.findAll(plugins).singleOrNull()?.groupValues?.get(1)
}

internal fun springBootResearchWiringDiagnostic(files: List<GreenfieldBuildFile>, version: String): String? {
    val content = files.singleOrNull { it.path == GRADLE_ROOT_BUILD_PATH }?.content ?: return null
    val plugins = ROOT_PLUGINS.find(content)?.groupValues?.get(1) ?: return null
    val literals = kotlinScriptLiteralStrings(content)
    fun declares(coordinate: String): Boolean = literals.any { it == coordinate || it.startsWith("$coordinate:") }
    return buildList {
        if (!DEPENDENCY_MANAGEMENT_PLUGIN.containsMatchIn(plugins) &&
            hasKotlinScriptCall(content, "dependencyManagement", requireBlock = true)) {
            add("$GRADLE_ROOT_BUILD_PATH still uses dependencyManagement { ... }, but the plugins block does not apply " +
                "io.spring.dependency-management. Remove that block. For Gradle's native BOM, put " +
                """implementation(platform("org.springframework.boot:spring-boot-dependencies:$version")) inside dependencies { ... }.""")
        }
        if (declares("org.testcontainers:h2")) {
            add("Remove org.testcontainers:h2: it is not published. Embedded H2 uses com.h2database:h2 without a container.")
        }
        if (version.substringBefore('.').toInt() >= 4 && declares("com.h2database:h2") && declares("org.liquibase:liquibase-core") &&
            !declares("org.springframework.boot:spring-boot-starter-liquibase")) {
            add("Use org.springframework.boot:spring-boot-starter-liquibase for Spring Boot-managed H2 migrations. " +
                "Bare liquibase-core does not provide the Spring Boot and JDBC setup.")
        }
        if (hasKotlinScriptCall(content, "bootJar", requireBlock = true, topLevelOnly = true)) {
            add("Configure bootJar through the Gradle task container (tasks.bootJar { ... }), not an unqualified root block. " +
                "Keep packaging conditional on real main sources.")
        }
        if (declares("org.springframework.boot:spring-boot-starter-test") &&
            !hasKotlinScriptCall(content, "useJUnitPlatform", "useJUnitJupiter")) {
            add("The Spring Boot test starter brings JUnit Jupiter but does not select it for Gradle. " +
                """Configure tasks.test { useJUnitPlatform() } and provide testRuntimeOnly("org.junit.platform:junit-platform-launcher").""")
        }
    }.takeIf { it.isNotEmpty() }?.joinToString("\n")
}

private fun gradleReleaseSupported(version: String, support: String): Boolean? {
    val release = GRADLE_RELEASE.matchEntire(version) ?: return null
    val (major, minor) = release.destructured
    val ranges = support.split(GRADLE_RANGE_SEPARATOR).map { GRADLE_RANGE.matchEntire(it) ?: return null }
    return ranges.any {
        val (rangeMajor, minimumMajor, minimumMinor) = it.destructured
        val floor = minimumMinor.toIntOrNull() ?: 0
        rangeMajor == major && (minimumMajor.isEmpty() || minimumMajor == major) && minor.toInt() >= floor
    }
}

private const val MAX_PUBLIC_SOURCE_BYTES = 64 * 1024
private const val STABLE_RELEASE = """\d{1,3}\.\d{1,3}\.\d{1,3}"""
private val RELEASE = Regex("<release>($STABLE_RELEASE)</release>")
private val JAVA_SUPPORT = Regex(
    """(?m)^Spring Boot \{version-spring-boot} requires at least https://www\.java\.com\[Java (\d{1,2})] and is compatible with versions up to and including Java (\d{1,2})\.$""",
)
private val GRADLE_SUPPORT = Regex("""(?m)^\| Gradle\R\| Gradle ([0-9.x(), a-z]{1,120})$""")
private val GRADLE_RELEASE = Regex("""(\d{1,3})\.(\d{1,3})(?:\.\d{1,3})?""")
private val GRADLE_RANGE = Regex("""(\d{1,3})\.x(?: \((\d{1,3})\.(\d{1,3}) or later\))?""")
private val GRADLE_RANGE_SEPARATOR = Regex("""(?:, | (?:and|or) )(?=\d{1,3}\.x\b)""")
private val ROOT_PLUGINS = Regex("""\A(?:\s|//[^\r\n]*)*plugins[ \t]*\{([^{}]*)}""")
private val SPRING_BOOT_DECLARATION = Regex(
    """(?m)^[ \t]*id\("org\.springframework\.boot"\)[ \t]+version[ \t]+"($STABLE_RELEASE)"[ \t]*(?://[^\r\n]*)?$""",
)
private val DEPENDENCY_MANAGEMENT_PLUGIN = Regex(
    """(?m)^[ \t]*id\("io\.spring\.dependency-management"\)(?:[ \t]+version[ \t]+"[^"\r\n]+")?[ \t]*(?://[^\r\n]*)?$""",
)
