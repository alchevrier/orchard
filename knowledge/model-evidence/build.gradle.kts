plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

kotlin {
    jvm()
    sourceSets {
        jvmMain.dependencies {
            api(project(":attention-core"))
            api(project(":machine-resources"))
            api(project(":model-policy"))
            implementation(project(":ledger-io"))
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
            implementation("org.slf4j:slf4j-api:2.0.17")
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
