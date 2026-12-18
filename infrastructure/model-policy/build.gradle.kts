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
            implementation("com.knuddels:jtokkit:1.1.0")
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
