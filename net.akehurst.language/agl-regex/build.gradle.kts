plugins {
    id("project-conventions")
}

kotlin {
    sourceSets {
        commonMain {
            dependencies {
                api(project(":agl-base-api")) // EscapedValue/UnescapedValue extend PublicValueType
                implementation(libs.nak.kotlinx.collections) // for MutableStack
            }
        }
    }
}
