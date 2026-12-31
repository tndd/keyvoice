plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

val sherpaAarFile = file("libs/sherpa-onnx-2.0.4.aar")

android {
    namespace = "com.keyvoice.ai"
    compileSdk = 35

    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-O3")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DBUILD_SHARED_LIBS=OFF",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF",
                    "-DLLAMA_BUILD_TOOLS=OFF",
                    "-DLLAMA_CURL=OFF",
                    "-DGGML_OPENMP=OFF",
                    "-DGGML_LLAMAFILE=OFF",
                    "-DGGML_NATIVE=OFF",
                    // 基準の armv8-a では量子化推論の内積命令が使われないため明示する。
                    // この指定により dotprod 非対応の端末（Cortex-A73 以前）では推論できない。
                    "-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16",
                )
            }
        }

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    sourceSets.getByName("main").assets.srcDir("libs/assets")

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    compileOnly(files(sherpaAarFile))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.commons.compress)
    testImplementation(files(sherpaAarFile))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
