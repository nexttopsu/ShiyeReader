import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/**
 * 发布签名的口令来源，按优先级取第一个有值的：
 *   1. keystore.properties（项目根目录，已在 .gitignore 里，团队本机自填）
 *   2. Gradle 参数 -PstorePassword=… -PkeyPassword=…（CI 用，不留痕迹）
 *   3. 环境变量 SHIYE_STORE_PASSWORD / SHIYE_KEY_PASSWORD
 *
 * 三处都没有就跳过签名，assembleRelease 出的是 unsigned 包 —— 能编译、装不上，
 * 总比构建脚本直接崩掉更容易看懂哪里没配。
 */
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun signingValue(propKey: String, gradleKey: String, envKey: String): String? =
    keystoreProps.getProperty(propKey)
        ?: (project.findProperty(gradleKey) as String?)
        ?: System.getenv(envKey)

val releaseStorePassword = signingValue("storePassword", "storePassword", "SHIYE_STORE_PASSWORD")
val releaseKeyPassword = signingValue("keyPassword", "keyPassword", "SHIYE_KEY_PASSWORD")

/**
 * 版本号按构建时间派生，不手工维护：
 * - versionCode 取「距 1970 的分钟数」，天然单调递增，离 Int 上限 21.47 亿还有几十年余量；
 * - versionName 带上构建时间（如 1.0.261201.1345），装到手机上能一眼分清新旧包。
 *
 * 注意：gradle.properties 里 **关掉了** configuration cache，因为配置阶段读到的
 * System.currentTimeMillis() 会被缓存复用，导致版本号不更新 —— 关掉后这个值每次构建都重新求值。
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

    val releaseStoreFile = rootProject.file(
        keystoreProps.getProperty("storeFile") ?: "keystore/shiye-release.jks"
    )
    val releaseKeyAlias = keystoreProps.getProperty("keyAlias") ?: "com.shiye.reader"
    // 口令缺一个就签不了，宁可出 unsigned 包也不要让异常堆栈埋在 Gradle 日志里
    val canSignRelease = releaseStoreFile.exists() &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()

    signingConfigs {
        if (canSignRelease) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // minSdk 34 → 不再需要 v1（JAR 签名，只服务 Android 6 及更早）。
                // v3 打开是为了以后还能做密钥轮换，否则只能在 v2 这套身份上一直签下去。
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        } else {
            logger.warn(
                "⚠ Release 未配置签名：缺 ${releaseStoreFile.relativeTo(rootProject.projectDir)} " +
                    "或口令（keystore.properties / -PstorePassword / SHIYE_STORE_PASSWORD）。" +
                    "assembleRelease 会产出未签名包，装不上。"
            )
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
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
