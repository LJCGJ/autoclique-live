package com.autoclique.live.capture

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.autoclique.live.engine.AutoClicker

/**
 * Tela invisível cuja única função é pedir a permissão de captura de tela.
 * Pode ser chamada tanto pelo app quanto pelo overlay flutuante.
 */
class ProjectionRequestActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_AUTO_START = "autoStart"
        private const val ACTION_REAUTHORIZE = "com.autoclique.live.REAUTHORIZE_CAPTURE"

        private var activeRequest: Any? = null
        val isRequestInProgress: Boolean get() = activeRequest != null

        var lastFinishedAtMs = 0L
            private set

        fun request(ctx: Context, autoStart: Boolean) {
            if (isRequestInProgress) return
            ctx.startActivity(requestIntent(ctx).putExtra(EXTRA_AUTO_START, autoStart))
        }

        fun reauthorizeIntent(ctx: Context): Intent = requestIntent(ctx).setAction(ACTION_REAUTHORIZE)

        private fun requestIntent(ctx: Context): Intent =
            Intent(ctx, ProjectionRequestActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    private val requestToken = Any()
    private lateinit var launcher: ActivityResultLauncher<Intent>
    private var autoStart = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action == ACTION_REAUTHORIZE &&
            (!AutoClicker.capturePermissionNeeded.value || ScreenCapture.ready)
        ) {
            finish()
            return
        }
        activeRequest = requestToken
        AutoClicker.pauseTiming()
        autoStart = intent.getBooleanExtra(EXTRA_AUTO_START, false)

        launcher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                val svc = Intent(this, CaptureService::class.java)
                    .setAction(CaptureService.ACTION_START)
                    .putExtra(CaptureService.EXTRA_RESULT_CODE, result.resultCode)
                    .putExtra(CaptureService.EXTRA_RESULT_DATA, result.data)
                    .putExtra(CaptureService.EXTRA_AUTO_START, autoStart)
                ContextCompat.startForegroundService(this, svc)
            }
            finish()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }

        if (savedInstanceState == null) {
            val mgr = getSystemService(MediaProjectionManager::class.java)
            runCatching {
                val request = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                } else {
                    mgr.createScreenCaptureIntent()
                }
                launcher.launch(request)
            }.onFailure { finish() }
        }
    }

    override fun onDestroy() {
        if (activeRequest === requestToken) {
            lastFinishedAtMs = SystemClock.elapsedRealtime()
            activeRequest = null
        }
        super.onDestroy()
    }
}
