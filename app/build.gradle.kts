import java.util.Properties

plugins { id("com.android.application") }

val distribution =
    Properties().apply {
        providers.environmentVariable("TAILADB_SIGNING_PROPERTIES").orNull?.let { path ->
            file(path).inputStream().use { load(it) }
            for (key in listOf("storeFile", "storePassword", "keyAlias", "keyPassword")) check(
                !getProperty(key).isNullOrBlank(),
            ) {
                "Missing release signing property: $key"
            }
        }
    }

android {
    namespace = "net.ryuya_dev.tailadb"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"
    ndkVersion = "30.0.16248370"
    defaultConfig {
        applicationId = "net.ryuya_dev.tailadb"
        minSdk = 36
        targetSdk = 37
        versionCode = 30
        versionName = "0.2.28"
        ndk {
            // 64bit arm64-v8a 実機専用のため x86_64 バイナリを除外して APK を軽量化
            abiFilters += "arm64-v8a"
        }
    }
    androidResources {
        // 対応ロケール（英語・日本語）のみ保持し依存ライブラリの不要翻訳を除外
        localeFilters += listOf("en", "ja")
    }
    dependenciesInfo {
        // Play ストア向け依存メタデータを APK / Bundle に含めない
        includeInApk = false
        includeInBundle = false
    }
    signingConfigs {
        if (!distribution.isEmpty)
            create("distribution") {
                storeFile = file(distribution.getProperty("storeFile"))
                storePassword = distribution.getProperty("storePassword")
                keyAlias = distribution.getProperty("keyAlias")
                keyPassword = distribution.getProperty("keyPassword")
            }
    }
    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            vcsInfo { include = false }
            signingConfig = signingConfigs.findByName("distribution")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs {
            // nativeLibraryDir へ展開した libtailadb_*.so 実行バイナリを直接起動するため必須維持
            useLegacyPackaging = true
        }
        resources {
            // 実行時に不要なビルド・ライブラリメタデータのみ除外（assets/** は維持）
            excludes +=
                listOf(
                    "DebugProbesKt.bin",
                    "kotlin/**",
                    "META-INF/*.version",
                    "META-INF/androidx/**",
                    "META-INF/services/kotlinx.*",
                    "META-INF/LICENSE*",
                    "META-INF/NOTICE*",
                    "META-INF/*.kotlin_module",
                )
        }
    }
    lint { abortOnError = true }
}

dependencies {
    implementation("com.google.android.material:material:1.14.0")
    testImplementation("junit:junit:4.13.2")
}

val nativeOutput = layout.buildDirectory.dir("generated/nativeLibs")

android.sourceSets.getByName("main").jniLibs.directories.add(nativeOutput.get().asFile.absolutePath)

val nativeSdk = androidComponents.sdkComponents.sdkDirectory
val compileNative =
    tasks.register<Exec>("compileTailAdbNative") {
        inputs.dir(rootProject.file("native"))
        inputs.file(rootProject.file("tools/build-native.sh"))
        outputs.dir(nativeOutput)
        workingDir = rootProject.projectDir
        doFirst {
            commandLine(
                "bash",
                "tools/build-native.sh",
                nativeSdk.get().asFile.resolve("ndk/30.0.16248370").absolutePath,
                nativeOutput.get().asFile.absolutePath,
            )
        }
    }

tasks.named("preBuild").configure { dependsOn(compileNative) }

val exportRuntimeComponents =
    tasks.register("exportRuntimeComponents") {
        doLast {
            val items =
                configurations
                    .getByName("releaseRuntimeClasspath")
                    .resolvedConfiguration
                    .resolvedArtifacts
                    .map { it.moduleVersion.id.toString() }
                    .toSortedSet()
            val out = layout.buildDirectory.file("runtime-components.txt").get().asFile
            out.parentFile.mkdirs()
            out.writeText(items.joinToString("\n") + "\n")
        }
    }
val licenseOutput = layout.buildDirectory.dir("generated/licenseAssets")

android.sourceSets.getByName("main").assets.directories.add(licenseOutput.get().asFile.absolutePath)

val generateLicenses =
    tasks.register("generateLicenses") {
        dependsOn(exportRuntimeComponents)
        inputs.dir(rootProject.file("third_party"))
        inputs.file(rootProject.file("LICENSE"))
        inputs.file(layout.buildDirectory.file("runtime-components.txt"))
        outputs.dir(licenseOutput)
        doLast {
            val rows =
                rootProject
                    .file("third_party/components.tsv")
                    .readLines()
                    .filter { it.isNotBlank() && !it.startsWith("#") }
                    .map { it.split('\t') }
            val actual =
                layout.buildDirectory
                    .file("runtime-components.txt")
                    .get()
                    .asFile
                    .readLines()
                    .filter { it.isNotBlank() }
                    .toSet()
            check(actual == rows.map { it[0] }.toSet()) {
                "Review dependency licenses before building"
            }
            val text = buildString {
                append(rootProject.file("LICENSE").readText())
                append(
                    "\n\nThird-party runtime dependencies, including transitive dependencies\n\n",
                )
                for (row in rows) append(row.joinToString("\n") + "\n\n")
                for (name in rows.map { it[2] }.distinct()) {
                    append("\n===== $name =====\n\n")
                    append(rootProject.file("third_party/$name").readText())
                }
            }
            licenseOutput.get().asFile.mkdirs()
            licenseOutput.get().file("LICENSES.txt").asFile.writeText(text)
        }
    }

tasks.named("preBuild").configure { dependsOn(generateLicenses) }
