package com.orchard.backend.conversation

import com.orchard.backend.attention.AttentionDecision
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

class SpringBootBuildResearchTest {
    @Test
    fun `only a published release with documented Gradle and Java support is returned`() = runTest {
        val requests = mutableListOf<String>()
        val metadata = "<release>7.23.4</release><versions><version>7.23.4</version></versions>"
        val requirements = """
            Spring Boot {version-spring-boot} requires at least https://www.java.com[Java 17] and is compatible with versions up to and including Java 27.
            | Gradle
            | Gradle 8.x (8.14 or later) and 9.x
        """.trimIndent()
        val tagSource = "https://raw.githubusercontent.com/spring-projects/spring-boot/v7.23.4/" +
            "documentation/spring-boot-docs/src/docs/antora/modules/ROOT/pages/system-requirements.adoc"
        HttpClient(MockEngine { request ->
            val url = request.url.toString()
            requests += url
            assertEquals("GET", request.method.value)
            assertNull(request.headers[HttpHeaders.Authorization])
            respond(when (url) {
                SPRING_BOOT_PLUGIN_METADATA -> metadata
                tagSource -> requirements
                else -> error("Unexpected public request: $url")
            })
        }) {
            followRedirects = false
        }.use { client ->
            withContext(Dispatchers.IO) {
                val supported = researchSpringBootBuild(client, "9.3.0", 25)
                assertEquals("7.23.4", supported.supportedVersion, supported.diagnostic)
                assertEquals(requests, supported.sources.map { it.url })
                assertEquals(AttentionDecision.RETAIN, supported.decisionFor("9.3.0", 25))
                val stale = supported.transitionFor("9.3.0", 28)
                assertEquals("APPLICABLE", stale.objective?.requirement?.claim?.condition?.name)
                assertEquals(listOf(1), stale.changedOrders)
                assertEquals(AttentionDecision.INVESTIGATE, supported.decisionFor("9.3.0", 28))
                assertEquals(AttentionDecision.INVESTIGATE, supported.decisionFor("8.13", 25))
                assertEquals(AttentionDecision.INVESTIGATE, supported.copy(sources = supported.sources.take(1)).decisionFor("9.3.0", 25))
                assertEquals(AttentionDecision.INVESTIGATE, supported.copy(supportedVersion = "7.23.5").decisionFor("9.3.0", 25))
                assertNull(researchSpringBootBuild(client, "8.13", 25).supportedVersion)
                assertNull(researchSpringBootBuild(client, "9.3.0", 28).supportedVersion)
            }
            assertEquals(List(3) { listOf(SPRING_BOOT_PLUGIN_METADATA, tagSource) }.flatten(), requests)
        }
    }

    @Test
    fun `a redirected public source is unknown and supplies no replacement`() = runTest {
        var requests = 0
        HttpClient(MockEngine { request ->
            assertEquals(SPRING_BOOT_PLUGIN_METADATA, request.url.toString())
            requests++
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://127.0.0.1/"))
        }) {
            followRedirects = false
        }.use { client ->
            val response = withContext(Dispatchers.IO) { researchSpringBootBuild(client, "9.3.0", 25) }
            assertNull(response.supportedVersion)
            assertTrue(response.diagnostic.startsWith("UNKNOWN:") && "HTTP 302" in response.diagnostic, response.diagnostic)
            assertEquals(1, requests)
        }
    }
}
