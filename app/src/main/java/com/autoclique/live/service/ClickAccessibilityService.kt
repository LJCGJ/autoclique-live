package com.autoclique.live.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * Único componente capaz de tocar na tela por cima de outros apps.
 * Não lê conteúdo de tela — só executa gestos.
 */
class ClickAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "ClickA11y"
        private const val CALLBACK_GRACE_MS = 1500L

        @Volatile
        var instance: ClickAccessibilityService? = null
            private set

        fun isRunning(): Boolean = instance != null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* não usamos eventos */ }

    override fun onInterrupt() { /* nada a interromper */ }

    /** Executa na thread principal e aguarda a confirmação do Android. */
    suspend fun tap(x: Int, y: Int, durationMs: Long): Boolean {
        if (x < 0 || y < 0) return false
        val duration = durationMs.coerceIn(1L, 5000L)
        return awaitGestureCompletion(duration + CALLBACK_GRACE_MS) { complete ->
            runCatching {
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription) = complete(true)
                    override fun onCancelled(gestureDescription: GestureDescription) = complete(false)
                }
                // Um Path com um único moveTo representa um toque estacionário.
                val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
                val stroke = GestureDescription.StrokeDescription(path, 0L, duration)
                val gesture = GestureDescription.Builder().addStroke(stroke).build()
                dispatchGesture(gesture, callback, null)
            }.getOrElse {
                Log.w(TAG, "Toque recusado em ($x, $y): ${it.message}")
                false
            }
        }
    }
}
