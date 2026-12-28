import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Ajustes deste PC, fora do git (local.properties). Nenhuma chave de IA entra no app: a conversa da manhã usa um
// modelo no próprio celular
val locais = Properties().apply {
    val arquivo = rootProject.file("local.properties")
    if (arquivo.exists()) arquivo.inputStream().use { load(it) }
}

// O ouvido local (sherpa-onnx, Apache-2.0): o .aar do release deles no GitHub (settings.gradle.kts), conferido pelo
// sha256. Quem já tem o arquivo aponta SHERPA_AAR=/caminho/do.aar no local.properties
val sherpa = configurations.create("sherpa")

android {
    namespace = "com.implacavel.alarme"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.implacavel.alarme"
        minSdk = 26
        // Testado no Android 16. Subir pra 37 exige revisar as mudanças de comportamento do Android 17.
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        // Metas do dono pra conversa da manhã (opcional). Em local.properties: METAS_URL=https://...
        val metas = locais.getProperty("METAS_URL", "").trim().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")
        buildConfigField("String", "METAS_URL", "\"$metas\"") // texto Java: entre aspas e escapado
    }

    buildTypes {
        // Só processadores ARM: x86 só serve pra emulador e Chromebook. No release, só 64 bits: o ouvido local
        // (sherpa-onnx) traz 26 MB por tipo, e a IA da conversa já pede 64
        debug {
            ndk.abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
        release {
            ndk.abiFilters += "arm64-v8a"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Assinado com a chave de debug: basta pra instalar no seu próprio celular
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // O sherpa-onnx traz um ONNX Runtime solto só na pasta x86, que bate com o da etapa Photo; x86 não vai no APK
    packaging { jniLibs { excludes += "lib/x86/**" } }

    buildFeatures {
        compose = true
        buildConfig = true // BuildConfig.METAS_URL, lido de local.properties
    }
}

// O ManifestoTest lê o manifesto do disco: sem isto, mudar só ele não rodaria os testes de novo
tasks.withType<Test>().configureEach { inputs.file("src/main/AndroidManifest.xml") }

dependencies {
    implementation(project(":jogo"))
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    // Câmera frontal (CameraX) e detecção de rosto e olhos abertos no aparelho (ML Kit, modelo embutido)
    implementation("androidx.camera:camera-camera2:1.6.2")
    implementation("androidx.camera:camera-lifecycle:1.6.2")
    implementation("androidx.camera:camera-view:1.6.2")
    implementation("com.google.mlkit:face-detection:16.1.7")
    // A IA da conversa da manhã, no próprio celular (Gemma pelo LiteRT-LM, do Google). A 0.16.1 é a última feita
    // com o Kotlin 2.2, o deste projeto (a 0.17 em diante pede o 2.4)
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.16.1")
    // A rede da etapa Photo (Rede.kt): o mesmo modelo e a mesma versão do Chiron
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0") // a rede da etapa Photo (Rede.kt)
    sherpa(locais.getProperty("SHERPA_AAR")?.let { files(it) } ?: "com.k2fsa:sherpa-onnx-static-link-onnxruntime:2.0.4@aar")
    implementation(files(provider {
        sherpa.singleFile.also { aar ->
            val sha256 = MessageDigest.getInstance("SHA-256").digest(aar.readBytes()).joinToString("") { "%02x".format(it) }
            check(sha256 == "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087") { "sherpa-onnx diferente do esperado: ${aar.path}" }
        }
    }))
    testImplementation("junit:junit:4.13.2")
    // org.json de verdade nos testes (o do android.jar dos testes só lança exceção)
    testImplementation("org.json:json:20260814")
}
