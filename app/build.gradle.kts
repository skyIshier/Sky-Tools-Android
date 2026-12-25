plugins {
    id("com.android.application")
}

android {
    namespace = "com.sky.companion"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.sky.companion"
        minSdk = 26
        targetSdk = 34
        versionCode = 28
        versionName = "1.17.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    lint {
        abortOnError = false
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
