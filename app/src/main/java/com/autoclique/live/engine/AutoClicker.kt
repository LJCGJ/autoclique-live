package com.autoclique.live.engine

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.autoclique.live.R
import com.autoclique.live.capture.ProjectionRequestActivity
import com.autoclique.live.capture.ScreenCapture
import com.autoclique.live.data.PointStore
import com.autoclique.live.model.Bot
import com.autoclique.live.service.ClickAccessibilityService
import com.autoclique.live.service.OverlayService
import com.autoclique.live.ui.MainActivity
import com.autoclique.live.util.Perms
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/**
 * Agendador dos cliques. Cada ponto tem seu próprio relógio, então dá para ter
 * um ponto clicando a cada 500 ms e outro a cada 30 s ao mesmo tempo.
 */
object AutoClicker {

    private const val TAG = "AutoClicker"

    /** Resolução do laço principal. Menor = mais preciso, mais CPU. */
    private const val TICK_MS = 30L

    /** De quanto em quanto tempo reconferir o tamanho da tela (detecção de rotação). */
    private const val SCREEN_CHECK_MS = 1000L
    private const val COLOR_WAIT_WARNING_MS = 15000L
    private const val TARGET_SETTLE_MS = 300L

    /** Reconfere as condições de retomada com menos frequência durante a pausa. */
    private const val PAUSED_CHECK_MS = 500L

    /** Toques seguidos recusados pelo Android até o bot desistir sozinho. */
    private const val MAX_FAILED_GESTURES = 10

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val sessionLock = Mutex()

    private var job: Job? = null
    // Acessado somente na thread principal, dentro da sessão protegida pelo mutex.
    private var activeTimer: ActiveRunTimer? = null

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _clickCount = MutableStateFlow(0)
    val clickCount: StateFlow<Int> = _clickCount.asStateFlow()

    private val _capturePermissionNeeded = MutableStateFlow(false)
    val capturePermissionNeeded: StateFlow<Boolean> = _capturePermissionNeeded.asStateFlow()

    private val _messages = MutableSharedFlow<String>(replay = 0, extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** Contexto do app, guardado no start() para o stop() conseguir traduzir a mensagem. */
    @Volatile
    private var appContext: Context? = null

    /** Marcado quando a tela gira, para o laço não usar o tamanho antigo por até 1 s. */
    @Volatile
    private var screenDirty = true

    fun invalidateScreenSize() {
        screenDirty = true
    }

    fun pauseTiming() {
        activeTimer?.pause()
    }

    fun toggle(ctx: Context) {
        if (_running.value) stop() else start(ctx)
    }

    @Synchronized
    fun start(ctx: Context) {
        val app = ctx.applicationContext
        PointStore.init(app)
        if (_running.value) return

        // So o bot selecionado roda: pontos dos outros bots ficam parados.
        val bot = PointStore.botAtual() ?: return
        val active = PointStore.pontosAtivos()
        if (active.isEmpty()) {
            say(app.getString(R.string.msg_bot_no_points, bot.name))
            return
        }
        if (!Perms.isAccessibilityEnabled(app)) {
            say(app.getString(R.string.msg_need_accessibility))
            return
        }
        if (!Perms.canDrawOverlays(app)) {
            say(app.getString(R.string.msg_need_overlay))
            return
        }
        if (active.any { it.useColor } && !ScreenCapture.ready) {
            say(app.getString(R.string.msg_need_capture))
            ProjectionRequestActivity.request(app, autoStart = true)
            return
        }

        OverlayService.ensureRunning(app)
        // A bolha fica acima de tudo: se ela estiver em cima de um alvo, o toque
        // injetado cairia nela em vez de no botão da live.
        OverlayService.moveBubbleAwayFrom(active)

        _clickCount.value = 0
        _running.value = true
        appContext = app
        job = scope.launch {
            val me = currentCoroutineContext()[Job]
            try {
                sessionLock.withLock { loop(app, bot) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Erro no laço de cliques", e)
                say(app.getString(R.string.msg_clicker_error))
            } finally {
                synchronized(this@AutoClicker) {
                    if (job === me) {
                        job = null
                        _capturePermissionNeeded.value = false
                        _running.value = false
                    }
                }
            }
        }
        say(when {
            MainActivity.isVisible && MainActivity.isSplitScreen -> app.getString(R.string.msg_split_screen)
            MainActivity.isVisible -> app.getString(R.string.msg_open_target_to_start)
            bot.startDelaySeconds > 0 -> app.getString(R.string.msg_start_delay, bot.startDelaySeconds)
            else -> app.getString(R.string.msg_started)
        })
    }

    @Synchronized
    fun stop() {
        val current = job
        job = null
        current?.cancel()
        _capturePermissionNeeded.value = false
        if (_running.value) {
            _running.value = false
            appContext?.let { say(it.getString(R.string.msg_stopped)) }
        }
    }

    private suspend fun loop(ctx: Context, bot: Bot) {
        val timer = ActiveRunTimer(SystemClock::uptimeMillis)
        val screenEvents = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // Registra a transição mesmo se o laço estiver esperando um gesto.
                timer.pause()
            }
        }
        val screenFilter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(ctx, screenEvents, screenFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        activeTimer = timer
        try {
            runPoints(ctx, bot, timer)
        } finally {
            activeTimer = null
            ctx.unregisterReceiver(screenEvents)
        }
    }

    private suspend fun runPoints(ctx: Context, bot: Bot, timer: ActiveRunTimer) {
        val power = ctx.getSystemService(PowerManager::class.java)
        val keyguard = ctx.getSystemService(KeyguardManager::class.java)
        val limitMs = bot.timeLimitSeconds * 1000L
        val schedule = TapSchedule()
        val colorWaitSince = mutableMapOf<String, Long>()
        var screen = ScreenCapture.realSize(ctx)
        var lastScreenCheck = SystemClock.elapsedRealtime()
        var warnedRotation = false
        var warnedColor = false
        var warnedBubble = false
        var failedGestures = 0
        var wasDevicePaused = false
        var deviceResumedAtMs = 0L
        // O atraso inicial começa a contar quando o alvo fica livre pela primeira vez.
        var firstTapAllowedAtMs: Long? = null
        screenDirty = false

        while (bot.id == PointStore.botAtivo.value) {
            val svc = ClickAccessibilityService.instance
            if (svc == null) {
                say(ctx.getString(R.string.msg_a11y_off))
                return
            }

            val active = PointStore.pontosAtivos()
            if (active.isEmpty()) {
                say(ctx.getString(R.string.msg_bot_no_points, bot.name))
                return
            }
            val captureLost = !ScreenCapture.ready && active.any { it.useColor }
            if (captureLost && !_capturePermissionNeeded.value) {
                colorWaitSince.clear()
                say(ctx.getString(R.string.msg_capture_lost))
            }
            _capturePermissionNeeded.value = captureLost

            val devicePaused = power?.isInteractive == false || keyguard?.isKeyguardLocked == true
            val waitingForCapture = captureLost && active.all { it.useColor }
            val now = SystemClock.elapsedRealtime()
            if (wasDevicePaused && !devicePaused) deviceResumedAtMs = now
            wasDevicePaused = devicePaused
            val appControlsVisible = MainActivity.isVisible || ProjectionRequestActivity.isRequestInProgress
            if (appControlsVisible || devicePaused || waitingForCapture) {
                timer.pause()
                colorWaitSince.clear()
                delay(if (devicePaused || waitingForCapture) PAUSED_CHECK_MS else TICK_MS)
                continue
            }
            // Espere a troca de janelas antes de enviar o primeiro toque ao alvo.
            val transitionAt = maxOf(
                MainActivity.lastHiddenAtMs,
                ProjectionRequestActivity.lastFinishedAtMs,
                deviceResumedAtMs
            )
            val settleRemaining = TARGET_SETTLE_MS - (now - transitionAt)
            if (settleRemaining > 0) {
                delay(settleRemaining)
                continue
            }
            val startAt = firstTapAllowedAtMs ?: (now + bot.startDelaySeconds * 1000L).also {
                firstTapAllowedAtMs = it
            }
            if (now < startAt) {
                // O atraso inicial não gasta o limite de tempo.
                timer.pause()
                delay(minOf(startAt - now, PAUSED_CHECK_MS))
                continue
            }
            if (limitMs > 0 && timer.elapsedMs() >= limitMs) {
                say(ctx.getString(R.string.msg_time_limit_reached))
                return
            }
            timer.resume()

            if (screenDirty || now - lastScreenCheck >= SCREEN_CHECK_MS) {
                lastScreenCheck = now
                screenDirty = false
                val fresh = ScreenCapture.realSize(ctx)
                if (fresh != screen) warnedRotation = false
                screen = fresh
            }

            var attemptedTap = false
            for (p in schedule.due(active, now)) {
                if (p.useColor && captureLost) {
                    schedule.defer(p.id, now, PAUSED_CHECK_MS)
                    continue
                }
                val wrongSize = p.screenW > 0 && (p.screenW != screen.first || p.screenH != screen.second)
                if (wrongSize || p.x !in 0 until screen.first || p.y !in 0 until screen.second) {
                    schedule.defer(p.id, now, SCREEN_CHECK_MS)
                    if (!warnedRotation) {
                        warnedRotation = true
                        say(ctx.getString(R.string.msg_rotated))
                    }
                    continue
                }

                if (OverlayService.blocksTap(p.x, p.y)) {
                    if (!warnedBubble) {
                        warnedBubble = true
                        say(ctx.getString(R.string.msg_bubble_over_point))
                    }
                    schedule.defer(p.id, now, 250L)
                    continue
                }

                if (p.useColor) {
                    val pixel = ScreenCapture.pixelAt(p.x, p.y)
                    if (pixel == null || !colorMatches(pixel, p.targetColor, p.tolerance)) {
                        val waitingSince = colorWaitSince.getOrPut(p.id) { now }
                        if (!warnedColor && now - waitingSince >= COLOR_WAIT_WARNING_MS) {
                            warnedColor = true
                            say(ctx.getString(
                                if (pixel == null) R.string.msg_capture_unreadable else R.string.msg_color_waiting,
                                p.name
                            ))
                        }
                        schedule.defer(p.id, now, p.pollMs)
                        continue
                    }
                    colorWaitSince.remove(p.id)
                }

                val startedAt = SystemClock.elapsedRealtime()
                attemptedTap = true
                val completed = svc.tap(p.x, p.y, p.tapDurationMs)
                currentCoroutineContext().ensureActive()
                schedule.defer(
                    p.id,
                    startedAt,
                    jitteredInterval(p.intervalMs, bot.intervalJitterPercent, Random.nextDouble())
                )
                if (completed) {
                    failedGestures = 0
                    _clickCount.value += 1
                    if (bot.tapLimit > 0 && _clickCount.value >= bot.tapLimit) {
                        say(ctx.resources.getQuantityString(R.plurals.msg_tap_limit_reached, bot.tapLimit, bot.tapLimit))
                        return
                    }
                } else {
                    failedGestures++
                    if (failedGestures == 3) say(ctx.getString(R.string.msg_tap_failed))
                    if (failedGestures >= MAX_FAILED_GESTURES) {
                        say(ctx.getString(R.string.msg_tap_failed_stopped))
                        return
                    }
                }
                // Revalida pontos, cor e dimensões após cada espera pelo Android.
                break
            }
            if (!attemptedTap) delay(TICK_MS)
        }
    }

    /**
     * Distância euclidiana em RGB, normalizada para 0–100.
     * tolerance = 0 exige cor idêntica; 100 aceita qualquer cor.
     */
    fun colorMatches(actual: Int, target: Int, tolerancePercent: Int): Boolean {
        val dr = ((actual ushr 16) and 0xFF) - ((target ushr 16) and 0xFF)
        val dg = ((actual ushr 8) and 0xFF) - ((target ushr 8) and 0xFF)
        val db = (actual and 0xFF) - (target and 0xFF)
        val distanceSquared = dr * dr + dg * dg + db * db
        val maxDistanceSquared = 3L * 255 * 255
        val tolerance = tolerancePercent.coerceIn(0, 100).toLong()
        return distanceSquared * 10_000L <= maxDistanceSquared * tolerance * tolerance
    }

    private fun say(msg: String) {
        _messages.tryEmit(msg)
    }
}
