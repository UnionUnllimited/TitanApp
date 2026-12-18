plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

fun prop(name: String): String = providers.gradleProperty(name).get()

// In-app updates: https://storage.yandexcloud.net/<bucket>, set by CI from the YC_S3_BUCKET variable
// (.github/workflows/android.yml). Empty: this build has no update source and says so.
val updatesUrl: String = providers.environmentVariable("TITAN_UPDATES_URL").orNull?.trim()?.trimEnd('/').orEmpty()
require(updatesUrl.isEmpty() || Regex("""https://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[A-Za-z0-9._~-]+)*""").matches(updatesUrl)) {
    "TITAN_UPDATES_URL must be an https URL like https://storage.yandexcloud.net/<bucket>"
}

/** The privacy policy the app shows (Настройки, О приложении): docs/PRIVACY-ANDROID.md as it is. */
abstract class PrivacyPolicyAsset : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val policy: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        policy.get().asFile.copyTo(File(out, "privacy-android.md"))
    }
}

android {
    namespace = "com.titanvps.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.titanvps.app"
        minSdk = 26
        targetSdk = 36
        // CI run number, so every build is an update over the previous one.
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "0.1.$build"

        buildConfigField("String", "SUB_HOSTS", "\"${prop("titan.subHosts")}\"")
        buildConfigField("String", "SUB_MIRRORS", "\"${prop("titan.subMirrors")}\"")
        buildConfigField("String", "TELEGRAM_URL", "\"${prop("titan.telegramUrl")}\"")
        buildConfigField("String", "UPDATES_URL", "\"$updatesUrl\"")
        manifestPlaceholders["appLinkHost"] = prop("titan.appLinkHost")
        manifestPlaceholders["extraAppLinkHost"] = prop("titan.extraAppLinkHost")
    }

    // One key for every build (CI runners otherwise sign with a random debug key, and
    // Android refuses to install a new build over the old one).
    // TODO: before a public release, move the keystore and passwords to CI secrets.
    signingConfigs {
        create("titan") {
            storeFile = file("titan.keystore")
            storePassword = "titanvps"
            keyAlias = "titan"
            keyPassword = "titanvps"
        }
    }

    // A separate APK per CPU type instead of one with every libXray copy.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            // Universal APK too: installs on any phone when unsure which one to pick.
            isUniversalApk = true
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("titan")
        }
        release {
            signingConfig = signingConfigs.getByName("titan")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

    packaging {
        // Compressed native libs: the APK is far smaller to download (libXray is ~3x
        // compressible); only the phone's own ABI gets extracted on install.
        jniLibs.useLegacyPackaging = true
        // Naive / Mieru clients are executables, not libraries: package them as they are.
        jniLibs.keepDebugSymbols += setOf("**/libnaive.so", "**/libmieru.so", "**/libsingbox.so")
    }
}

kotlin {
    jvmToolchain(17)
}

androidComponents {
    onVariants { variant ->
        val task = tasks.register<PrivacyPolicyAsset>("${variant.name}PrivacyPolicyAsset") {
            policy.set(rootProject.layout.projectDirectory.file("docs/PRIVACY-ANDROID.md"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, PrivacyPolicyAsset::outputDir)
    }
}

dependencies {
    // Built by scripts/build-libxray.sh
    implementation(files("libs/libXray.aar"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation("com.google.zxing:core:3.5.4")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    // Real org.json for JVM unit tests (android.jar only has stubs).
    testImplementation(libs.json)
}
