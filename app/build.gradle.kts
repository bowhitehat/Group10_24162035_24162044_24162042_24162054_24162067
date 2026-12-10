import java.io.File
import java.util.Properties
plugins {
    alias(libs.plugins.android.application)
}

val localSettings = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

fun setting(name: String): String? = (providers.gradleProperty(name).orNull
    ?: localSettings.getProperty(name))?.trim()?.takeIf { it.isNotEmpty() }

val zoloApiUrl = setting("zoloApiUrl") ?: "http://10.0.2.2:3000/api/v1"
val releaseApiUrl = setting("zoloReleaseApiUrl")
val releaseStoreFile = setting("zoloSigningStoreFile")
val releaseStorePassword = setting("zoloSigningStorePassword")
val releaseKeyAlias = setting("zoloSigningKeyAlias")
val releaseKeyPassword = setting("zoloSigningKeyPassword")
val hasReleaseSigning = listOf(releaseStoreFile, releaseStorePassword,
    releaseKeyAlias, releaseKeyPassword).all { it != null }

if (file("google-services.json").exists()) {
    pluginManager.apply("com.google.gms.google-services")
}

android {
    namespace = "vn.edu.course.helloworld"
    compileSdk {
        version = release(37)
    }
    buildFeatures {
        viewBinding = true
        resValues = true
    }
    defaultConfig {
        applicationId = "vn.edu.course.helloworld"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        resValue("string", "zolo_api_url", zoloApiUrl)

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        javaCompileOptions {
            annotationProcessorOptions {
                arguments["room.schemaLocation"] = "$projectDir/schemas"
            }
        }
    }

    signingConfigs {
        create("zoloRelease") {
            if (hasReleaseSigning) {
                storeFile = rootProject.file(requireNotNull(releaseStoreFile))
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }
    buildTypes {
        release {
            resValue("string", "zolo_api_url",
                releaseApiUrl ?: "https://invalid.example/api/v1")
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("zoloRelease")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

val validateZoloReleaseConfig = tasks.register("validateZoloReleaseConfig") {
    inputs.property("apiUrl", releaseApiUrl ?: "")
    inputs.property("storePath", releaseStoreFile?.let { rootProject.file(it).absolutePath } ?: "")
    inputs.property("hasSigning", hasReleaseSigning)
    doLast {
        val apiUrl = inputs.properties["apiUrl"] as String
        val storePath = inputs.properties["storePath"] as String
        val signingReady = inputs.properties["hasSigning"] as Boolean
        if (!apiUrl.startsWith("https://", ignoreCase = true)) {
            throw org.gradle.api.GradleException(
                "Release requires zoloReleaseApiUrl with an HTTPS URL in local.properties or -P.")
        }
        if (!signingReady || !File(storePath).isFile) {
            throw org.gradle.api.GradleException(
                "Release requires zoloSigningStoreFile, zoloSigningStorePassword, "
                    + "zoloSigningKeyAlias and zoloSigningKeyPassword in local.properties or -P.")
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    dependsOn(validateZoloReleaseConfig)
}

dependencies {
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.work:work-runtime:2.10.0")
    annotationProcessor("androidx.room:room-compiler:2.8.5")
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.constraintlayout)
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation(libs.material)
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    testImplementation(libs.junit)
    testImplementation("org.json:json:20250517")
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
    implementation("com.squareup.retrofit2:retrofit:3.0.0")
    implementation("com.squareup.retrofit2:converter-gson:3.0.0")
    implementation(platform("com.google.firebase:firebase-bom:35.1.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("io.socket:socket.io-client:2.1.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")

}
