plugins {
    kotlin("multiplatform")
}

kotlin {
    jvm()
    sourceSets {
        jvmMain.dependencies {
            api(project(":toolchain-policy"))
            implementation(project(":ledger-io"))
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
