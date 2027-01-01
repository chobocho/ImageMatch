package com.chobocho.imagematch

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * ImageMatch 웹 게임(assets/imagematch.html, 단일 파일)을 전체 화면 WebView 로 감싸는 유일한 화면.
 * 구조는 onecard_apk 의 MainActivity 를, 사진 고르기는 gostop_apk 의 것을 따른다.
 *
 * 설계 요점
 *  - 에셋은 file:// 이 아니라 https://appassets.androidplatform.net/ 출처로 제공한다: IndexedDB(기록·캐릭터)가 안정적이다.
 *    WebViewAssetLoader 가 요청을 가로채 APK 안의 에셋을 돌려주므로 네트워크를 쓰지 않고, 인터넷 권한도 없다.
 *  - 회전/폴드 전환은 매니페스트의 configChanges 로 Activity 재생성을 막아 하던 판을 유지한다.
 *  - 카메라 구멍은 게임이 env(safe-area-inset-*) 로 직접 피하므로 여기서는 화면 끝까지 그린다.
 *  - 뒤로 가기와 종료는 게임이 정한다. 약속은 ImageMatchWeb 의 src/app/native.ts 에 적혀 있다.
 *  - 웹으로 바뀌기 전 앱의 기록(SharedPreferences)은 주소에 붙여 넘기고, 게임은 저장이 없을 때만 이어받는다.
 */
class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView

    /** 캐릭터 사진을 기다리는 <input type=file>. 사진 선택기가 떠 있는 동안에만 있다. */
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val pickPicture = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        // 고르지 않고 닫아도(null) 반드시 답해야 한다. 답하지 않으면 그 입력란이 다시는 열리지 않는다.
        fileCallback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
        fileCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled") // 로드 대상이 APK 에 내장된 우리 HTML 뿐이라 안전하다.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setUpFullScreenWindow()

        // 디버그 빌드에서만 PC 크롬의 chrome://inspect 로 WebView 를 검사할 수 있게 한다.
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        // /assets/ 경로 요청을 APK 의 assets 폴더로 연결한다.
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            // HTML 이 그려지기 전까지 게임의 바탕색을 보여 흰 화면 번쩍임을 막는다.
            setBackgroundColor(getColor(R.color.felt_deep))
            overScrollMode = WebView.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            isHapticFeedbackEnabled = false

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false  // 효과음(WebAudio) 즉시 재생
                // 에셋은 AssetLoader 로만 제공하므로 파일/콘텐츠 직접 접근은 모두 끈다.
                // (고른 사진은 이 설정과 상관없이 <input type=file> 로 넘어간다)
                allowFileAccess = false
                allowContentAccess = false
                setSupportZoom(false)
                builtInZoomControls = false
                // 시스템 글꼴 크기 설정이 화면 배치를 깨지 않도록 100% 로 고정한다.
                textZoom = 100
            }

            webViewClient = GameWebViewClient(assetLoader)
            webChromeClient = GameChromeClient()
        }
        setContentView(webView)

        // 게임 → 앱 종료 요청 통로. 페이지를 불러오기 전에 등록해야 첫 문서부터 window.ImageMatchApp 이 생긴다.
        installExitBridge()

        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            webView.loadUrl(GAME_URL + legacyRecord())
        }

        registerBackHandler()
    }

    /**
     * 2.0.0 보다 앞선 앱(Java 로 만든 것)이 남긴 기록을 "#legacy=최고점수,최고스테이지[,스테이지,점수,힌트]" 로 만든다.
     * 기록이 없으면 빈 글. 옛 저장은 지우지 않는다: 넘겨받았는지는 게임이 제 저장이 있는지로 안다.
     */
    private fun legacyRecord(): String {
        val pref = getSharedPreferences(LEGACY_PREFS, MODE_PRIVATE)
        if (!pref.contains("highscore")) return ""
        fun read(key: String, default: Int = 0) = pref.getInt(key, default).coerceIn(0, LEGACY_MAX)
        val best = "${read("highscore")},${read("highstage", 1)}"
        // 옛 앱은 이 세 상태(시작 1, 일시정지 3, 이김 4)에서만 하던 스테이지를 저장했다.
        val going = if (pref.getInt("gameState", 0) in LEGACY_GOING) ",${read("stage", 1)},${read("score")},${read("hint")}" else ""
        return "#legacy=$best$going"
    }

    /** 시스템 바를 숨긴 몰입 모드 + 카메라 구멍 영역까지 그리기. 가장자리를 쓸어 넘기면 바가 잠깐 나타난다. */
    private fun setUpFullScreenWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        // 판을 들여다보며 생각하는 동안 화면이 꺼지지 않게 한다.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /**
     * window.ImageMatchApp 을 우리 에셋 출처에만 주입한다. 게임은 이것이 있으면 "앱 안" 으로 본다.
     * 기능이 없는 오래된 WebView 에서는 통로 없이 웹과 똑같이 동작하므로, 기능 확인 실패는 오류가 아니다.
     */
    private fun installExitBridge() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        WebViewCompat.addWebMessageListener(
            webView, BRIDGE_NAME, setOf(GAME_ORIGIN),
        ) { _, message, _, isMainFrame, _ ->
            if (isMainFrame && message.data == MSG_EXIT) finish()
        }
    }

    /**
     * 뒤로 가기는 게임에 맡긴다: window.imagematchBack() 이 열린 것을 닫거나 종료를 물으면 "done",
     * 묻는 중이면 "exit" 를 돌려준다. 함수가 없거나(로드 전) "done" 이 아니면 그냥 종료한다.
     */
    private fun registerBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(BACK_SCRIPT) { result ->
                    // 결과는 JSON 으로 직렬화된 값이다: 문자열이면 따옴표가 붙은 "\"done\"".
                    if (result != DONE_JSON && !isFinishing) finish()
                }
            }
        })
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 알림창·사진 선택기를 다녀오면 시스템 바가 다시 나타나므로 포커스를 얻을 때마다 숨긴다.
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        // 페이지에 visibilitychange(hidden) 전달 → 게임이 멈추고 판을 저장한다.
        webView.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onDestroy() {
        // WebView 는 Activity 컨텍스트를 붙잡으므로 뷰 트리에서 떼어 낸 뒤 파괴해 누수를 막는다.
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
        super.onDestroy()
    }

    /** 내장 에셋 요청은 APK 에서 돌려주고, 다른 주소로 이동하려 하면 외부 브라우저에 넘긴다. */
    private inner class GameWebViewClient(
        private val assetLoader: WebViewAssetLoader,
    ) : WebViewClient() {

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (request.url.host == WebViewAssetLoader.DEFAULT_DOMAIN) return false // 우리 게임
            try {
                startActivity(Intent(Intent.ACTION_VIEW, request.url))
            } catch (_: ActivityNotFoundException) {
                // 처리할 앱이 없으면 조용히 무시한다.
            }
            return true
        }
    }

    /** 캐릭터 사진의 <input type=file>. WebView 는 스스로 선택기를 띄우지 않는다. 권한은 필요 없다. */
    private inner class GameChromeClient : WebChromeClient() {
        override fun onShowFileChooser(
            view: WebView,
            callback: ValueCallback<Array<Uri>>,
            params: FileChooserParams,
        ): Boolean {
            fileCallback?.onReceiveValue(null) // 앞선 요청이 남아 있으면 취소로 닫는다
            fileCallback = callback
            try {
                pickPicture.launch("image/*")
            } catch (_: ActivityNotFoundException) {
                fileCallback = null
                callback.onReceiveValue(null)
            }
            return true
        }
    }

    private companion object {
        /** 통로를 허용할 출처(스킴+호스트). */
        const val GAME_ORIGIN = "https://${WebViewAssetLoader.DEFAULT_DOMAIN}"
        const val GAME_URL = "$GAME_ORIGIN/assets/imagematch.html"

        /** 게임 쪽(ImageMatchWeb 의 src/app/native.ts)이 찾는 전역 객체와, 종료를 요청하는 글. */
        const val BRIDGE_NAME = "ImageMatchApp"
        const val MSG_EXIT = "exit"

        const val BACK_SCRIPT = "window.imagematchBack ? window.imagematchBack() : 'none'"
        const val DONE_JSON = "\"done\""

        /** 옛 앱(MahjongGameView.saveScore)의 저장. */
        const val LEGACY_PREFS = "ImageMatch"
        const val LEGACY_MAX = 999_999_999
        val LEGACY_GOING = setOf(1, 3, 4)
    }
}
