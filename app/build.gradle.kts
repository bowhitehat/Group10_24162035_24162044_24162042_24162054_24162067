import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URI
import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.android.application)
}

abstract class DetectLanIpv4 : ValueSource<String, ValueSourceParameters.None> {
    override fun obtain(): String {
        val ignored = listOf("wsl", "vethernet", "vmware", "vmnet", "virtualbox", "vbox",
            "hyper-v", "docker", "loopback", "tailscale", "zerotier", "tap", "tun", "bluetooth")
        var bestScore = -1
        var bestIp = ""
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
            ?: return ""
        for (iface in interfaces) {
            val up = runCatching { iface.isUp && !iface.isLoopback && !iface.isVirtual }.getOrDefault(false)
            if (!up) continue
            val label = "${iface.name} ${iface.displayName}".lowercase()
            if (ignored.any { label.contains(it) }) continue
            val score = when {
                label.contains("wi-fi") || label.contains("wifi")
                    || label.contains("wlan") || label.contains("wireless") -> 3
                label.contains("eth") || label.contains("en") || label.contains("lan") -> 2
                else -> 1
            }
            for (addr in iface.inetAddresses) {
                if (addr is Inet4Address && addr.isSiteLocalAddress && !addr.isLoopbackAddress) {
                    if (score > bestScore) {
                        bestScore = score
                        bestIp = addr.hostAddress ?: ""
                    }
                }
            }
        }
        return bestIp
    }
}

abstract class GenerateDebugNetworkSecurityConfig : DefaultTask() {
    @get:Input abstract val hosts: ListProperty<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val output = outputDirectory.file("xml/debug_network_security_config.xml").get().asFile
        output.parentFile.mkdirs()
        val domains = hosts.get().joinToString("\n") {
            "        <domain includeSubdomains=\"false\">$it</domain>"
        }
        output.writeText("""<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="true">
$domains
    </domain-config>
    <debug-overrides>
        <trust-anchors>
            <certificates src="user" overridePins="false" />
        </trust-anchors>
    </debug-overrides>
</network-security-config>
""")
    }
}

val localTlsResources = rootProject.file(".local-runtime/android-lan-tls")
val localSettings = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

fun setting(name: String): String? = (providers.gradleProperty(name).orNull
    ?: localSettings.getProperty(name))?.trim()?.takeIf { it.isNotEmpty() }

val detectedLanIp = providers.of(DetectLanIpv4::class.java) {}.get()
val zoloLanApiUrl = if (detectedLanIp.isNotEmpty()) "http://$detectedLanIp:3000/api/v1" else ""
val zoloApiUrl = setting("zoloApiUrl") ?: "http://10.0.2.2:3000/api/v1"
val debugCleartextHosts = listOf("localhost", "127.0.0.1", "10.0.2.2", detectedLanIp,
    runCatching { URI(zoloApiUrl).takeIf { it.scheme.equals("http", true) }?.host }.getOrNull())
    .filterNotNull().filter { it.matches(Regex("[A-Za-z0-9.-]+")) }.distinct()
val debugNetworkSecurityDir = layout.buildDirectory.dir("generated/tv1DebugNetworkSecurity")
val generateDebugNetworkSecurityConfig = tasks.register<GenerateDebugNetworkSecurityConfig>(
    "generateDebugNetworkSecurityConfig") {
    hosts.set(debugCleartextHosts)
    outputDirectory.set(debugNetworkSecurityDir)
}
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
        resValue("string", "zolo_lan_api_url", zoloLanApiUrl)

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
    if (localTlsResources.isDirectory) {
        sourceSets.getByName("debug").res.srcDir(localTlsResources)
    }
    sourceSets.getByName("debug").res.srcDir(debugNetworkSecurityDir.get().asFile)
    sourceSets.getByName("androidTest").assets.srcDir("schemas")
    buildTypes {
        debug {
            manifestPlaceholders["zoloDebugNetworkSecurityConfig"] =
                if (localTlsResources.isDirectory) "@xml/zolo_lan_tls" else "@xml/debug_network_security_config"
        }
        release {
            resValue("string", "zolo_api_url",
                releaseApiUrl ?: "https://invalid.example/api/v1")
            resValue("string", "zolo_lan_api_url", "")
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
tasks.matching { it.name in setOf("generateDebugResources", "mergeDebugResources",
    "mapDebugSourceSetPaths", "extractDeepLinksDebug", "processDebugNavigationResources")
}.configureEach {
    dependsOn(generateDebugNetworkSecurityConfig)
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
    implementation("androidx.window:window:1.4.0")
    implementation("androidx.window:window-java:1.4.0")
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
