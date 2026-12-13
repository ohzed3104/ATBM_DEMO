import java.net.URI

plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

val vaultUrl = providers.gradleProperty("VAULT_BASE_URL").orElse("https://10.0.2.2:8443/").get()
val vaultUri = URI(vaultUrl)
require(vaultUri.scheme == "https" && vaultUri.host != null && vaultUri.userInfo == null &&
    vaultUri.query == null && vaultUri.fragment == null && vaultUri.path in listOf("", "/")) {
    "VAULT_BASE_URL must be an HTTPS origin"
}

android {
    namespace = "vn.kma.vault"
    compileSdk = 35
    defaultConfig {
        applicationId = "vn.kma.vault"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "VAULT_BASE_URL", "\"${vaultUrl.trimEnd('/')}/\"")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets.getByName("debug").res.srcDir(
        providers.environmentVariable("VAULT_TLS_DIR")
            .map { file("$it/android-res") }
            .orElse(rootProject.file("../demo-tls/android-res"))
    )
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }

dependencies {
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
}
