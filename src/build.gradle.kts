// 루트 빌드 스크립트: 플러그인 버전만 고정하고 실제 적용은 :app 모듈에서 한다.
// AGP 9 부터 Kotlin 지원이 내장되어 별도의 kotlin-android 플러그인이 필요 없다.
plugins {
    id("com.android.application") version "9.5.3" apply false
}
