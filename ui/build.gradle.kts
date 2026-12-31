plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Compose client (data layer + all screens). The single UI source; the
// standalone UI repo is no longer maintained. It never starts the kernel or a process.
android {
    namespace = "com.a2heng.androc.ui"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        minSdk = 26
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
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
}

dependencies {
    // The UI only knows how to talk to a RuntimeConnection; it never imports
    // the kernel or starts a process.
    api(project(":contracts"))


    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.20.0")
    // theme 里引用了 Theme.SplashScreen，必须暴露给宿主（Androc）一起合并资源
    api("androidx.core:core-splashscreen:1.2.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.navigationevent:navigationevent-compose:1.2.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")

    // Miuix：整套 UI 组件库（Android 产物）。
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.5-rc06")
    implementation("top.yukonga.miuix.kmp:miuix-icons-symbol-android:0.9.5-rc06")

    implementation("org.connectbot:termlib:0.4.0")

    // 图片缩放手势（双指缩放 / 双击 / 边界回弹）直接用 Telephoto，
    // 比自己写 TransformableState 手感好得多，图片和文件预览共用。
    implementation("me.saket.telephoto:zoomable:1.0.0-alpha02")

    // 音视频预览用 Media3 ExoPlayer（缓冲、拖动、倍速、错误回传都比系统 VideoView 完整）。
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-ui:1.11.2")

    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    // 远程配对二维码：CameraX 取景 + ZXing 纯 Java 解码（不引入 ML Kit / Play 服务）。
    implementation("androidx.camera:camera-core:1.7.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("com.google.zxing:core:3.6.0")

    testImplementation("junit:junit:4.13.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
