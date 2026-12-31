import java.security.MessageDigest
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val bundledNode = providers.gradleProperty("CATTV_FULL").orNull == "true"
val stableMedia3 = providers.gradleProperty("CATTV_MEDIA3_STABLE").orNull == "true"

val motionAar = providers.gradleProperty("CATTV_MOTION_AAR").orNull?.let { path ->
    require(providers.gradleProperty("CATTV_PLAY_ABI").orElse("arm64-v8a").get() == "arm64-v8a")
    val artifact = rootProject.file(path)
    val digest = MessageDigest.getInstance("SHA-256")
    artifact.inputStream().buffered().use { stream ->
        val buffer = ByteArray(65536)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    val hash = digest.digest().joinToString("") { "%02x".format(it) }
    require(hash == "2517f84df6c30faf43ff34ef51277a0500210c9411748d8a28b9beb52259349a") {
        "Unrecognized MPV motion artifact"
    }
    artifact
}

android {
    namespace = "com.github.avbox.osc"
    compileSdk = libs.versions.compileSdk.get().toInt()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = providers.gradleProperty("CATTV_APPLICATION_ID").getOrElse("com.cattv.mobile")
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        // Release workflow can override the packaged version.
        versionCode = (project.findProperty("CATTV_VERSION_CODE") as String?)?.toIntOrNull() ?: 330
        versionName = (project.findProperty("CATTV_VERSION_NAME") as String?) ?: "1.5.3"
        multiDexEnabled = true
        val defaultTmdbKey = providers.gradleProperty("CATTV_TMDB_DEFAULT_KEY")
            .orElse(providers.environmentVariable("CATTV_TMDB_DEFAULT_KEY")).orNull.orEmpty().trim()
        require(defaultTmdbKey.isEmpty() || defaultTmdbKey.matches(Regex("[0-9a-fA-F]{32}"))) {
            "CATTV_TMDB_DEFAULT_KEY must be a TMDB v3 API key"
        }
        buildConfigField("String", "TMDB_DEFAULT_KEY", "\"" + defaultTmdbKey + "\"")
        buildConfigField("boolean", "BUNDLED_NODE", bundledNode.toString())
        buildConfigField("boolean", "MOTION_EXPERIMENT", (motionAar != null).toString())
        ndk {
            abiFilters += setOf(providers.gradleProperty("CATTV_PLAY_ABI").orElse("arm64-v8a").get())
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            if (!bundledNode) excludes += "**/libnode.so"
        }
        resources {
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/beans.xml")
        }
    }

    androidResources {
        localeFilters += listOf("en", "zh", "zh-rCN", "b+zh+Hant", "zh-rTW", "zh-rHK")
    }

    sourceSets {
        getByName("main") {
            java.directories += "src/python/java"
            java.directories += if (stableMedia3) "src/media3Stable/java" else "src/media3Rc/java"
        }
    }

    signingConfigs {
        // Only create the release signing config when the complete private signing
        // material is supplied. Debug builds must never try to read a legacy JKS
        // from the repository or cast missing passwords to non-null strings.
        val releaseStorePath = project.findProperty("RELEASE_STORE_FILE") as String?
        val releaseStorePassword = project.findProperty("RELEASE_STORE_PASSWORD") as String?
        val releaseKeyAlias = project.findProperty("RELEASE_KEY_ALIAS") as String?
        val releaseKeyPassword = project.findProperty("RELEASE_KEY_PASSWORD") as String?
        val releaseStoreFile = releaseStorePath?.let { rootProject.file(it) }

        if (releaseStoreFile?.isFile == true &&
            !releaseStorePassword.isNullOrBlank() &&
            !releaseKeyAlias.isNullOrBlank() &&
            !releaseKeyPassword.isNullOrBlank()
        ) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            val compact = providers.gradleProperty("CATTV_COMPACT_DEBUG").orNull == "true"
            isDebuggable = !compact
            isMinifyEnabled = compact
            isShrinkResources = compact
            if (compact) proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "proguard-python.pro")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (providers.gradleProperty("CATTV_TEST_SIGN").orNull == "true") {
                require(defaultConfig.applicationId == "com.cattv.mobilg")
                signingConfig = signingConfigs.getByName("debug")
            } else signingConfigs.findByName("release")?.let { signingConfig = it }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "proguard-python.pro")
        }
    }
    splits {
        abi {
            isEnable = false
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
}
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("AVBox_${variant.buildType}.apk")
        }
    }
}

// Compile against the same icon subset that ships in the APK. A new icon missing
// from this list fails compilation instead of producing a missing class at runtime.
val extendedIcons = configurations.create("extendedIcons") {
    isCanBeConsumed = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.attribute,
            org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.androidJvm)
    }
}
val iconAar = extendedIcons.incoming.artifactView {
    componentFilter { it is ModuleComponentIdentifier && it.module == "material-icons-extended-android" }
}.files
val selectedMaterialIcons = tasks.register<Jar>("selectedMaterialIcons") {
    archiveFileName.set("material-icons-selected.jar")
    destinationDirectory.set(layout.buildDirectory.dir("generated/icons"))
    val trees = project.objects.newInstance<IconArchives>()
    from(iconAar.elements.map { artifacts ->
        val aar = trees.archiveOperations.zipTree(artifacts.single())
        trees.archiveOperations.zipTree(aar.matching { include("classes.jar") }.singleFile)
    })
    include("META-INF/*")
    fun icons(style: String, names: String) {
        names.split(' ').forEach { include("androidx/compose/material/icons/$style/" + it + "Kt.class") }
    }
    icons("automirrored/filled", "OpenInNew")
    icons("filled", "ChevronRight Event Fullscreen LockOpen MusicNote Pause PictureInPictureAlt")
    icons("filled", "ScreenRotation SwapHoriz Visibility VisibilityOff")
    icons("rounded", "AllInclusive AutoAwesome Bolt BubbleChart Cloud DragIndicator EmojiEvents")
    icons("rounded", "FilterDrama FilterList Folder LightMode Pets Tune VerticalAlignTop")
    includeEmptyDirs = false
}

interface IconArchives {
    @get:Inject val archiveOperations: ArchiveOperations
}

dependencies {
    api(fileTree("libs") { include("*.jar", "*.aar") })

    implementation(libs.nanohttpd)
    implementation(libs.cling.core)
    implementation(libs.cling.support)
    compileOnly(libs.cdi.api)
    compileOnly(libs.javax.inject)
    compileOnly(libs.javax.annotation.api)
    compileOnly(libs.javax.servlet.api)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.media)
    implementation(libs.okhttp)
    implementation(libs.okhttp.dnsoverhttps)
    implementation(libs.kotlinx.coroutines.android)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.okio)
    implementation(libs.gson)
    implementation(libs.autosize)
    implementation(libs.xstream) {
        exclude(group = "xmlpull", module = "xmlpull")
        exclude(group = "xpp3", module = "xpp3_min")
    }
    if (providers.gradleProperty("CATTV_PLAY_ABI").orNull == "armeabi-v7a") {
        implementation("com.tencent:mmkv:1.3.14")
    } else implementation(libs.mmkv)
    implementation(libs.danmaku.flame.master)

    if (motionAar == null) implementation(libs.mpv) else implementation(files(motionAar))
    implementation(libs.androidx.webkit)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.rtsp)
    implementation(libs.media3.datasource)
    implementation(libs.media3.datasource.rtmp)
    implementation(libs.media3.database)
    implementation(libs.media3.ui)
    implementation(libs.media3.ffmpeg.decoder)
    implementation(libs.media3.effect)
    implementation(project(":quickjs"))
    implementation(project(":pyramid"))

    implementation(libs.xx.permissions)
    implementation(libs.jsoup)
    implementation(libs.commons.io)
    implementation(libs.juniversalchardet)
    implementation(libs.zxing.core)
    implementation(libs.sardine) {
        exclude(group = "xpp3", module = "xpp3")
    }

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    extendedIcons(platform(libs.androidx.compose.bom))
    extendedIcons(libs.androidx.compose.material.icons.extended) { isTransitive = false }
    implementation(files(selectedMaterialIcons))
    implementation(libs.androidx.compose.ui.tooling.preview)
    if (providers.gradleProperty("CATTV_COMPOSE_INSPECTOR").orNull == "true") {
        debugImplementation(libs.androidx.compose.ui.tooling)
    }
    implementation(libs.coil.compose)
    implementation(libs.coil.svg)
    implementation(libs.coil.gif)
    implementation(libs.re2j)
    implementation(libs.coil.network.okhttp)
    implementation(libs.materialkolor)
    implementation(project(":libs:backdrop"))
    implementation(libs.capsule)

    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit)

    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
}

val media3Version = if (stableMedia3) libs.versions.media3Stable.get() else libs.versions.media3.get()

configurations.configureEach {
    exclude(group = "io.antmedia", module = "rtmp-client")
    resolutionStrategy.eachDependency {
        if (requested.group == "androidx.media3") useVersion(media3Version)
    }
}
