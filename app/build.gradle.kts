plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

val placeholderId = "local.logre.dev"
val chosenId = providers.gradleProperty("logre.applicationId").get()

android {
    namespace = "logre.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = chosenId
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            // Connected tests uninstall the app they test, so it must never be the installed release.
            applicationIdSuffix = ".debug"
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    sourceSets {
        for (tests in listOf("test", "androidTest")) {
            getByName(tests).kotlin.directories += "src/sharedTest/kotlin"
        }
        getByName("main").assets.directories += "../originals/licences"
    }

    lint {
        warningsAsErrors = true
        // Version updates are a decision of their own, not a reason for a build to start failing.
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable", "OldTargetApi")
    }
}

roborazzi {
    outputDir = file("src/test/pictures")
    // Attached to the run in CI when a test fails.
    compare { outputDir = file("build/reports/pictures") }
}

kotlin {
    compilerOptions {
        allWarningsAsErrors = true
    }
}

val gallery = providers.gradleProperty("logre.gallery")

tasks.withType<Test>().configureEach {
    gallery.orNull?.let {
        systemProperty("logre.gallery", it)
        outputs.upToDateWhen { false }
    }
}

// ImportRulesTest also reads the code that only a release has.
tasks.withType<Test>().configureEach {
    inputs.dir("src/release/kotlin").withPathSensitivity(PathSensitivity.RELATIVE)
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    val id = chosenId
    val placeholder = placeholderId
    doFirst {
        check(id != placeholder) { "Set logre.applicationId in gradle.properties before building a release." }
    }
}

dependencies {
    implementation(project(":domain"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(platform(libs.firebase.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.work.runtime)
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.kotlinx.coroutines.play.services)

    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.accessibility)
    testImplementation(libs.roborazzi.compose)

    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.tooling.preview)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
