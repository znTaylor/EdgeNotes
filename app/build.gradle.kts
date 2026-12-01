import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

/**
 * Copies the prebuilt TipTap editor bundle from the pinned upstream submodule
 * (third_party/edgeever/apps/ios/EditorBundle) into the APK assets under `editor/`.
 * The bundle is platform neutral; the Android bridge shim is injected at load time.
 */
abstract class CopyEditorBundleTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val bundleDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fs: FileSystemOperations

    @TaskAction
    fun copyBundle() {
        val source = bundleDir.get().asFile
        require(source.resolve("index.html").isFile) {
            "Editor bundle missing at $source. Run: git submodule update --init"
        }
        fs.sync {
            from(source)
            into(outputDir.get().asFile.resolve("editor"))
        }
    }
}

val copyEditorBundle = tasks.register<CopyEditorBundleTask>("copyEditorBundle") {
    bundleDir.set(rootProject.layout.projectDirectory.dir("third_party/edgeever/apps/ios/EditorBundle"))
    outputDir.set(layout.buildDirectory.dir("generated/editorAssets"))
}

// Release signing is read from a file kept outside the repository.
// Point EDGENOTES_SIGNING_PROPERTIES at it, or create ~/.config/edgenotes/signing.properties with:
// storeFile, storePassword, keyAlias, keyPassword
val signingProps = Properties().apply {
    val path = System.getenv("EDGENOTES_SIGNING_PROPERTIES")
        ?: "${System.getProperty("user.home")}/.config/edgenotes/signing.properties"
    val file = File(path)
    if (file.isFile) file.inputStream().use { load(it) }
}

android {
    namespace = "com.nullptr.evernotes"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.zntaylor.edgenotes"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        if (signingProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = File(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // The editor HTML is ~7 MB; keep it uncompressed so it streams quickly.
        // The bundled TTF stays compressed (26 MB → ~13 MB in the APK); it is copied
        // out once on first use, see NoteFonts.
        noCompress += listOf("html", "woff2")
    }

    bundle {
        language {
            enableSplit = false
        }
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyEditorBundle, CopyEditorBundleTask::outputDir)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
