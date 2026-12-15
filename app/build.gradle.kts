import java.util.Base64
import java.util.Properties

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
        // lite-android7: runs on Android 7.1 (e.g. a Moto G 2014 with LineageOS), without the Gemma features.
        minSdk = 25
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release builds are signed with a key kept outside the repository (never commit it). Without the file they
    // build unsigned. Location: ~/android-dev/keys/keystore.properties, or the INFINITE_DICTIONARY_KEYS variable.
    val keys = file(System.getenv("INFINITE_DICTIONARY_KEYS") ?: "${System.getProperty("user.home")}/android-dev/keys/keystore.properties")
    if (keys.exists()) {
        val props = Properties().apply { keys.inputStream().use(::load) }
        signingConfigs {
            create("release") {
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            if (keys.exists()) signingConfig = signingConfigs.getByName("release")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    packaging {
        // The Gemma runtime ships only 64-bit native libraries; with them in the package, Android refuses to
        // install on a 32-bit phone. This branch does not use them.
        jniLibs { excludes += "**/*.so" }
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true  // java.time on Android 7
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
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    // No Tensor TPU runtime here: GEMMA_FEATURES is false on this branch.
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
