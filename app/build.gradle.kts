import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.commons.ClassRemapper
import org.objectweb.asm.commons.SimpleRemapper

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use(::load)
}

fun signingValue(key: String, vararg envKeys: String): String? =
    providers.gradleProperty(key).orNull?.takeIf { it.isNotBlank() }
        ?: envKeys.firstNotNullOfOrNull { envKey ->
            System.getenv(envKey)?.takeIf { it.isNotBlank() }
        }
        ?: localProps.getProperty(key)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("releaseStoreFile", "KEYSTORE_FILE", "RELEASE_STORE_FILE")
val releaseStorePassword = signingValue("releaseStorePassword", "KEYSTORE_PASSWORD", "RELEASE_STORE_PASSWORD")
val releaseKeyAlias = signingValue("releaseKeyAlias", "KEY_ALIAS", "RELEASE_KEY_ALIAS")
val releaseKeyPassword = signingValue("releaseKeyPassword", "KEY_PASSWORD", "RELEASE_KEY_PASSWORD")
val hasReleaseSigning = !releaseStoreFile.isNullOrBlank() &&
    !releaseStorePassword.isNullOrEmpty() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrEmpty()
val buildDate = LocalDate.now().toString().replace('-', '.')

android {
    namespace = "btm.m.auraplayer"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    localProps.getProperty("ndk.dir")?.takeIf { it.isNotBlank() }?.let { dir ->
        val srcProps = file("$dir/source.properties")
        if (srcProps.isFile) {
            val props = Properties().apply { srcProps.inputStream().use(::load) }
            props.getProperty("Pkg.Revision")?.takeIf { it.isNotBlank() }?.let { ndkVersion = it }
        }
    }
    defaultConfig {
        applicationId = "btm.m.ohmymusic"
        minSdk = 33
        targetSdk = 37
        versionCode = 1030041
        versionName = "1.0.3"
        buildConfigField("String", "BUILD_DATE", "\"$buildDate\"")
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                cppFlags += ""
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    packaging {
        jniLibs {
            excludes += listOf(
                "**/libonnxruntime.so",
                "**/libonnxruntime4j_jni.so",
            )
        }
    }
}
val mochiVersion = "0.3.0"
val originalMochiAar = configurations.create("originalMochiAar") {
    isCanBeConsumed = false
    isTransitive = false
}
val compatibleMochiAar = layout.buildDirectory.file("intermediates/mochi-compat/mochi-compose.aar")
val adaptMochiColors = tasks.register("adaptMochiColors") {
    inputs.files(originalMochiAar)
    outputs.file(compatibleMochiAar)
    doLast {
        // MIUIX uses MaterialKolor 6, which moved DynamicScheme and its nested Platform.
        // Relink Mochi 0.3's references while keeping its resources and color generation intact.
        val legacyScheme = "com/materialkolor/scheme/DynamicScheme"
        val currentScheme = "com/materialkolor/dynamiccolor/DynamicScheme"
        val remapper = SimpleRemapper(
            Opcodes.ASM9,
            mapOf(legacyScheme to currentScheme, "${legacyScheme}\$Platform" to "${currentScheme}\$Platform"),
        )
        val output = compatibleMochiAar.get().asFile
        output.parentFile.mkdirs()
        ZipFile(originalMochiAar.singleFile).use { source ->
            ZipOutputStream(output.outputStream().buffered()).use { destination ->
                source.entries().asSequence().forEach { entry ->
                    destination.putNextEntry(ZipEntry(entry.name).apply { time = 0L })
                    source.getInputStream(entry).use { input ->
                        if (entry.name == "classes.jar") {
                            val patched = ByteArrayOutputStream()
                            ZipInputStream(input).use { classes ->
                                ZipOutputStream(patched).use { jar ->
                                    generateSequence { classes.nextEntry }.forEach { member ->
                                        jar.putNextEntry(ZipEntry(member.name).apply { time = 0L })
                                        val bytes = classes.readBytes()
                                        if (member.name.endsWith(".class")) {
                                            val writer = ClassWriter(0)
                                            ClassReader(bytes).accept(ClassRemapper(writer, remapper), 0)
                                            jar.write(writer.toByteArray())
                                        } else jar.write(bytes)
                                        jar.closeEntry()
                                    }
                                }
                            }
                            patched.writeTo(destination)
                        } else input.copyTo(destination)
                    }
                    destination.closeEntry()
                }
            }
        }
    }
}

dependencies {
    implementation("io.github.proify.lyricon:provider:0.1.85")
    implementation("com.github.Adonai:jaudiotagger:2.3.15")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.work:work-runtime-ktx:2.11.0")
    implementation("com.mocharealm.accompanist:lyrics-core:0.4.7")
    implementation("com.materialkolor:material-color-utilities:6.1.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.31.0")
    val miuixVersion = "0.9.5-rc03"
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-icons-symbol-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-material-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-glass-android:$miuixVersion")
    implementation("io.github.kyant0:backdrop:2.0.0")
    implementation("com.github.HaoZai000.SoftGlass:softglass:0.1.7")
    add(originalMochiAar.name, "io.github.feice11:mochi-compose:$mochiVersion@aar")
    implementation(files(compatibleMochiAar).builtBy(adaptMochiColors))
    implementation("io.github.kyant0:capsule:2.1.3")
    implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.5.2")
    implementation("io.github.feice11:mochi-icons:$mochiVersion") {
        exclude(group = "io.github.feice11", module = "mochi-compose")
    }
    implementation("io.github.kyant0:shapes:1.2.0")
    implementation("io.github.itoseo:coui:0.0.1-alpha9")
    implementation("org.jetbrains.compose.ui:ui:1.13.0-rc01")
    implementation("org.jetbrains.compose.foundation:foundation:1.13.0-rc01")
    implementation("org.jetbrains.compose.animation:animation:1.13.0-rc01")
    implementation("androidx.activity:activity-compose:1.12.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.media3:media3-exoplayer:1.9.0")
    implementation("androidx.media3:media3-session:1.9.0")
    implementation("androidx.media3:media3-datasource-okhttp:1.9.0")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.github.dokar3:quickjs-kt:1.1.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}

configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("io.github.dokar3:quickjs-kt-android"))
            .using(module("io.github.dokar3:quickjs-kt-jvm:1.1.0"))
    }
}
