import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// 金鑰來源：local.properties（已在 .gitignore；由 scripts/tdx-local-properties.ps1 從 Windows 認證管理員寫入）。
// 用 -Ptdx.embed=false 建置可產生不含任何金鑰的 APK（例如要上傳到雲端時）。
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val embedKeys = (project.findProperty("tdx.embed") as String?)?.toBoolean() ?: true

// 模擬器實測用（避免和手機搶同一把金鑰的每分鐘 5 次配額），見 docs/TDX-setup.md「開發與測試規則」：
//   -Ptdx.mock=true        強制使用離線示範資料
//   -Ptdx.fake=429         假 TDX：所有 API 回 429（不連網）
//   -Ptdx.fake=replay      假 TDX：回放內建／錄好的資料（不連網），可用 logcat TdxCalls 數呼叫次數
//   -Ptdx.fake=500|html|offline|slow  假 TDX 錯誤情境（伺服器錯誤、維護網頁、離線、即時動態慢 20 秒）
val forceMock = (project.findProperty("tdx.mock") as String?)?.toBoolean() ?: false
val fakeMode = (project.findProperty("tdx.fake") as String?)?.trim().orEmpty()
require(fakeMode in listOf("", "429", "replay", "500", "html", "offline", "slow")) { "tdx.fake 只能是 429、replay、500、html、offline 或 slow" }
fun secretField(name: String): String {
    val v = if (embedKeys) localProps.getProperty(name, "").trim() else ""
    return "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

android {
    namespace = "dev.railpal"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.railpal"
        minSdk = 28
        targetSdk = 36
        // 每次出 APK 都要加：自動更新靠 versionCode 判斷新舊
        versionCode = 4
        versionName = "0.4.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "TDX_CLIENT_ID", secretField("TDX_CLIENT_ID"))
        buildConfigField("String", "TDX_CLIENT_SECRET", secretField("TDX_CLIENT_SECRET"))
        buildConfigField("boolean", "TDX_FORCE_MOCK", "false")
        buildConfigField("String", "TDX_FAKE", "\"\"")
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "TDX_FORCE_MOCK", forceMock.toString())
            buildConfigField("String", "TDX_FAKE", "\"$fakeMode\"")
        }
        release {
            isMinifyEnabled = false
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
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.10.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.9.5")

    implementation("androidx.room:room-runtime:2.8.3")
    implementation("androidx.room:room-ktx:2.8.3")
    ksp("androidx.room:room-compiler:2.8.3")
    implementation("androidx.work:work-runtime-ktx:2.11.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    // Room 遷移 SQL 在 JVM 上用真的 SQLite 驗證
    testImplementation("org.xerial:sqlite-jdbc:3.47.1.0")
    // 小工具實際畫出來檢查有沒有被切掉（要接模擬器）
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
