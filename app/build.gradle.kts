plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.keyvoice.ime"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.keyvoice.ime"
        minSdk = 29
        targetSdk = 35
        versionCode = System.getenv("KEYVOICE_VERSION_CODE")?.toInt() ?: 2
        versionName = "0.1.1"
        buildConfigField("boolean", "TINY_TRIAL", "false")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        val keystorePath = System.getenv("KEYVOICE_KEYSTORE_PATH")
        if (!keystorePath.isNullOrBlank()) {
            require(file(keystorePath).isFile) { "KeyVoice release keystore not found" }
            create("release") {
                storeFile = file(keystorePath)
                storePassword = requireNotNull(System.getenv("KEYVOICE_KEYSTORE_PASSWORD"))
                keyAlias = requireNotNull(System.getenv("KEYVOICE_KEY_ALIAS"))
                keyPassword = requireNotNull(System.getenv("KEYVOICE_KEY_PASSWORD"))
            }
        }
    }

    // 既存の配布版と並べて検証する場合のみ別パッケージにする。
    if (providers.gradleProperty("keyvoiceTrial").isPresent) {
        buildTypes.getByName("debug").applicationIdSuffix = ".trial"
        sourceSets.getByName("debug").res.srcDir("src/trial/res")
        providers.gradleProperty("tinyTrialDir").orNull?.let { dir ->
            buildTypes.getByName("debug").buildConfigField("boolean", "TINY_TRIAL", "true")
            sourceSets.getByName("debug").jniLibs.srcDir("$dir/libs")
            sourceSets.getByName("debug").assets.srcDir("$dir/assets")
        }
        providers.gradleProperty("asrProbeLibs").orNull?.let { libs ->
            sourceSets.getByName("androidTest").apply {
                java.srcDir("../scripts/asr-eval/kotlin")
                jniLibs.srcDir(libs)
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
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

    androidResources {
        noCompress += listOf("onnx", "ort", "gguf", "tsv", "bin")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":core-converter"))
    implementation(project(":core-ai"))
    implementation(files("${rootProject.projectDir}/core-ai/libs/sherpa-onnx-2.0.4.aar"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.window)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}
