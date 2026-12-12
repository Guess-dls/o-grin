import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

fun readEnvValue(key: String): String {
    if (project.hasProperty(key)) {
        return project.property(key)?.toString()?.trim()?.trim('"') ?: ""
    }
    val envVal = System.getenv(key)?.trim()?.trim('"')
    if (!envVal.isNullOrEmpty()) return envVal
    val envFile = rootProject.file(".env")
    if (envFile.exists()) {
        val props = Properties()
        envFile.inputStream().use { props.load(it) }
        val v = props.getProperty(key)?.trim()?.trim('"')
        if (!v.isNullOrEmpty()) return v
    }
    return ""
}

val resolvedSupabaseUrl = if (project.hasProperty("SUPABASE_URL")) {
    readEnvValue("SUPABASE_URL")
} else {
    readEnvValue("SUPABASE_URL").ifEmpty { readEnvValue("VITE_SUPABASE_URL") }
}
val resolvedSupabaseKey = if (project.hasProperty("SUPABASE_PUBLISHABLE_KEY")) {
    readEnvValue("SUPABASE_PUBLISHABLE_KEY")
} else {
    readEnvValue("SUPABASE_PUBLISHABLE_KEY").ifEmpty { readEnvValue("VITE_SUPABASE_PUBLISHABLE_KEY") }
}

fun isValidSupabaseConfig(url: String, key: String): Boolean {
    val cleanUrl = url.trim()
    val cleanKey = key.trim()
    if (cleanUrl.isBlank() || cleanKey.isBlank()) return false
    val hasValidScheme = cleanUrl.startsWith("https://", ignoreCase = true) ||
        cleanUrl.startsWith("http://", ignoreCase = true)
    if (!hasValidScheme || cleanUrl.length <= 10) return false
    if (cleanUrl.contains("example.com", ignoreCase = true) ||
        cleanUrl.contains("placeholder", ignoreCase = true) ||
        cleanKey.contains("placeholder", ignoreCase = true) ||
        cleanKey.equals("changeme", ignoreCase = true)
    ) {
        return false
    }
    return true
}

val checkReleaseSupabaseConfig = tasks.register("checkReleaseSupabaseConfig") {
    doLast {
        if (!isValidSupabaseConfig(resolvedSupabaseUrl, resolvedSupabaseKey)) {
            throw GradleException(
                "Build Release refusé : SUPABASE_URL et SUPABASE_PUBLISHABLE_KEY doivent être configurés avec des valeurs valides (via .env ou variables d'environnement)."
            )
        }
    }
}

tasks.configureEach {
    if (name == "preReleaseBuild" || name == "assembleRelease" || name == "bundleRelease") {
        dependsOn(checkReleaseSupabaseConfig)
    }
}

android {
    namespace = "com.ogrin.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ogrin.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "SUPABASE_URL", "\"${resolvedSupabaseUrl.replace("\"", "\\\"")}\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"${resolvedSupabaseKey.replace("\"", "\\\"")}\"")
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            buildConfigField("boolean", "DEMO_MODE_ALLOWED", "false")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        debug {
            buildConfigField("boolean", "DEMO_MODE_ALLOWED", "true")
            signingConfig = signingConfigs.getByName("debugConfig")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.window.size)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}
