plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ---------------------------------------------------------------------------
// Versi & repo untuk fitur Auto Update.
// Workflow GitHub mengirim -PappVersionName=<tag tanpa "v"> dan
// -PgithubRepo=<owner/repo>. versionCode diturunkan otomatis dari versionName
// (2.1.0 -> 20100) sehingga selalu naik setiap kali versi naik.
// ---------------------------------------------------------------------------
val appVersionName: String =
    (project.findProperty("appVersionName") as String?)
        ?.trim()?.removePrefix("v")?.takeIf { it.isNotEmpty() } ?: "2.2.2"

val appVersionCode: Int = appVersionName.substringBefore('-')
    .split('.')
    .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    .let { p -> p.getOrElse(0) { 0 } * 10000 + p.getOrElse(1) { 0 } * 100 + p.getOrElse(2) { 0 } }

val githubRepo: String =
    (project.findProperty("githubRepo") as String?)?.trim()?.takeIf { it.isNotEmpty() }
        ?: "kuroaka899/finalmyui"

android {
    namespace = "com.jelan.gaspass"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.muui.shortlinks"
        minSdk = 26
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Ditandatangani dengan debug key supaya APK release langsung bisa diinstall
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
}
