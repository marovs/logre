import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

val version = providers.gradleProperty("logre.version").get()

android {
    namespace = "logre.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = providers.gradleProperty("logre.applicationId").get()
        minSdk = 33
        targetSdk = 37
        versionCode = version.toInt()
        versionName = version
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            // Connected tests uninstall the app they test, so it must never be the installed release.
            applicationIdSuffix = ".debug"
        }
        release {
            // Not shrunk, so that what is installed is the same code as the tests have run.
            isMinifyEnabled = false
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

/** Only a release reads google-services.json. Google's own plugin would also ask for it in debug builds and tests. */
abstract class WriteFirebaseOptions : DefaultTask() {
    @get:Internal
    abstract val source: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val present: ConfigurableFileCollection

    @get:Input
    abstract val applicationId: Property<String>

    @get:OutputDirectory
    abstract val folder: DirectoryProperty

    @TaskAction
    fun write() {
        val file = source.get().asFile
        check(file.exists()) { "Firebase's file is missing. Download google-services.json, and put it here: $file" }
        val found = options(file)
        checkNotNull(found) { "$file isn't for ${applicationId.get()}. Download it again from that app in Firebase." }
        check(!found.getValue("firebase_project").startsWith("demo-")) { "$file is for the emulators." }
        val lines = found.map { (name, value) -> """    <string name="$name" translatable="false">$value</string>""" }
        folder
            .file("values/firebase.xml")
            .get()
            .asFile
            .apply { parentFile.mkdirs() }
            .writeText((listOf("<resources>") + lines + "</resources>").joinToString("\n"))
    }

    private fun options(file: File): Map<String, String>? =
        runCatching {
            val all = JsonSlurper().parse(file) as Map<*, *>
            val app = (all["client"] as List<*>).map { it as Map<*, *> }.first { packageOf(it) == applicationId.get() }
            mapOf(
                "firebase_project" to (all["project_info"] as Map<*, *>)["project_id"] as String,
                "firebase_app" to (app["client_info"] as Map<*, *>)["mobilesdk_app_id"] as String,
                "firebase_key" to ((app["api_key"] as List<*>).first() as Map<*, *>)["current_key"] as String,
            ).onEach { (_, value) -> check(value.matches(Regex("[A-Za-z0-9:_-]+"))) }
        }.getOrNull()

    private fun packageOf(client: Map<*, *>) =
        ((client["client_info"] as Map<*, *>)["android_client_info"] as? Map<*, *>)?.get("package_name")
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val home = providers.systemProperty("user.home").map { "$it/logre-release" }
        val outsideTheRepo = providers.environmentVariable("LOGRE_RELEASE_DIR").orElse(home)
        val write =
            tasks.register<WriteFirebaseOptions>("writeFirebaseOptions") {
                source = layout.projectDirectory.file(outsideTheRepo.map { "$it/google-services.json" })
                present.from(source)
                applicationId = variant.applicationId
            }
        variant.sources.res?.addGeneratedSourceDirectory(write, WriteFirebaseOptions::folder)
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
