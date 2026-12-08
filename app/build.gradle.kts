import java.util.Base64

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.hb.infinitedictionary"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.hb.infinitedictionary"
        minSdk = 37
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.litertlm.android)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
// The assistant's reply guard needs the excluded-subject terms. They are added to the app at build time from
// tools/excluded_terms.txt, encoded, so they never appear as text in the app's source folders.
abstract class ExcludedTermsAsset : DefaultTask() {
    @get:InputFile abstract val terms: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun write() {
        val encoded = Base64.getEncoder().encodeToString(terms.get().asFile.readBytes())
        outputDir.get().file("excluded_terms.b64").asFile.writeText(encoded)
    }
}

val excludedTermsAsset = tasks.register<ExcludedTermsAsset>("excludedTermsAsset") {
    terms.set(rootProject.layout.projectDirectory.file("tools/excluded_terms.txt"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(excludedTermsAsset, ExcludedTermsAsset::outputDir)
    }
}
