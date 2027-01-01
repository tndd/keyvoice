plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(libs.kuromoji.ipadic)
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

// 公開データで変換精度を測る。手順は scripts/conversion-eval/README.md を参照。
tasks.register<JavaExec>("conversionBenchmark") {
    val dir = rootProject.file("scripts/conversion-eval")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.keyvoice.converter.ConversionBenchmarkKt"
    args("$dir/data/cases.tsv", "$dir/out/keyvoice.tsv")
}
