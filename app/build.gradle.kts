import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/**
 * 版本号按构建时间派生，不手工维护：
 * - versionCode 取「距 1970 的分钟数」，天然单调递增，离 Int 上限 21.47 亿还有几十年余量；
 * - versionName 带上构建时间（如 1.0.261201.1345），装到手机上能一眼分清新旧包。
 *
 * 注意：gradle.properties 里开着 configuration cache，配置阶段读到的 System.currentTimeMillis()
 * 会被缓存复用，导致版本号不更新 —— 所以这个值必须放在能重新求值的位置，
 * 见 build.gradle.kts 里对 configuration-cache 的处理说明。
 */
val buildMoment = Date()
val autoVersionCode = (buildMoment.time / 60_000L).toInt()
val autoVersionName = "1.0." + SimpleDateFormat("yyMMdd.HHmmss", Locale.US).format(buildMoment)

android {
    namespace = "com.shiye.reader"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.shiye.reader"
        minSdk = 34
        targetSdk = 37
        versionCode = autoVersionCode
        versionName = autoVersionName
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            // 单测里会走到 android.util.Log，返回默认值而不是抛 "not mocked"
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.browser)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)

    // 扫码导入：CameraX 负责预览与取帧，ZXing core 只做纯 Java 的 QR 解码（不含 UI）
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
