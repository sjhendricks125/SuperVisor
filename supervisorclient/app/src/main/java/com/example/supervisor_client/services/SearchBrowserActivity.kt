package com.example.supervisor_client.collectors.search

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import com.example.supervisor_client.data.local.AppDatabase
import kotlinx.coroutines.launch

class SearchBrowserActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var urlBar: EditText
    private lateinit var collector: SearchCollectorStub
    private var lastLoggedUrl: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        collector = SearchCollectorStub(
            applicationContext,
            AppDatabase.getInstance(applicationContext).searchEntryDao()
        )

        urlBar = EditText(this).apply {
            hint = "Search or enter address"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    loadFromInput(text.toString())
                    true
                } else false
            }
        }

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean = false // stay inside this browser

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    urlBar.setText(url)
                }

                override fun onPageFinished(view: WebView, url: String) {
                    logVisit(url, view.title)
                }
            }
        }

        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(urlBar, LinearLayout.LayoutParams(-1, -2))
                addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
            }
        )

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })

        val startUrl = intent?.dataString ?: HOME_URL
        webView.loadUrl(startUrl)
    }

    private fun loadFromInput(raw: String) {
        val input = raw.trim()
        if (input.isEmpty()) return
        val url = when {
            input.startsWith("http://") || input.startsWith("https://") -> input
            input.contains(".") && !input.contains(" ") -> "https://$input"
            else -> "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(input, "UTF-8")
        }
        webView.loadUrl(url)
    }

    private fun logVisit(url: String, title: String?) {
        if (url == lastLoggedUrl) return   // skip reloads and duplicate callbacks
        lastLoggedUrl = url
        lifecycleScope.launch {
            collector.recordVisits(
                listOf(BrowserVisit(url, title, System.currentTimeMillis()))
            )
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    private companion object {
        const val HOME_URL = "https://duckduckgo.com"
    }
}