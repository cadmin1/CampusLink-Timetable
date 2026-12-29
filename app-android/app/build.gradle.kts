import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {

// Supabase 云同步配置。写在 local.properties（不进 Git）。
// 没配也能编译安装 —— 此时同步入口仅本地可用，联网功能停用。
fun readLocalProp(key: String): String {
    val f = rootProject.file("local.properties")
    if (!f.exists()) return ""
    val props = Properties()
    f.inputStream().use { props.load(it) }
    return props.getProperty(key, "")
}

val supabaseUrl: String = readLocalProp("SUPABASE_URL")
val supabaseAnonKey: String = readLocalProp("SUPABASE_ANON_KEY")

// AI 代理的根地址。
//
// 不能复用 API_BASE_URL：那个地址末尾带 `/api/v1`，而 AI 代理挂在
// Release 签名（keystore 与口令绝不进 Git）。
//
// 签名配置优先级：
// 1. `oppo-keystore.properties`（OPPO 上架专属密钥，独立文件，存在时优先生效）
// 2. `local.properties` 里的 KEYSTORE_FILE / KEYSTORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD
//
// 变量名故意带 release 前缀：signingConfig 块里 keyAlias/keyPassword
// 是同名属性，同名局部变量会被解析到接收者上，赋出 null。
fun readPropFrom(file: java.io.File, key: String): String {
    if (!file.exists()) return ""
    val p = Properties()
    file.inputStream().use { p.load(it) }
    return p.getProperty(key, "")
}
val oppoPropsFile = rootProject.file("oppo-keystore.properties")
fun readSignProp(key: String): String =
    if (oppoPropsFile.exists()) readPropFrom(oppoPropsFile, key) else readLocalProp(key)

val releaseStoreFile: String = readSignProp("KEYSTORE_FILE")
val releaseStorePassword: String = readSignProp("KEYSTORE_PASSWORD")
val releaseKeyAlias: String = readSignProp("KEY_ALIAS")
val releaseKeyPassword: String = readSignProp("KEY_PASSWORD")
val hasReleaseSigning = releaseStoreFile.isNotBlank() &&
    releaseStorePassword.isNotBlank() && releaseKeyAlias.isNotBlank()
    namespace = "cn.campuslink.app"
    compileSdk = 35

    // 必须显式指定：AGP 默认想拉 build-tools 34.0.0，而 dl.google.com 被阻断，
    // 本地只装了 35.0.1。
    buildToolsVersion = "35.0.1"

    defaultConfig {
        // NO课表 · OPPO 上架专属包名
        applicationId = "com.nokebiao.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // 后端地址。模拟器访问宿主机用 10.0.2.2
        buildConfigField("String", "API_BASE_URL", "\"http://10.0.2.2:3000/api/v1\"")
        // 云同步（Supabase）。空字符串 = 未配置，同步功能停用
        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"$supabaseAnonKey\"")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                val sf = releaseStoreFile
                storeFile = if (File(sf).isAbsolute) File(sf) else rootProject.file(sf)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // 同时启用 v1 + v2：Android 7+ 走 v2 全包校验，部分商店后台检测工具仍用 jarsigner 查 v1
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            buildConfigField("String", "API_BASE_URL", "\"http://10.0.2.2:3000/api/v1\"")
            buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"$supabaseAnonKey\"")
        }
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // 生产地址待部署后填入
            buildConfigField("String", "API_BASE_URL", "\"https://api.example.edu/api/v1\"")
            buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"$supabaseAnonKey\"")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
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
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.jsoup)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // 导入解析等纯逻辑用 JVM 单元测试验证，不需要模拟器。
    // 解析器是"数据看着有值、其实全错"的高危区，必须有测试兜着。
    testImplementation(libs.junit)
    testImplementation(libs.json)
    // 迁移测试用：在 JVM 上跑真实的 SQLite，验证用户升级后课表还在
    testImplementation(libs.sqlite.jdbc)
}
