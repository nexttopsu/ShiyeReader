package com.shiye.reader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.shiye.reader.data.AppDatabase
import com.shiye.reader.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    /** 从文件管理器「用拾页打开」传进来的文件 */
    private val incomingUri = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppDatabase.attach(applicationContext)
        Prefs.init(applicationContext)

        incomingUri.value = intent?.data?.takeIf { isOpenableUri(it) }

        setContent {
            ShiyeReaderApp(
                incoming = incomingUri,
                onIncomingConsumed = { incomingUri.value = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.takeIf { isOpenableUri(it) }?.let { incomingUri.value = it }
    }

    private fun isOpenableUri(uri: Uri): Boolean =
        uri.scheme == "content" || uri.scheme == "file"
}
