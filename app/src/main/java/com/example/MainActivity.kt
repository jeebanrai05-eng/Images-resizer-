package com.example

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      var isDarkMode by remember { mutableStateOf(false) }

      LaunchedEffect(isDarkMode) {
        enableEdgeToEdge(
          statusBarStyle =
            if (isDarkMode) {
              SystemBarStyle.dark(Color.parseColor("#0B1120"))
            } else {
              SystemBarStyle.light(Color.WHITE, Color.WHITE)
            },
          navigationBarStyle =
            if (isDarkMode) {
              SystemBarStyle.dark(Color.parseColor("#0B1120"))
            } else {
              SystemBarStyle.light(Color.WHITE, Color.WHITE)
            },
        )
      }

      MyApplicationTheme(darkTheme = isDarkMode, dynamicColor = false) {
        PixelScaleScreen(
          isDarkMode = isDarkMode,
          onDarkModeChanged = { isDarkMode = it },
        )
      }
    }
  }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PixelScaleScreen(
  isDarkMode: Boolean,
  onDarkModeChanged: (Boolean) -> Unit,
) {
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }
  val coroutineScope = rememberCoroutineScope()

  var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var canGoBack by remember { mutableStateOf(false) }

  val multiPhotoPickerLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
      pendingFileCallback?.onReceiveValue(uris.toTypedArray())
      pendingFileCallback = null
    }

  val singlePhotoPickerLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
      pendingFileCallback?.onReceiveValue(if (uri != null) arrayOf(uri) else emptyArray())
      pendingFileCallback = null
    }

  BackHandler(enabled = canGoBack) {
    webViewRef?.goBack()
  }

  DisposableEffect(Unit) {
    onDispose {
      pendingFileCallback?.onReceiveValue(null)
      pendingFileCallback = null
    }
  }

  val shareFile: (File, String) -> Unit = { file, mimeType ->
    val uri =
      FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
      )
    val shareIntent =
      Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    context.startActivity(Intent.createChooser(shareIntent, "Share ${file.name}"))
  }

  val bridge =
    remember(context) {
      PixelScaleBridge(
        onDarkModeChanged = onDarkModeChanged,
        onSaveFile = { base64Data, fileName, mimeType ->
          try {
            val bytes = Base64.decode(base64Data, Base64.DEFAULT)
            val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "export" }
            val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val cachedFile = File(exportsDir, safeName)
            FileOutputStream(cachedFile).use { it.write(bytes) }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
              val values =
                ContentValues().apply {
                  put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                  put(MediaStore.Downloads.MIME_TYPE, mimeType)
                  put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                  put(MediaStore.Downloads.IS_PENDING, 1)
                }
              val resolver = context.contentResolver
              val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
              if (itemUri != null) {
                resolver.openOutputStream(itemUri)?.use { out -> out.write(bytes) }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
              }
              coroutineScope.launch {
                val result =
                  snackbarHostState.showSnackbar(
                    message = "Saved $safeName to Downloads",
                    actionLabel = "Share",
                    duration = SnackbarDuration.Short,
                  )
                if (result == SnackbarResult.ActionPerformed) {
                  shareFile(cachedFile, mimeType)
                }
              }
            } else {
              coroutineScope.launch {
                shareFile(cachedFile, mimeType)
              }
            }
            true
          } catch (_: Exception) {
            false
          }
        },
      )
    }

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    contentWindowInsets = WindowInsets.safeDrawing,
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    containerColor = if (isDarkMode) androidx.compose.ui.graphics.Color(0xFF0B1120) else androidx.compose.ui.graphics.Color.White,
  ) { innerPadding ->
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(innerPadding)
          .testTag("pixelscale_webview"),
    ) {
      AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
          WebView(ctx).apply {
            layoutParams =
              ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
              )
            settings.apply {
              javaScriptEnabled = true
              domStorageEnabled = true
              allowFileAccess = true
              allowContentAccess = true
              useWideViewPort = true
              loadWithOverviewMode = true
              cacheMode = WebSettings.LOAD_DEFAULT
              setSupportZoom(false)
            }
            addJavascriptInterface(bridge, "AndroidBridge")
            webViewClient =
              object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                  super.onPageFinished(view, url)
                  canGoBack = view?.canGoBack() == true
                }
              }
            webChromeClient =
              object : WebChromeClient() {
                override fun onShowFileChooser(
                  webView: WebView?,
                  filePathCallback: ValueCallback<Array<Uri>>?,
                  fileChooserParams: FileChooserParams?,
                ): Boolean {
                  pendingFileCallback?.onReceiveValue(null)
                  pendingFileCallback = filePathCallback
                  val allowMultiple =
                    fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                  val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                  if (allowMultiple) {
                    multiPhotoPickerLauncher.launch(request)
                  } else {
                    singlePhotoPickerLauncher.launch(request)
                  }
                  return true
                }
              }
            loadUrl("file:///android_asset/index.html")
            webViewRef = this
          }
        },
        update = { webView ->
          canGoBack = webView.canGoBack()
        },
      )
    }
  }
}

private class PixelScaleBridge(
  private val onDarkModeChanged: (Boolean) -> Unit,
  private val onSaveFile: (String, String, String) -> Boolean,
) {
  private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

  @JavascriptInterface
  fun saveBase64File(base64Data: String, fileName: String, mimeType: String): Boolean {
    return onSaveFile(base64Data, fileName, mimeType)
  }

  @JavascriptInterface
  fun setDarkMode(isDark: Boolean) {
    mainHandler.post { onDarkModeChanged(isDark) }
  }
}
