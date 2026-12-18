plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

kotlin {
    jvm()
    sourceSets {
        jvmMain.dependencies {
            api(project(":command-contracts"))
            implementation(project(":ledger-io"))
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
            implementation("org.slf4j:slf4j-api:2.0.17")
        }
    }
}
