plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

import java.io.File
import java.util.Base64

android {
    namespace = "com.murad.nexakeyboard"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.murad.nexakeyboard"
        minSdk = 24
        targetSdk = 34
        versionCode = 155
        versionName = "2.10.36"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    // v2.9.2 — Gemini Live WebSocket: OkHttp (SVW-ও এটাই ব্যবহার করে)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}

// Launcher icon: the PNG cannot be pushed to GitHub as a binary, so the
// icon is stored as Base64 text in app/icon.png.b64 and decoded into the
// mipmap folders when this script is evaluated — i.e. before ANY build task
// (including resource merging) runs, so @mipmap/ic_launcher always resolves.
// (The earlier approach — a decodeLauncherIcon task hooked into preBuild —
// left the timing to the task graph; build #5 still failed with the icon
// resource missing, so the decode now happens at configuration time.)
run {
    val b64File = file("icon.png.b64")
    if (b64File.exists()) {
        val bytes = Base64.getMimeDecoder()
            .decode(b64File.readText().replace("\\s".toRegex(), ""))
        val densities = listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")
        for (d in densities) {
            val dir = file("src/main/res/mipmap-$d")
            dir.mkdirs()
            File(dir, "ic_launcher.png").writeBytes(bytes)
        }
        println("launcher icon: decoded icon.png.b64 for ${densities.size} densities")
    } else {
        println("launcher icon: icon.png.b64 not found, skipping")
    }
}

// Keypress sounds (v2.10.15): the WAVs cannot be pushed to GitHub as
// binaries, so each is stored as Base64 text (app/key_<name>.wav.b64)
// and decoded into res/raw when this script is evaluated — i.e. before
// ANY build task (including resource merging) runs, so R.raw.key_*
// always resolves. (Same pattern as the launcher icon above.)
// v2.10.14's single key_click.wav is gone entirely — Murad found it
// harsh; the picker below offers 4 soft sounds instead.
run {
    for (name in listOf("key_soft", "key_gentle", "key_typewriter", "key_pop")) {
        val b64File = file("$name.wav.b64")
        if (b64File.exists()) {
            val bytes = Base64.getMimeDecoder()
                .decode(b64File.readText().replace("\\s".toRegex(), ""))
            val dir = file("src/main/res/raw")
            dir.mkdirs()
            File(dir, "$name.wav").writeBytes(bytes)
            println("keypress sound: decoded $name.wav.b64 (${bytes.size} bytes)")
        } else {
            println("keypress sound: $name.wav.b64 not found, skipping")
        }
    }
}
