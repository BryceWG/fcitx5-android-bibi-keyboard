plugins {
    id("org.fcitx.fcitx5.android.lib-convention")
    id("org.fcitx.fcitx5.android.native-lib-convention")
}

android {
    namespace = "org.fcitx.fcitx5.android.lib.qingjian"

    defaultConfig {
        @Suppress("UnstableApiUsage")
        externalNativeBuild {
            cmake {
                targets(
                    "cmake",
                    "qingjian",
                )
            }
        }
    }

    prefab {
        create("cmake") {
            headerOnly = true
            headers = "src/main/cpp"
        }
        create("qingjian") {
            libraryName = "libqingjian"
        }
    }
}

dependencies {
    implementation(project(":lib:fcitx5"))
}
