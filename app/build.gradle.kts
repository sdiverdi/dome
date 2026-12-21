import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

/** Machine-local settings, never committed: sdk.dir, anthropic.apiKey, claude.model, dome.* signing. */
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.sdiverdi.dome"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.sdiverdi.dome"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"

        // The API key is built into the app (personal, sideloaded build). Empty key: the
        // app falls back to the offline QuickParser.
        buildConfigField("String", "ANTHROPIC_API_KEY", "\"${localProps.getProperty("anthropic.apiKey", "")}\"")
        buildConfigField("String", "CLAUDE_MODEL", "\"${localProps.getProperty("claude.model", "claude-opus-5-5")}\"")
    }

    // Every build is signed with DoMe's own key, so a build from any computer installs as an update.
    // Without the dome.* settings it falls back to the machine's debug key.
    val signingFile = localProps.getProperty("dome.storeFile")?.let { rootProject.file(it) }?.takeIf { it.exists() }
    val domeSigning = signingFile?.let { file ->
        signingConfigs.create("dome") {
            storeFile = file
            storePassword = localProps.getProperty("dome.storePassword")
            keyAlias = localProps.getProperty("dome.keyAlias")
            keyPassword = localProps.getProperty("dome.keyPassword")
        }
    }

    buildTypes {
        debug {
            if (domeSigning != null) signingConfig = domeSigning
        }
        release {
            if (domeSigning != null) signingConfig = domeSigning
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.anthropic.java)
    ksp(libs.androidx.room.compiler)
    testImplementation(libs.junit)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
