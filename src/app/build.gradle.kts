import java.time.LocalDate
import java.util.Properties

plugins {
    id("com.android.application")
}

// ─────────────────────────────────────────────────────────────────────────────
// 자동 버전
//
// 상태는 versioninfo.properties 에 두고 커밋한다. 실제 빌드 태스크(assemble* / bundle* /
// install* / build)를 돌릴 때만 값을 올리므로 IDE 동기화나 clean 으로는 파일이 바뀌지 않는다.
//
//   versionCode = VERSION_CODE          릴리스 빌드마다 +1 (스토어 업데이트 비교용)
//   versionName = 2.0.0_G11.3
//                 │     ││└ 이번 달 릴리스 횟수 (36진수 한 자리: 0-9, A-Z)
//                 │     │└─ 월 (1-9, A=10, B=11, C=12)
//                 │     └── 연도 (A=2021 … G=2027)
//                 └──────── VERSION_HEADER (손으로 올리거나, 횟수가 Z 를 넘으면
//                              끝자리가 자동으로 +1: 2.0.0_G1Z 다음은 2.0.1_G11)
//                 끝의 .3 은 마지막 릴리스 이후 빌드 횟수 (릴리스하면 0 으로 돌아감)
//
// 설정 캐시가 켜져 있어도 동작한다: 이 파일을 구성 단계에서 읽으므로 Gradle 이 입력으로
// 추적하고, 빌드마다 내용이 바뀌니 다음 빌드에서 구성 단계가 다시 실행된다.
// ─────────────────────────────────────────────────────────────────────────────
val versionFile = file("versioninfo.properties")
val versionProps = Properties().apply {
    if (versionFile.canRead()) versionFile.inputStream().use { load(it) }
}
fun versionProp(key: String, default: String): String =
    versionProps.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() } ?: default

// ":app:bundleRelease" 처럼 경로가 붙어도, "bundleRelease" 만 써도 똑같이 인식한다.
val requestedTasks = gradle.startParameter.taskNames.map { it.substringAfterLast(':') }
val isReleaseBuild = requestedTasks.any { it == "bundleRelease" || it == "assembleRelease" }
val isBuild = requestedTasks.any {
    it == "build" || it.startsWith("assemble") || it.startsWith("bundle") || it.startsWith("install")
}

val today: LocalDate = LocalDate.now()
val yearMonth = "${'A' + (today.year - 2021)}${"123456789ABC"[today.monthValue - 1]}"

var versionHeader = versionProp("VERSION_HEADER", "2.0.0")
var releaseCode = versionProp("VERSION_CODE", "32").toInt()
var monthlyReleases = versionProp("MONTHLY_RELEASE_COUNT", "0").toInt()
var buildCount = versionProp("BUILD_COUNT", "0").toInt()

// 달이 바뀌었으면 월간 릴리스 횟수를 처음부터 다시 센다 (저장하기 전에 판단한다).
if (versionProp("MONTH", yearMonth) != yearMonth) monthlyReleases = 0

if (isBuild) buildCount += 1
if (isReleaseBuild) {
    releaseCode += 1
    monthlyReleases += 1
    // 횟수 자리는 한 글자(Z = 35)뿐이다. 넘치면 헤더의 끝자리를 올리고 1 부터 다시 센다.
    // 달이 바뀌면 횟수만 다시 세고, 올라간 헤더는 그대로 둔다.
    if (monthlyReleases > 35) {
        val patch = versionHeader.substringAfterLast('.').toIntOrNull()
            ?: error("VERSION_HEADER must end with a number, like 2.0.0: $versionHeader")
        versionHeader = "${versionHeader.dropLast(versionHeader.substringAfterLast('.').length)}${patch + 1}"
        monthlyReleases = 1
    }
}

val appVersionName =
    "${versionHeader}_$yearMonth${monthlyReleases.toString(36).uppercase()}.$buildCount"
val appVersionCode = releaseCode

if (isBuild) {
    // Properties.store() 는 시각 주석과 뒤섞인 키 순서로 diff 를 지저분하게 만들므로 직접 쓴다.
    versionFile.writeText(
        """
        |# 자동 버전 상태. app/build.gradle.kts 가 빌드할 때마다 갱신한다 (커밋 대상).
        |# 손으로 바꿀 값은 VERSION_HEADER 뿐이다 (이번 달 릴리스가 35번을 넘으면 끝자리가 자동으로 오른다).
        |BUILD_COUNT=${if (isReleaseBuild) 0 else buildCount}
        |MONTH=$yearMonth
        |MONTHLY_RELEASE_COUNT=$monthlyReleases
        |VERSION_CODE=$releaseCode
        |VERSION_HEADER=$versionHeader
        |""".trimMargin()
    )
    logger.lifecycle("[version] $appVersionName (versionCode $appVersionCode)")
}

// ─────────────────────────────────────────────────────────────────────────────
// 릴리스 서명
//
// 저장소 루트에 keystore.properties 가 있으면 그 키로, 없으면 디버그 키로 서명한다.
// (keystore.properties 와 *.jks 는 .gitignore 에 있어 커밋되지 않는다. 만드는 법은 README.)
//
//   storeFile=upload-keystore.jks      ← 저장소 루트 기준 경로
//   storePassword=...
//   keyAlias=upload
//   keyPassword=...
// ─────────────────────────────────────────────────────────────────────────────
val keystoreFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystoreFile.canRead()) keystoreFile.inputStream().use { load(it) }
}
val hasReleaseKey = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
    .all { !keystoreProps.getProperty(it).isNullOrBlank() }

if (isReleaseBuild && !hasReleaseKey) {
    // 윈도우 콘솔에서 한글이 깨지므로 로그는 영어로 남긴다.
    logger.warn(
        "[signing] keystore.properties not found: signing the release with the DEBUG key. " +
            "It can be sideloaded but cannot be uploaded to Google Play."
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// 게임 싱크
//
// 빌드할 때마다 sync_html.sh 가 GitHub 의 ImageMatchWeb(main)을 .imagematchweb/ 에 받고, build.sh 로 빌드해서
// release/index.html 을 assets/imagematch.html 로 복사한다. 실패하면 옛 게임이 든 APK 를 만들지 않고 빌드를 멈춘다.
//
//   -PwebRef=<브랜치>  main 이 아닌 브랜치나 태그
//   -PwebDir=<경로>    받지 않고 이 PC 의 폴더를 있는 그대로 빌드한다 (푸시하기 전에 시험할 때)
//   -PnoSync           싱크하지 않고 지금 들어 있는 imagematch.html 을 그대로 쓴다 (인터넷이 없을 때)
// ─────────────────────────────────────────────────────────────────────────────
// 윈도우의 PATH 에는 WSL 의 bash(System32)가 먼저 걸리므로 Git 의 bash 를 짚어서 부른다.
val bash: String = if (System.getProperty("os.name").startsWith("Windows")) {
    listOfNotNull(System.getenv("ProgramFiles"), System.getenv("LOCALAPPDATA")?.plus("\\Programs"))
        .map { File(it, "Git\\bin\\bash.exe") }.firstOrNull { it.isFile }?.path ?: "bash"
} else {
    "bash"
}
val syncGame = tasks.register<Exec>("syncGame") {
    group = "build"
    description = "Fetches the ImageMatchWeb game from GitHub, builds it and copies it into the assets."
    workingDir = rootDir
    commandLine(bash, "sync_html.sh")
    providers.gradleProperty("webRef").orNull?.let { environment("IMAGEMATCH_REF", it) }
    providers.gradleProperty("webDir").orNull?.let { environment("IMAGEMATCH_DIR", it) }
}
// 진짜 빌드에만 건다: IDE 동기화나 lint 로는 게임을 받아 오지 않는다.
if (isBuild && !providers.gradleProperty("noSync").isPresent) {
    tasks.named("preBuild") { dependsOn(syncGame) }
}

base {
    // 산출물 이름: imagematch-2.0.0_G11.3-release.apk / .aab
    archivesName.set("imagematch-$appVersionName")
}

android {
    namespace = "com.chobocho.imagematch"

    // 최신 안정 SDK: Android 17 (API 37) 의 마이너 릴리스 37.2
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.chobocho.ColorMatch"   // 스토어에 올라가 있는 이름이라 바꿀 수 없다
        minSdk = 31          // Android 12. 전부터의 하한을 그대로 둔다
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // 스토어 키로 서명한 설치본과 서명이 달라 덮어쓸 수 없으므로, 다른 패키지로 나란히 설치한다.
            // (디버그 빌드에서는 chrome://inspect 로 WebView 를 들여다볼 수 있다 — MainActivity 참고)
            applicationIdSuffix = ".debug"
        }
        release {
            // R8 로 코드 축소·난독화. 코드가 Activity 하나뿐이라 효과는 작지만
            // androidx 의존성에서 안 쓰는 클래스를 걷어내 APK 를 줄인다.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))

            // 디버그 키로 서명한 것은 빌드 장비마다 키가 달라 다른 장비에서 만든 APK 로는
            // 덮어쓰기 업데이트가 안 되고, 스토어에도 올릴 수 없다.
            signingConfig = signingConfigs.getByName(if (hasReleaseKey) "release" else "debug")
        }
    }

    // 바이트코드 수준만 17 로 고정한다. 툴체인(jvmToolchain)으로 JDK 버전까지 묶으면
    // 정확히 그 JDK 가 설치된 장비에서만 빌드되므로, 17 이상이면 아무 JDK 로나 빌드되게 둔다.
    // AGP 내장 Kotlin 은 jvmTarget 을 이 값에 맞춘다.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // ComponentActivity + OnBackPressedCallback (뒤로 가기 처리)
    implementation("androidx.activity:activity:1.13.0")
    // WindowInsetsControllerCompat (몰입 모드)
    implementation("androidx.core:core-ktx:1.19.1")
    // WebViewAssetLoader (에셋을 https 출처로 제공)
    implementation("androidx.webkit:webkit:1.18.0")
}
