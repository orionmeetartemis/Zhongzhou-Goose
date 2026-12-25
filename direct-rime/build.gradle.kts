plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "org.fcitx.directrime"
    compileSdk = 37
    ndkVersion = providers.gradleProperty("ndkVersion").getOrElse("28.0.13004108")
    defaultConfig {
        applicationId = "io.github.sandyyur.zhongzhougoose.lab"
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "0.1-experimental"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Same acceptance as the main build's BUILD_ABI/buildABI selection, which lives in
        // build-logic and is not on this module's buildscript classpath.
        val supportedAbis = setOf("arm64-v8a", "x86_64")
        val buildAbis = providers.gradleProperty("buildABI").getOrElse("arm64-v8a").split(",").map(String::trim)
        require(buildAbis.all { it.isNotEmpty() && it in supportedAbis }) {
            "buildABI must contain a non-empty comma-separated list of ${supportedAbis.joinToString()}."
        }
        ndk { abiFilters += buildAbis.distinct() }
        externalNativeBuild.cmake {
            arguments("-DANDROID_STL=c++_shared")
        }
    }
    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = providers.gradleProperty("cmakeVersion").getOrElse("3.31.6")
    }
    sourceSets.getByName("main").kotlin.srcDir("src/engine/java")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes { release { isMinifyEnabled = false } }
    sourceSets.getByName("main").assets.directories.add(layout.buildDirectory.dir("rime-assets").get().asFile.path)
}

// Reuse the parent's versioned SDK and data.
val prepareRimeAssets = tasks.register<Sync>("prepareRimeAssets") {
    dependsOn(rootProject.tasks.named("prepareRimeSdk"))
    into(layout.buildDirectory.dir("rime-assets/shared"))
    from(rootProject.file("native/rime-data")) { include("default.yaml", "stroke-filter.tsv") }
    from(rootProject.file("native/rime-prelude")) {
        include("key_bindings.yaml", "punctuation.yaml", "symbols.yaml")
    }
    into("opencc") { from(rootProject.file("native/rime-sdk/opencc/data")) }
}
tasks.named("preBuild") { dependsOn(prepareRimeAssets) }
tasks.configureEach {
    if (name.startsWith("configureCMake") || name.startsWith("buildCMake")) {
        dependsOn(rootProject.tasks.named("prepareRimeSdk"))
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit)
}
