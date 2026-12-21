plugins {
    id("project-conventions")
}

kotlin {
    sourceSets {
        commonMain {
            dependencies {
                api(libs.nak.kotlinx.utils) // Indent is in the API (Formatable.asString)
            }
        }
    }
}
