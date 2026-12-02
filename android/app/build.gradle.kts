plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.dabul.custos"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.dabul.custos"
        minSdk = 29
        targetSdk = 35
        versionCode = 3
        versionName = "1.2.0"
    }
    signingConfigs {
        create("custos") {
            // CI writes the keystore from a GitHub secret; locally falls back to debug signing
            val ks = file(System.getenv("CUSTOS_KEYSTORE") ?: "none")
            if (ks.exists()) {
                storeFile = ks
                storePassword = System.getenv("CUSTOS_KS_PASS")
                keyAlias = "custos"
                keyPassword = System.getenv("CUSTOS_KS_PASS")
            }
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            val cfg = signingConfigs.getByName("custos")
            signingConfig = if (cfg.storeFile != null) cfg else signingConfigs.getByName("debug")
        }
    }
    buildFeatures { aidl = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
    sourceSets["main"].assets.srcDirs("src/main/assets", layout.buildDirectory.dir("generated/webassets"))
}

// The phone app reuses the browser extension's tested site logic and adult-domain list
val copyWeb by tasks.registering(Copy::class) {
    from("../../extension") {
        include("common.js", "sites/youtube.*", "sites/instagram.*", "sites/facebook.*", "sites/x.*", "sites/music.js", "ui.css", "options.html", "options.js", "rules/domains.txt", "icons/128.png")
    }
    into(layout.buildDirectory.dir("generated/webassets/web"))
}
tasks.named("preBuild") { dependsOn(copyWeb) }

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.webkit:webkit:1.12.1")
    // Shizuku: lets the app run its Chrome injector as the system "shell" user (set up once over wireless debugging)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
