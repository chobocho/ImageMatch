# ImageMatch

Chobocho's ImageMatch. 빈칸을 누르면 마주 보는 같은 그림이 사라지는 퍼즐 게임의 안드로이드 앱입니다.
게임은 [ImageMatchWeb](https://github.com/SeunghwaCho/ImageMatchWeb) 에 있고, 이 저장소는 그것을 WebView 로 감쌉니다.

![시작 화면](store/screenshots/phone_02_logo.png)

## 빌드

```bash
cd src
./gradlew assembleDebug        # 디버그 APK (스토어판과 함께 깔리도록 이름 끝에 .debug 가 붙는다)
./gradlew assembleRelease      # 릴리스 APK
./gradlew bundleRelease        # 플레이에 올릴 AAB
```

빌드할 때마다 `sync_html.sh` 가 GitHub 의 ImageMatchWeb(main)을 받아 빌드하고, `release/index.html` 을 앱의 에셋으로 넣습니다.
JDK 17 이상, Android SDK 37, Node.js, git(윈도우는 Git for Windows)이 필요합니다.

| 옵션 | 뜻 |
|---|---|
| `-PwebRef=<브랜치>` | main 이 아닌 브랜치나 태그 |
| `-PwebDir=<경로>` | 받지 않고 이 PC 의 폴더를 있는 그대로 빌드한다(푸시하기 전에 시험할 때) |
| `-PnoSync` | 싱크하지 않고 지금 들어 있는 것을 그대로 쓴다(인터넷이 없을 때) |

릴리스는 `src/keystore.properties` 의 키로 서명합니다. 이 파일이 없으면 디버그 키로 서명하므로 스토어에 올릴 수 없습니다.
버전은 `src/app/versioninfo.properties` 에서 저절로 오릅니다. 손으로 바꿀 값은 `VERSION_HEADER` 뿐입니다.

## 구조

- `src/app/src/main/kotlin/.../MainActivity.kt`: 화면 하나. 뒤로 가기, 종료, 사진 고르기, 옛 앱의 기록 넘기기
- `src/sync_html.sh`: 게임을 받아 빌드한다
- `src/tools/make_store_shots.mjs`: 스토어의 스크린샷을 찍는다
- `store/`: 플레이 콘솔에 올릴 그림과 문구

2.0.0 보다 앞선 버전은 Java 로 만든 앱이었습니다. 그 소스는 git 이력에 있습니다.
