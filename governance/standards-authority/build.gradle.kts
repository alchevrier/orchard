plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

kotlin {
    jvm()
    sourceSets {
        jvmMain.dependencies {
            api(project(":local-repositories"))
            implementation(project(":ledger-io"))
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
