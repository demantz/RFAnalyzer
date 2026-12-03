package com.mantz_it.rfanalyzer.ui.screens

import com.mantz_it.rfanalyzer.ui.startExternalActivity
import android.content.Intent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController

/**
 * <h1>RF Analyzer - Manual Screen</h1>
 *
 * Module:      ManualScreen.kt
 * Description: The manual screen which contains an embedded browser for the mkdocs manual.
 *
 * @author Dennis Mantz
 * Copyright (C) 2025 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */


/** Links the manual opens outside the app, in the browser or mail app. */
private val EXTERNAL_LINK_SCHEMES = setOf("http", "https", "mailto")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualScreen(navController: NavController, subUrl: String = "index.html") {
    val BASE_URL = "file:///android_asset/docs/"
    val HOME_SUB_URL = "index.html"
    var currentUrl by rememberSaveable { mutableStateOf(BASE_URL+subUrl) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // Intercept system back gesture/button
    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
            currentUrl = wv.url ?: currentUrl
        } else {
            navController.popBackStack()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("RF Analyzer Manual") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { currentUrl = BASE_URL+HOME_SUB_URL }) {
                        Icon(Icons.Filled.Home, contentDescription = "Go to Start")
                    }
                }
            )
        }
    ) { paddingValues ->
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            factory = { context ->
                WebView(context).apply {
                    webViewRef = this
                    settings.javaScriptEnabled = true
                    // The manual is an asset (file:///android_asset/ works without file access);
                    // nothing else of the device's files is the WebView's business.
                    settings.allowFileAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val uri = request?.url ?: return true
                            val url = uri.toString()
                            when {
                                url.startsWith(BASE_URL) -> {
                                    view?.loadUrl(url)
                                    currentUrl = url // Save last visited page
                                }
                                // Open external links in system browser
                                uri.scheme in EXTERNAL_LINK_SCHEMES -> context.startExternalActivity(Intent(Intent.ACTION_VIEW, uri))
                                // anything else (another file, an intent: or javascript: link) is not followed
                            }
                            return true
                        }
                    }
                    loadUrl(currentUrl)
                }
            },
            update = { webView ->
                if (webView.url != currentUrl) {
                    webView.loadUrl(currentUrl)
                }
            }
        )
    }
}

@Preview(showBackground = true)
@Composable
fun ManualScreenPreview() {
    ManualScreen(navController = rememberNavController())
}
