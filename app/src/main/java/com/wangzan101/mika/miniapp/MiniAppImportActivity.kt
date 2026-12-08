package com.wangzan101.mika.miniapp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.PackageException
import com.wangzan101.mika.core.miniapp.PackageProblem
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.miniapp.ui.MiniAppImportScreen
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.animationsOff
import com.wangzan101.mika.ui.theme.appearanceDark
import com.wangzan101.mika.ui.theme.systemBarsFor

/**
 * Add a small application (Design Draft §12.2). Three sources: `.mikaapp` from other Apps using "Open Method" and "Share" (only the content:// address of other Apps will be accepted) address,
 *See [MiniAppTransfer.acceptsUri]), the file selected by "Import" on the list page, and the package dropped in the application (attachment in the dialog, directory download，
 *See [MiniAppTransfer.handoff]). They all show it to people on the import page first, then click Add.。
 */
class MiniAppImportActivity : ComponentActivity() {
    private var handoffKey: String? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handoffKey = intent.getStringExtra(EXTRA_HANDOFF)
        val handed = handoffKey?.let(MiniAppTransfer::handed)
        val uri = if (handoffKey == null) incoming(intent) else null
        val origin = handed?.origin ?: AppOrigin.Imported
        val load: suspend () -> Result<ByteArray> = when {
            handed != null -> { -> Result.success(handed.bytes) }
            uri != null -> { -> MiniAppTransfer.readBytes(this, uri) }
            else -> { -> Result.failure(PackageException("nothing to import", PackageProblem.Empty)) }
        }
        setContent {
            val dark = appearanceDark()
            LaunchedEffect(dark) { systemBarsFor(dark) }
            MikaTheme(dark = dark, reduceMotion = animationsOff(this)) {
                MiniAppImportScreen(origin, load, onBack = ::finish) { id ->
                    MiniAppActivity.open(this, id)
                    finish()
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) handoffKey?.let(MiniAppTransfer::release)
        super.onDestroy()
    }

    /** data for "Open with", or EXTRA_STREAM for "Share".*/
    private fun incoming(intent: Intent): Uri? = when (intent.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        else -> intent.data
    }

    companion object {
        private const val EXTRA_HANDOFF = "handoff"

        /** Open the import page to see the package dropped in the application (the key given by [MiniAppTransfer.handoff]).*/
        fun openHanded(context: Context, key: String) {
            context.startActivity(Intent(context, MiniAppImportActivity::class.java).putExtra(EXTRA_HANDOFF, key))
        }

        /** Open the import page to view the file [uri] selected by the user (list page "Import").*/
        fun openUri(context: Context, uri: Uri) {
            context.startActivity(
                Intent(context, MiniAppImportActivity::class.java).setAction(Intent.ACTION_VIEW).setData(uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }
    }
}
