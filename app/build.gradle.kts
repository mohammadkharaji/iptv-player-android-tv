plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
}

android {
    namespace = "com.player.iptv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.player.iptv"
        minSdk = 24
        targetSdk = 36
        versionCode = 3
        versionName = "1.2.0"

        buildConfigField("String", "GITHUB_REPO", "\"mohammadkharaji/iptv-player-android-tv\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        ksp {
            arg("room.schemaLocation", "$projectDir/schemas")
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("github") {
            dimension = "distribution"
            buildConfigField("boolean", "ENABLE_SELF_UPDATE", "true")
        }
        create("play") {
            dimension = "distribution"
            buildConfigField("boolean", "ENABLE_SELF_UPDATE", "false")
        }
    }

    signingConfigs {
        val ksPath = System.getenv("IPTV_KEYSTORE_PATH")?.trim().orEmpty()
        val ksPassword = System.getenv("IPTV_KEYSTORE_PASSWORD")?.trim().orEmpty()
        val keyAlias = System.getenv("IPTV_KEY_ALIAS")?.trim().orEmpty()
        val keyPassword = System.getenv("IPTV_KEY_PASSWORD")?.trim().orEmpty()
        if (ksPath.isNotEmpty() && ksPassword.isNotEmpty() && keyAlias.isNotEmpty() && keyPassword.isNotEmpty()) {
            val ksFile = file(ksPath)
            if (ksFile.exists() && ksFile.isFile) {
                create("release") {
                    storeFile = ksFile
                    storePassword = ksPassword
                    this.keyAlias = keyAlias
                    this.keyPassword = keyPassword
                }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfigs.findByName("release")?.let { signingConfig = it }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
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
        viewBinding = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                System.getProperty("iptv.test.sqlite.dir")?.let {
                    test.systemProperty("iptv.test.sqlite.dir", it)
                }
            }
        }
    }

    sourceSets {
        getByName("debug").assets.srcDir("$projectDir/schemas")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.tvprovider)
    implementation(libs.androidx.work.runtime.ktx)

    // Media3 / ExoPlayer (Advanced HLS/TS/RTSP streaming)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.session)

    // Networking (Retrofit2, OkHttp3, Gson)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.gson)

    // Local Database (Jetpack Room)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.paging)
    ksp(libs.androidx.room.compiler)

    // Paging 3
    implementation(libs.androidx.paging.runtime)

    // Coroutines & Lifecycle
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    // Image loading
    implementation(libs.coil)

    // Security & DataStore
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.google.tink.android)

    // Unit & Robolectric Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.arch.core.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
}

ktlint {
    android.set(true)
    outputToConsole.set(true)
    ignoreFailures.set(false)
    filter {
        exclude { element -> element.file.path.contains("generated") }
        exclude("**/build/**")
    }
}

tasks.withType<org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask>().configureEach {
    exclude { element -> element.file.path.contains("generated") }
}

detekt {
    toolVersion = libs.versions.detekt.get()
    buildUponDefaultConfig = true
    allRules = false
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    parallel = true
}

tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    jvmTarget = "17"
    ignoreFailures = false
    exclude("**/build/**", "**/generated/**")
    reports {
        xml.required.set(true)
        html.required.set(true)
        txt.required.set(false)
    }
}
