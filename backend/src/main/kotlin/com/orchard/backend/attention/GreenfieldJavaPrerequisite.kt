package com.orchard.backend.attention

import com.orchard.backend.workspace.GreenfieldBuildBasis
import com.orchard.backend.workspace.GreenfieldToolchain
import java.util.Properties
import javax.tools.ToolProvider
import kotlinx.serialization.Serializable

@Serializable
data class GreenfieldJavaPrerequisite(
    val approvedLtsMajor: Int,
    val activeReleaseCompilerMajor: Int?,
) {
    internal fun blocker(): String? {
        if (activeReleaseCompilerMajor == approvedLtsMajor) return null
        val observed = activeReleaseCompilerMajor?.let { "Orchard is running with a JDK $it compiler." }
            ?: "Orchard's JVM has no observed release Java compiler."
        return "Greenfield Gradle build preparation requires JDK $approvedLtsMajor LTS. $observed " +
            "Run ./setup_orchard.sh --check and relaunch Orchard with the required JDK."
    }
}

internal val approvedJavaLtsMajor: Int by lazy {
    val properties = Properties()
    checkNotNull(GreenfieldJavaPrerequisite::class.java.getResourceAsStream("/java-lts.properties")) {
        "The approved Java LTS policy resource is missing."
    }.use(properties::load)
    checkNotNull(properties.getProperty("ORCHARD_JAVA_LTS_MAJOR")?.toIntOrNull()?.takeIf { it > 0 }) {
        "The approved Java LTS policy must specify a positive major."
    }
}

internal fun activeJavaCompilerMajor(): Int? =
    ToolProvider.getSystemJavaCompiler()?.let { Runtime.version().feature() }

internal fun activeReleaseJavaCompilerMajor(): Int? =
    if (Runtime.version().pre().isPresent) null else activeJavaCompilerMajor()

internal fun GreenfieldBuildBasis.javaPrerequisite(observeReleaseCompiler: () -> Int?): GreenfieldJavaPrerequisite? =
    if (GreenfieldToolchain.from(requireNotNull(context.genesis.blueprint).toolchain) == GreenfieldToolchain.GRADLE) {
        GreenfieldJavaPrerequisite(approvedJavaLtsMajor, observeReleaseCompiler())
    } else null
