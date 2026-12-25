plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "io.github.byturns.app"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "io.github.byturns.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        manifestPlaceholders["label"] = "@string/app_name"
        buildConfigField("boolean", "TRIAL", "false")
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
        }
        // As fast as a release, for trying out on a phone. It has its own ID and its own data, so it sits beside
        // the real app, and it needs no signing key.
        create("trial") {
            initWith(getByName("release"))
            applicationIdSuffix = ".trial"
            versionNameSuffix = "-trial"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            manifestPlaceholders["label"] = "Byturns trial"
            buildConfigField("boolean", "TRIAL", "true")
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
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxParallelForks = 4 }
    }
    // The migration tests read the exported schemas as assets.
    sourceSets.getByName("debug").assets.directories.add("$projectDir/schemas")
}

// Every version of the database is written to app/schemas and committed, so each update can be tested against it.
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.work.runtime)
    implementation(libs.reorderable)
    implementation(libs.lib.recur)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.runner)
    testImplementation(libs.kotlinx.coroutines.test)
}

// Write the new schema before the tests read it, or they would check against the last build's.
tasks.matching { it.name == "mergeDebugAssets" }.configureEach { dependsOn("copyRoomSchemas") }
