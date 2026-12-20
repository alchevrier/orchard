plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

kotlin {
    jvm()
    sourceSets {
        jvmMain.dependencies {
            api(project(":company-authority"))
            api(project(":command-contracts"))
            api(project(":delivery-planning"))
            api(project(":local-repositories"))
            api(project(":project-state"))
            api(project(":attention-core"))
            implementation(project(":ledger-io"))
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
