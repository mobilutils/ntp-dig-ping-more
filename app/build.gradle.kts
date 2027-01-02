import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.gradle.testing.jacoco.tasks.JacocoReport
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    jacoco
}

android {
    val signingProps = file("signing.properties")
    val localReleaseKeystore = if (file(".keystore/my-release.keystore").exists()) {
        file(".keystore/my-release.keystore")
    } else {
        rootProject.file(".keystore/my-release.keystore")
    }
    val envKeystorePath = System.getenv("RELEASE_KEYSTORE_PATH")
    val envKeystoreFile = envKeystorePath?.takeIf { it.isNotBlank() }?.let { file(it) }
    val envStorePassword = System.getenv("RELEASE_STORE_PASSWORD")
    val envKeyAlias = System.getenv("RELEASE_KEY_ALIAS")
    val envKeyPassword = System.getenv("RELEASE_KEY_PASSWORD")

    if (signingProps.exists() && localReleaseKeystore.exists()) {
        val props = Properties().apply {
            signingProps.inputStream().use { load(it) }
        }
        signingConfigs {
            create("release") {
                storeFile = localReleaseKeystore
                storePassword = props.getProperty("RELEASE_STORE_PASSWORD") ?: ""
                keyAlias = props.getProperty("RELEASE_KEY_ALIAS") ?: ""
                keyPassword = props.getProperty("RELEASE_KEY_PASSWORD") ?: props.getProperty("RELEASE_STORE_PASSWORD") ?: ""
            }
        }
    } else if (
        envKeystoreFile != null && envKeystoreFile.exists() &&
        !envStorePassword.isNullOrBlank() &&
        !envKeyAlias.isNullOrBlank()
    ) {
        signingConfigs {
            create("release") {
                storeFile = envKeystoreFile
                storePassword = envStorePassword
                keyAlias = envKeyAlias
                keyPassword = envKeyPassword?.takeIf { it.isNotBlank() } ?: envStorePassword
            }
        }
    } else if (!signingProps.exists()) {
        println("WARNING: signing.properties not found and RELEASE_* signing env vars not set. Release builds will be unsigned.")
    }

    namespace = "io.github.mobilutils.ntp_dig_ping_more"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.mobilutils.ntp_dig_ping_more"
        minSdk = 26
        targetSdk { version = release(rootProject.extra["defaultTargetSdkVersion"] as Int) }
        versionCode = 102
        versionName = "4.15"

        testInstrumentationRunner = "io.github.mobilutils.ntp_dig_ping_more.KeepScreenOnTestRunner"
        val captureScreenshots = project.findProperty("android.testInstrumentationRunnerArguments.captureScreenshots")
            ?.toString()?.equals("true", ignoreCase = true) == true
        if (!captureScreenshots) {
            testInstrumentationRunnerArguments["notClass"] =
                "io.github.mobilutils.ntp_dig_ping_more.ScreenshotCaptureAndroidTest"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            versionNameSuffix = "-dev"
            enableUnitTestCoverage = true
            enableAndroidTestCoverage = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            // commons-net ships its own LICENSE / NOTICE files – exclude them to avoid
            // merge conflicts in the APK's META-INF directory.
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/LICENSE*"
            excludes += "META-INF/NOTICE*"
            excludes += "META-INF/INDEX.LIST"        // dnsjava
            excludes += "META-INF/io.netty.versions.properties" // netty (transitive)
            excludes += "META-INF/services/java.net.spi.InetAddressResolverProvider"
            excludes += "META-INF/services/sun.net.spi.nameservice.NameServiceDescriptor"
        }
    }

    bundle {
        language {
            // Keep all app locales (values/, values-fr/) in the base APK split so the in-app
            // language selector and MDM app_language work on Google Play AAB installs without
            // Play Core dynamic delivery.
            enableSplit = false
        }
    }

    buildToolsVersion = "36.0.0"
}

jacoco {
    toolVersion = "0.8.12"
}

val jacocoExcludes = listOf(
    "**/R.class",
    "**/R\$*.class",
    "**/BuildConfig.*",
    "**/Manifest*.*",
    "**/*Test*.*",
    "android/**/*.*",
    "**/*\$Lambda\$*.*",
    "**/*\$inlined\$*.*",
    "**/*ComposableSingletons*.*"
)

// Add JaCoCo report task to match documentation
tasks.register<JacocoReport>("jacocoUnitTestReport") {
    dependsOn("testDebugUnitTest")
    group = "verification"
    description = "Generate JaCoCo coverage reports (HTML + XML) for debug unit tests"

    reports {
        html.required.set(true)
        xml.required.set(true)
        csv.required.set(false)
    }

    val buildDir = layout.buildDirectory

    // Configure the execution data file generated by testDebugUnitTest (enableUnitTestCoverage = true)
    executionData.setFrom(
        buildDir.file("outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec")
    )

    // Configure class directories (AGP 9 built-in Kotlin + any Java classes)
    classDirectories.setFrom(
        fileTree(buildDir.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes")) {
            exclude(jacocoExcludes)
        },
        fileTree(buildDir.dir("intermediates/javac/debug/compileDebugJavaWithJavac/classes")) {
            exclude(jacocoExcludes)
        }
    )

    // Configure source directories so HTML reports render annotated Kotlin/Java source
    sourceDirectories.setFrom(
        files("src/main/java", "src/main/kotlin")
    )
}

tasks.withType<Test> {
    maxHeapSize = "2g"
    jvmArgs("-XX:+UseG1GC")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended) // Error, NetworkCheck, WifiOff, etc.

    // ViewModel + Compose integration
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Apache Commons Net – NTP client
    implementation(libs.commons.net)

    // Preferences DataStore – persistent history
    implementation(libs.amdx.datastore.preferences)

    // Navigation – Compose NavHost / BottomNavigation
    implementation(libs.androidx.navigation.compose)

    // dnsjava – full DNS resolution (records, TTL, CNAME chains)
    implementation(libs.dnsjava)

    // AndroidX JavaScript Sandbox for PAC script evaluation
    implementation(libs.androidx.javascriptengine)
    // Coroutines ↔ Guava ListenableFuture bridge (required by JavaScriptSandbox API)
    implementation(libs.kotlinx.coroutines.guava)

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}
