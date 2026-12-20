pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
    }
}

rootProject.name = "orchard"
include(":backend")

// Domain directories express ownership without changing public task paths or creating empty projects.
fun domain(name: String, vararg modules: String) {
    for (module in modules) {
        include(":$module")
        project(":$module").projectDir = file("$name/$module")
    }
}

domain("workbench", "frontend")
domain("workspace", "command-contracts", "local-repositories", "project-state")
domain("engineering", "jvm-test-evidence", "toolchain-policy")
domain("cognition", "attention-core")
domain("knowledge", "model-evidence", "repository-evidence")
domain("autopilot", "coding-agent", "conversation-authority", "delivery-planning", "execution-history", "project-reports")
domain("governance", "company-authority", "machine-resources", "standards-authority")
domain("infrastructure", "ledger-io", "model-policy", "model-provider")
