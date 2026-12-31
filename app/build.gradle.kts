plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.shier.skytools"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.shier.skytools"
        minSdk = 26
        targetSdk = 34
        versionCode = 114
        versionName = "1.31.31"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        jniLibs {
            // libvkbd.so 是可执行文件而非共享库，必须解压到 nativeLibraryDir 供 Shizuku exec
            useLegacyPackaging = true
            keepDebugSymbols.add("**/libvkbd.so")
        }
    }
}

dependencies {
    implementation(files("libs/zxing-core-3.5.2.jar"))
    implementation(files("libs/shizuku-api-13.1.5.jar", "libs/shizuku-aidl-13.1.5.jar", "libs/shizuku-shared-13.1.5.jar", "libs/shizuku-provider-13.1.5.jar"))
}
