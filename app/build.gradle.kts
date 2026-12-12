import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

// The Linux headless distribution only serves the runtime socket. Package the browser
// distribution from Orca's own allowlist, never the Electron renderer or a user profile.
val renderer = file(providers.environmentVariable("ORCA_WEB_DIR").getOrElse(
    "/Applications/Orca.app/Contents/Resources/app.asar.unpacked/out/renderer"
))
val webManifest = renderer.resolve(".orca-web-client-files.json")
val bundleWeb = webManifest.isFile
if (bundleWeb) {
    val files = (JsonSlurper().parse(webManifest) as List<*>).map { it as String }.toSet()
    val allowed = Regex("(assets|cmaps|standard_fonts|wasm)/[a-zA-Z0-9_][a-zA-Z0-9_.-]*")
    require("web-index.html" in files && files.all {
        (it == "web-index.html" || allowed.matches(it)) && renderer.resolve(it).isFile
    }) { "Invalid or incomplete Orca Web distribution" }
    val copyWebClient = tasks.register<Sync>("copyWebClient") {
        from(renderer) {
            include { it.isDirectory || it.relativePath.pathString in files }
            into("orca-web")
        }
        into(layout.buildDirectory.dir("generated/orcaWebAssets"))
    }
    android.sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/orcaWebAssets"))
    tasks.named("preBuild").configure { dependsOn(copyWebClient) }
}

android {
    namespace = "com.example.orcaspatial.p56f38d9d"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.zhjiang22.orcaspatial"
        minSdk = 35
        targetSdk = 35
        versionCode = 3
        versionName = "V1.0.2"
        buildConfigField("boolean", "BUNDLED_ORCA_WEB", bundleWeb.toString())

        ndk { abiFilters.add("arm64-v8a") }
    }

    buildTypes {
        release {
            // R8: shrink, optimize and obfuscate. Keep rules for what the Spatial SDK creates by
            // reflection are in proguard-rules.pro (the SDK's own consumer rules come with its aars).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.spatial.bom))
    implementation(libs.spatial.core)
    implementation(libs.spatial.ui.platform)
    implementation(libs.spatial.ui.foundation)
    implementation(libs.spatial.ui.design)
    implementation(libs.spatial.ui.sense)
    implementation(libs.spatial.ui.tracking)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.webkit)
    testImplementation(libs.junit)
    // Android's org.json is a stub on the JVM; use the real implementation for bridge parsing tests.
    testImplementation(libs.org.json)
    // Virtual time for AgentHub's timers (data/AgentHubTest).
    testImplementation(libs.kotlinx.coroutines.test)
}

configurations.all {
    resolutionStrategy {
        exclude("androidx.compose.ui", "ui")
        exclude("androidx.compose.ui", "ui-graphics")
        exclude("androidx.compose.ui", "ui-text")
        exclude("androidx.compose.foundation", "foundation")
    }
}
