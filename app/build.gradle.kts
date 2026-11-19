import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties()
val localPropsFile = rootProject.file("local.properties")
if (localPropsFile.exists()) localPropsFile.inputStream().use { localProps.load(it) }
// Lê um valor do local.properties já escapado para virar texto em BuildConfig.
fun prop(name: String, default: String = ""): String = localProps.getProperty(name, default)
    .trim()
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

// Versão: o GitHub Actions passa ACCESS_VERSION_CODE (e o nome sai dele). No computador fica a padrão.
val ciVersionCode = System.getenv("ACCESS_VERSION_CODE")?.toIntOrNull()
// Assinatura fixa: sem ela o Android não deixa uma versão nova instalar por cima da antiga.
val keystorePath = System.getenv("ACCESS_KEYSTORE_FILE")
val keystorePassword = System.getenv("ACCESS_KEYSTORE_PASSWORD")

android {
    namespace = "com.example.access"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.access"
        minSdk = 26
        targetSdk = 35
        versionCode = ciVersionCode ?: 8
        versionName = if (ciVersionCode != null) "3.2.$ciVersionCode" else "3.2-local"
        buildConfigField("String", "NVIDIA_API_KEY", "\"${prop("NVIDIA_API_KEY")}\"")
        buildConfigField("String", "NVIDIA_MODELS", "\"${prop("NVIDIA_MODELS", "meta/llama-4-maverick-17b-128e-instruct,google/gemma-3-27b-it,meta/llama-3.2-90b-vision-instruct")}\"")
        buildConfigField("String", "NVIDIA_CHAT_MODELS", "\"${prop("NVIDIA_CHAT_MODELS", "meta/llama-4-maverick-17b-128e-instruct,meta/llama-3.3-70b-instruct")}\"")
        buildConfigField("String", "OPENROUTER_API_KEY", "\"${prop("OPENROUTER_API_KEY")}\"")
        buildConfigField("String", "GEMINI_API_KEY", "\"${prop("GEMINI_API_KEY")}\"")
        buildConfigField("String", "GEMINI_MODELS", "\"${prop("GEMINI_MODELS", "gemini-3.1-flash-lite,gemini-3.5-flash-lite")}\"")
    }

    signingConfigs {
        if (keystorePath != null && keystorePassword != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                keyAlias = "access"
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions { jvmTarget = "11" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.08.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    // org.json de verdade para os testes locais (o do Android só existe no celular).
    testImplementation("org.json:json:20240303")
}
