plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "io.github.almightymutsum1.torrdeck"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.almightymutsum1.torrdeck"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val keystorePath = System.getenv("TORRDECK_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
    val keystorePassword = System.getenv("TORRDECK_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
    val keyAliasName = System.getenv("TORRDECK_KEY_ALIAS")?.takeIf { it.isNotBlank() }
    val keyPasswordValue = System.getenv("TORRDECK_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
    val requireReleaseSigning =
        System.getenv("TORRDECK_REQUIRE_RELEASE_SIGNING").equals("true", ignoreCase = true) ||
            (project.findProperty("torrdeck.requireReleaseSigning")?.toString().equals("true", ignoreCase = true))

    val providedKeystoreVars = listOf(keystorePath, keystorePassword, keyAliasName, keyPasswordValue).count { it != null }
    if (providedKeystoreVars in 1..3) {
        throw GradleException(
            "Incomplete release signing configuration: set all four of " +
                "TORRDECK_KEYSTORE_PATH, TORRDECK_KEYSTORE_PASSWORD, TORRDECK_KEY_ALIAS, TORRDECK_KEY_PASSWORD."
        )
    }
    if (keystorePath != null && !file(keystorePath).isFile) {
        throw GradleException("TORRDECK_KEYSTORE_PATH does not point to an existing file: $keystorePath")
    }
    val hasReleaseKeystore = providedKeystoreVars == 4
    if (requireReleaseSigning && !hasReleaseKeystore) {
        throw GradleException(
            "Release signing is required (TORRDECK_REQUIRE_RELEASE_SIGNING=true) but no release keystore was configured. " +
                "Configure TORRDECK_KEYSTORE_PATH, TORRDECK_KEYSTORE_PASSWORD, TORRDECK_KEY_ALIAS, and TORRDECK_KEY_PASSWORD."
        )
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = keyAliasName
                keyPassword = keyPasswordValue
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Never silently fall back to ephemeral debug signing for release builds;
            // without a release keystore, Gradle emits an explicitly unsigned APK.
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                null
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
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

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    packaging {
        dex {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

val robolectricSdkCoords = listOf(
    "org.robolectric:android-all-instrumented:10-robolectric-5803371-i7",
    "org.robolectric:android-all-instrumented:14-robolectric-10818077-i7",
    "org.robolectric:android-all-instrumented:15-robolectric-12650502-i7"
)
val robolectricSdkConfigs = robolectricSdkCoords.mapIndexed { idx, coord ->
    configurations.create("robolectricSdk$idx") {
        isTransitive = false
        dependencies.add(project.dependencies.create(coord))
    }
}

val robolectricSdkDir = layout.buildDirectory.dir("robolectric-sdks")

val prepareRobolectricSdks by tasks.registering(Sync::class) {
    robolectricSdkConfigs.forEach { from(it) }
    into(robolectricSdkDir)
}

tasks.withType<Test>().configureEach {
    dependsOn(prepareRobolectricSdks)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", robolectricSdkDir.get().asFile.absolutePath)
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
