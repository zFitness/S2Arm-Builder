// The phone app: nx2android's porter, running on the phone itself.
//
// The app is a shell: it unpacks the environment (the rootfs from the nixport payload, the toolchain and the
// tool's own tree) into its files folder, and runs the porter inside it. The UI is Android's own.
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    // The Compose compiler: from Kotlin 2.0 it is a plugin of its own
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

// The payload (the environment in one archive, the driver) is built by packaging/android-apk/build_assets.py and
// staged outside the source tree: it is a few hundred megabytes and not committed. The working tree the build
// stages the tool's tree in is .cache/assets; what goes into the APK is .cache/apk-assets.
val assetsDir = rootProject.layout.projectDirectory.dir("../packaging/android-apk/.cache/apk-assets")

// The Vulkan driver loader (libadrenotools.so), built by packaging/android-apk/build_adrenotools.py and staged
// outside the source tree as well. It is the app's own native library: the host dlopens it by name, and the
// Android linker looks a bare name up in LD_LIBRARY_PATH, in the caller's DT_RUNPATH and in the namespace's
// default library paths — the app's native library folder is the only one of those the app controls.
val jniLibsDir = rootProject.layout.projectDirectory.dir("../packaging/android-apk/.cache/jniLibs")

// The app's own signing key: s2a-builder ships as an APK from the project's releases and installs over
// the build before it, so every build carries the machine's debug key (the same key the single-page
// s2a-builder was signed with — an update whose signature differs is refused by Android). Upstream's
// own keystore (~/.android/nx2android.keystore) is deliberately NOT used here: this app's identity is
// com.s2arm.builder, and its installed base is signed with the debug key.

// 内置 GPU 驱动（gpu-driver-select，拍板 D2）：StevenMXZ/Adreno-Tools-Drivers v39 的两个 zip
// （Gen8 必带 + v27.0.0-R2 覆盖非 Gen8 Adreno；Gen8_Patched 不带）。zip 不进 git（仓库规矩：
// 资源包不进仓库）——构建期按固定 release URL 下载到 gitignore 的 .cache/gpu-drivers/，校验
// sha256 与字节数（release 清单钉死），再拷进生成的 assets 目录。缺缓存且离线时构建失败并
// 说人话（给出手动放置的路径）；CI / 离线机器可预置缓存。
val gpuDriverCache = rootProject.layout.projectDirectory.dir(".cache/gpu-drivers")
val gpuDriverAssets = layout.buildDirectory.dir("generated/gpuDrivers")

data class GpuDriverZip(val url: String, val bytes: Long, val sha256: String)
val gpuDriverZips: Map<String, GpuDriverZip> = mapOf(
    "Turnip_Gen8_V39.zip" to GpuDriverZip(
        "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/download/v39/Turnip_Gen8_V39.zip",
        2_668_050L, "572e415c11b636ea2a4c4968c60a9b24e459302549c8ea38e814dbd07e40654d"),
    "Turnip_v27.0.0-R2.zip" to GpuDriverZip(
        "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/download/v39/Turnip_v27.0.0-R2.zip",
        2_663_719L, "8d30be022582d0c03b1918c019540491d00439e14e9e5e1359fe0bb19004f781"),
)

fun sha256Of(f: File): String =
    MessageDigest.getInstance("SHA-256").digest(f.readBytes())
        .joinToString("") { "%02x".format(it) }

val downloadGpuDrivers by tasks.registering {
    val cacheDir = gpuDriverCache.asFile
    val outDir = gpuDriverAssets.get().asFile.resolve("gpu-drivers")
    outputs.dir(outDir)
    doLast {
        outDir.mkdirs(); cacheDir.mkdirs()
        gpuDriverZips.forEach { (name, src) ->
            fun healthy(f: File) = f.isFile && f.length() == src.bytes && sha256Of(f) == src.sha256
            val cached = File(cacheDir, name)
            if (!healthy(cached)) {
                if (cached.exists()) cached.delete()
                val tmp = File(cacheDir, "$name.part")
                try {
                    val conn = URI.create(src.url).toURL().openConnection() as HttpURLConnection
                    conn.connectTimeout = 15000
                    conn.readTimeout = 120000
                    conn.instanceFollowRedirects = true
                    conn.inputStream.use { input ->
                        tmp.outputStream().use { input.copyTo(it) }
                    }
                } catch (e: Exception) {
                    throw GradleException(
                        "内置 GPU 驱动（$name）下载失败：${e.message}\n" +
                        "它要打进 APK 的 assets（选择页的「内置驱动」）。联网重跑一次即可；\n" +
                        "或手动下载 ${src.url}\n" +
                        "放到 ${File(cacheDir, name)}（校验：sha256=${src.sha256}，${src.bytes} 字节）。")
                }
                check(healthy(tmp)) { "$name 下载的内容与 v39 release 对不上（sha256 / 大小不符），删掉 $tmp 重跑" }
                if (!tmp.renameTo(cached)) throw GradleException("无法把 $tmp 移到 $cached")
            }
            val out = File(outDir, name)
            if (!healthy(out)) {
                out.parentFile.mkdirs()
                cached.copyTo(out, overwrite = true)
            }
        }
    }
}
tasks.named("preBuild").configure { dependsOn(downloadGpuDrivers) }

// The overlay's pixel font (the pause menu and the frame-rate counter draw with it): an app asset,
// not payload. A -PnoPayload quick build needs it just the same - without it the overlay falls back
// to Latin-1 and every Chinese/Japanese/Korean label comes out as a box. Full builds get the same
// file from the payload's assets (build_assets.py), so this directory is wired in only for noPayload.
val overlayFontAssets = layout.buildDirectory.dir("generated/overlayFont")
val copyOverlayFont by tasks.registering(Copy::class) {
    val fontDir = rootProject.file("../nxnative/dm/third_party/fusion-pixel-font")
    from(fontDir.resolve("fusion-pixel-12px-proportional-zh_tw.nxpf")) { rename { "ui.bin" } }
    from(fontDir) { include("**/*.txt") }   // the font's licenses ride along
    into(overlayFontAssets.get().asFile.resolve("font"))
}

tasks.named("preBuild").configure { dependsOn(copyOverlayFont) }

android {
    namespace = "com.nx.android"
    compileSdk = 37

    defaultConfig {
        // rebrand-s2arm-builder（2026-12-05 拍板）：com.s2a.builder → com.s2arm.builder。旧包与新包
        // 互斥、数据不迁移（一台设备、零外部用户、数据可再生——现在改是最便宜时机）；升级设备卸旧
        // 装新，旧包私有目录（keys / payload 缓存 / 台账）随卸载丢弃，首启按全新安装走引导。
        // 内部代码包名 com.nx.android 不动；FileProvider / DocumentsProvider authority 是
        // ${applicationId}.* 自动跟随。
        applicationId = "com.s2arm.builder"
        minSdk = 26
        // SDK 29 from the platform enforces W^X for app data: the guest programs under files/rootfs could not
        // be exec'd at all. The app is not on Google Play (it ships as an APK from the project's releases).
        targetSdk = 28
        // The version the release's tag carries, without the "v": v0.3.0-alpha02 -> 0.3.0-alpha02. The update
        // check compares the two, so the app can tell which release is newer than the one running.
        // gpu-driver-select 收尾（release-channels design「版本方案」）：builder 定版跟随载荷 v0.7.0，
        // 0.4.1-alpha06（上游搬运时代的版本线）到此为止。
        versionCode = 29
        versionName = "0.7.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    sourceSets {
        getByName("main") {
            // The payload (the environment in one archive, the driver): built by packaging/android-apk/build_assets.py.
            // -PnoPayload leaves it out: a quick build of the app itself, for a phone that already has the
            // environment unpacked (the unpacked tree is in the app's own folder, so it survives the update).
            if (!project.hasProperty("noPayload") && assetsDir.asFile.exists()) {
                assets.directories.add(assetsDir.asFile.absolutePath)
            } else {
                // noPayload leaves the payload out, not the app: the overlay font stays (see above)
                assets.srcDir(overlayFontAssets.get().asFile)
            }
            // The Vulkan driver loader, in the app's own native library folder: the host dlopens it by name and
            // that folder is where the linker looks (jniLibs.useLegacyPackaging keeps it extracted there).
            if (jniLibsDir.asFile.exists()) {
                jniLibs.srcDir(jniLibsDir.asFile.absolutePath)
            }
            // 内置 GPU 驱动的 zip（downloadGpuDrivers 产出，见文件头）：assets/gpu-drivers/<zip>，
            // 选择页一键安装时从 assets 解包（无网也能装）
            assets.srcDir(gpuDriverAssets.get().asFile.absolutePath)
        }
    }

    // The payload is big: no compression of the assets that are already compressed (the environment's archive),
    // and the whole thing is a single big blob the app unpacks on the first start.
    androidResources {
        noCompress += listOf("gz", "so", "zip", "pkg")
    }
    packaging {
        jniLibs.useLegacyPackaging = true
    }

    lint {
        // targetSdk = 28 is deliberate: SDK 29 and later enforce W^X for app data, and the guest programs
        // under files/rootfs could not be exec'd at all. This check only says the target is old - it is
        // not an error here, and it is the one check that stands between the tree and a release build.
        disable += "ExpiredTargetSdkVersion"
    }

    // The screen is Jetpack Compose (Material 3).
    buildFeatures {
        compose = true
        buildConfig = true
        // gpu-driver-select：UserService 的 AIDL（IDriverFileOps）要生成 stub
        aidl = true
    }

    buildTypes {
        // The machine's debug key (see the note at the top): the installed com.s2arm.builder base is signed
        // with it, so an update installs over it. The app is not on Google Play.
        getByName("debug") { signingConfig = signingConfigs.getByName("debug") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // the app's own network stack is the platform's (HttpURLConnection): the agent's engine runs in
    // the guest, not in this process, so there is no HTTP client here
    configurations.all {
        // The MCP SDK 0.17.x ships the io.modelcontextprotocol.json package in both mcp-core and mcp-json;
        // the assistant never speaks MCP on the phone, so one of the twins simply goes.
        exclude(group = "io.modelcontextprotocol.sdk", module = "mcp-json")
    }

    dependencies {
        implementation(platform("androidx.compose:compose-bom:2026.09.00"))
        implementation("androidx.compose.ui:ui")
        implementation("androidx.compose.ui:ui-tooling-preview")
        // The preview runtime: the IDE's Compose Preview renders the @Preview functions with it (debug only,
        // it never goes into the APK)
        debugImplementation("androidx.compose.ui:ui-tooling")
        implementation("androidx.compose.material3:material3")
        implementation("androidx.compose.material:material-icons-extended")
        // the assistant's answers are markdown (ADR-009): full renderer — tables, links, nested lists
        implementation("com.mikepenz:multiplatform-markdown-renderer-m3:0.46.0")
        implementation("com.mikepenz:multiplatform-markdown-renderer-coil3:0.46.0")
        // the agent drawer's frosted glass (磨砂): the page behind is captured and blurred (API 31+,
        // older devices fall back to the solid tint)
        implementation("dev.chrisbanes.haze:haze:2.1.0")
        implementation("dev.chrisbanes.haze:haze-blur:2.1.0")
        implementation("androidx.activity:activity-compose:1.13.0")
        // keep these at the version the runtime graph resolves anyway: androidx.core 1.19 brings
        // lifecycle 2.11 in through the family's atomic group constraint, and the compile classpath
        // has to follow. It has to: 2.11 turned ViewModelStore.put's key from String into Object, so
        // a test compiled against 2.9 died with NoSuchMethodError against the 2.11 runtime
        implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
        implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
        implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
        implementation("androidx.hilt:hilt-lifecycle-viewmodel-compose:1.3.0")
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
        implementation("com.google.dagger:hilt-android:2.60.1")
        ksp("com.google.dagger:hilt-compiler:2.60.1")
        // adb's wireless debugging pairing needs the TLS session's keying material, which the
        // platform's Conscrypt does not export: the app pairs with itself to switch off Android's
        // child-process limit (data/PhantomFix.kt)
        implementation("org.conscrypt:conscrypt-android:2.7.0")
        // GPU 驱动写入通道（gpu-driver-select）：Shizuku UserService 以 shell uid 跑本 app 自己的
        // AIDL 文件操作，写通用 App（org.s2arm.android）的 Android/data 外部目录。provider 负责
        // 自动初始化（manifest 里 ShizukuProvider）；Sui（root 玩家的 Magisk 模块）由 api 里的
        // rikka.sui.Sui 支持装了即用。两件都在 Maven Central，无需新增仓库。
        implementation("dev.rikka.shizuku:api:13.1.5")
        implementation("dev.rikka.shizuku:provider:13.1.5")
        testImplementation("junit:junit:4.13.2")
        testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
        // the porter's progress events and the data pack's manifest are JSON: the JVM tests parse them with
        // the real org.json (the android.jar the tests run against only has the stubs)
        testImplementation("org.json:json:20240303")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // AgentScope rides on OkHttp 5, whose -jvm and -android modules both carry the same native-image
        // descriptors (and the framework's server-side jars carry more desktop-only metadata): none of it
        // belongs in an APK.
        resources {
            excludes += "META-INF/native-image/**"
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
            excludes += "META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// The one boundary the build enforces: the ":play" process's liveness is the ledger's own fact
// (appstate/PlayerState.kt). The launch gate, the busy checks and the crash detection all ask the ledger,
// and no other file scans the process itself. data/Player.kt holds the scan; appstate/PlayerState.kt is the
// one consumer.
//
// The package directions in docs/ARCHITECTURE.md (domain/ stays free of Android, Compose, data/ and
// feature/; feature/ reaches for data/ through domain contracts) are design rules kept by review, not by
// the build.
val checkArchitectureBoundaries by tasks.registering {
    group = "verification"
    description = "Checks that only the player ledger asks whether the :play process is alive."
    doLast {
        val sourceRoot = file("src/main/java/com/nx/android")
        val processAliveAllowed = setOf("data/Player.kt", "appstate/PlayerState.kt")
        val processAliveViolations = sourceRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filterNot { it.relativeTo(sourceRoot).path in processAliveAllowed }
            .flatMap { source ->
                source.readLines().mapIndexedNotNull { index, line ->
                    if ("playProcessAlive" in line) "${source.relativeTo(sourceRoot)}:${index + 1}: $line" else null
                }
            }.toList()

        check(processAliveViolations.isEmpty()) {
            "Only the ledger (appstate/PlayerState.kt) may ask whether the :play process is alive:\n${processAliveViolations.joinToString("\n")}"
        }
    }
}

tasks.named("check") { dependsOn(checkArchitectureBoundaries) }
