import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

// 从根工程 local.properties 读取高德地图 API Key（占位配置，不提交真实 Key）
val localProperties = Properties().apply {
    val propFile = rootProject.file("local.properties")
    if (propFile.exists()) {
        propFile.inputStream().use { load(it) }
    }
}
val amapApiKey = localProperties.getProperty("AMAP_API_KEY", "").trim()
val escapedAmapApiKey = amapApiKey
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

// 正式版签名配置：优先读取环境变量（CI/脚本注入），其次读取 local.properties；
// 开源克隆未配置私有密钥库时自动回退 debug 签名，确保他人可直接编译。
fun readSigningProp(envKey: String, localKey: String): String {
    return (System.getenv(envKey) ?: localProperties.getProperty(localKey, "")).trim()
}
val releaseStorePath = readSigningProp("ROLLCALL_KEYSTORE_FILE", "RELEASE_STORE_FILE")
val releaseStorePassword = readSigningProp("ROLLCALL_KEYSTORE_PASSWORD", "RELEASE_STORE_PASSWORD")
val releaseKeyAlias = readSigningProp("ROLLCALL_KEY_ALIAS", "RELEASE_KEY_ALIAS")
val releaseKeyPassword = readSigningProp("ROLLCALL_KEY_PASSWORD", "RELEASE_KEY_PASSWORD")
val releaseStoreFile = releaseStorePath.takeIf { it.isNotEmpty() }?.let { path ->
    val direct = file(path)
    if (direct.isAbsolute) direct else rootProject.file(path)
}
val hasReleaseSigning = releaseStoreFile != null &&
    releaseStoreFile.isFile &&
    releaseStorePassword.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPassword.isNotEmpty()

// 集中声明依赖版本，便于统一维护
val coreKtxVersion = "1.13.1"
val okhttpVersion = "4.12.0"
val coroutinesVersion = "1.8.1"
val securityCryptoVersion = "1.1.0-alpha06"
val roomVersion = "2.6.1"
val workVersion = "2.9.0"
val lifecycleVersion = "2.8.4"
val playServicesLocationVersion = "21.3.0"
val composeBomVersion = "2024.06.00"
val activityComposeVersion = "1.9.0"
val navigationComposeVersion = "2.7.7"
val webkitVersion = "1.11.0"
// 高德地图 Android 3D SDK（独立包最新稳定版 10.0.600；10.0.700+ 起官方合并为 3dmap-location-search）
val amap3dMapVersion = "10.0.600"

android {
    namespace = "cn.fzu.rollcall"
    compileSdk = 34

    defaultConfig {
        applicationId = "cn.fzu.rollcall"
        minSdk = 26
        targetSdk = 34
        versionCode = 8
        versionName = "1.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        manifestPlaceholders["AMAP_API_KEY"] = amapApiKey
        buildConfigField("String", "AMAP_API_KEY", "\"$escapedAmapApiKey\"")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // 已配置正式签名密钥库时强制使用正式签名，确保后续版本长期可覆盖升级
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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
        buildConfig = true
        compose = true
    }

    composeOptions {
        // 与根工程 Kotlin 1.9.24 严格匹配
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:$coreKtxVersion")

    // Jetpack Compose BOM 与 Material 3
    implementation(platform("androidx.compose:compose-bom:$composeBomVersion"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Compose Activity、导航与生命周期集成（显式升级 fragment 以满足 ActivityResult lint 要求）
    implementation("androidx.fragment:fragment:1.8.1")
    implementation("androidx.activity:activity-compose:$activityComposeVersion")
    implementation("androidx.navigation:navigation-compose:$navigationComposeVersion")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:$lifecycleVersion")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:$lifecycleVersion")

    // HTTP 网络客户端（连接池与 Cookie 会话管理）
    implementation("com.squareup.okhttp3:okhttp:$okhttpVersion")

    // 协程与 ViewModel
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:$coroutinesVersion")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:$lifecycleVersion")

    // 安全存储（EncryptedSharedPreferences + MasterKey）
    implementation("androidx.security:security-crypto:$securityCryptoVersion")

    // Room 签到记录持久化
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // WorkManager 后台调度
    implementation("androidx.work:work-runtime-ktx:$workVersion")

    // Google Play Services 实时定位（GPS WGS-84 → LocationProvider 内转为 GCJ-02）
    implementation("com.google.android.gms:play-services-location:$playServicesLocationVersion")

    // AndroidX WebKit（WebViewAssetLoader，用于离线加载本地校园互动地图）
    implementation("androidx.webkit:webkit:$webkitVersion")

    // 高德地图 Android 3D SDK（10.0.600），用于设置页参考位置地图选点
    implementation("com.amap.api:3dmap:$amap3dMapVersion")
}
