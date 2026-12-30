import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun resolveRawConfig(key: String, default: String = ""): String {
    return (project.findProperty(key)?.toString()
        ?: localProps.getProperty(key)
        ?: System.getenv(key)
        ?: default)
}

fun resolveConfig(key: String, default: String = ""): String {
    return resolveRawConfig(key, default).replace("\\", "\\\\").replace("\"", "\\\"")
}

android {
    namespace = "com.muerzhi.workbench"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.muerzhi.workbench"
        minSdk = 26
        targetSdk = 35
        versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 10102
        versionName = (project.findProperty("versionName") as String?) ?: "1.1.2"

        buildConfigField("String", "USAGE_STATS_APP_ID", "\"muerzhi-workbench\"")
        buildConfigField("String", "USAGE_STATS_BRANCH", "\"${resolveConfig("USAGE_STATS_BRANCH", "main")}\"")
        buildConfigField("String", "USAGE_STATS_GITHUB_REPO", "\"${resolveConfig("USAGE_STATS_GITHUB_REPO", "CKKLIN/Application-Usage-Statistics")}\"")
        buildConfigField("String", "USAGE_STATS_GITHUB_TOKEN", "\"${resolveConfig("USAGE_STATS_GITHUB_TOKEN", "")}\"")
        buildConfigField("String", "USAGE_STATS_GITEE_REPO", "\"${resolveConfig("USAGE_STATS_GITEE_REPO", "ckklin/application-usage-statistics")}\"")
        buildConfigField("String", "USAGE_STATS_GITEE_TOKEN", "\"${resolveConfig("USAGE_STATS_GITEE_TOKEN", "")}\"")
    }

    signingConfigs {
        create("release") {
            storeFile = file("release.keystore")
            storePassword = System.getenv("RELEASE_STORE_PASSWORD")?.takeIf { it.isNotBlank() } ?: "muerzhi2026"
            keyAlias = System.getenv("RELEASE_KEY_ALIAS")?.takeIf { it.isNotBlank() } ?: "muerzhi"
            keyPassword = System.getenv("RELEASE_KEY_PASSWORD")?.takeIf { it.isNotBlank() } ?: "muerzhi2026"
        }
    }

    buildTypes {
        debug {
            if (file("release.keystore").exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    applicationVariants.all {
        val variant = this
        outputs
            .map { it as com.android.build.gradle.internal.api.BaseVariantOutputImpl }
            .forEach { output ->
                val suffix = if (variant.buildType.name == "release") "" else "-${variant.buildType.name}"
                output.outputFileName = "MUERZHI 工作台-v${variant.versionName}${suffix}.apk"
            }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")

    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
