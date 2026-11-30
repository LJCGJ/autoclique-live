package com.autoclique.live.engine

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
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

    /** Com a tela apagada não há o que tocar: reconfere devagar para poupar bateria. */
    private const val SCREEN_OFF_CHECK_MS = 500L

    /** Toques seguidos recusados pelo Android até o bot desistir sozinho. */
    private const val MAX_FAILED_GESTURES = 10

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val sessionLock = Mutex()

    private var job: Job? = null

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _clickCount = MutableStateFlow(0)
    val clickCount: StateFlow<Int> = _clickCount.asStateFlow()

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
                        _running.value = false
                    }
                }
            }
        }
        say(app.getString(when {
            MainActivity.isVisible && MainActivity.isSplitScreen -> R.string.msg_split_screen
            MainActivity.isVisible -> R.string.msg_open_target_to_start
            else -> R.string.msg_started
        }))
    }

    @Synchronized
    fun stop() {
        val current = job
        job = null
        current?.cancel()
        if (_running.value) {
            _running.value = false
            appContext?.let { say(it.getString(R.string.msg_stopped)) }
        }
    }

    private suspend fun loop(ctx: Context, bot: Bot) {
        // O limite de tempo conta só o tempo em que o bot pode de fato tocar:
        // pausas (app aberto, tela apagada) não gastam o limite.
        var activeSince: Long? = null
        var activeBefore = 0L
        val power = ctx.getSystemService(PowerManager::class.java)
        val schedule = TapSchedule()
        val colorWaitSince = mutableMapOf<String, Long>()
        var screen = ScreenCapture.realSize(ctx)
        var lastScreenCheck = SystemClock.elapsedRealtime()
        var warnedRotation = false
        var warnedColor = false
        var warnedCaptureLost = false
        var warnedBubble = false
        var failedGestures = 0
        screenDirty = false

        while (bot.id == PointStore.botAtivo.value) {
            val svc = ClickAccessibilityService.instance
            if (svc == null) {
                say(ctx.getString(R.string.msg_a11y_off))
                return
            }

            val now = SystemClock.elapsedRealtime()
            val activeMs = activeBefore + (activeSince?.let { now - it } ?: 0L)
            if (bot.timeLimitSeconds > 0 && activeMs >= bot.timeLimitSeconds * 1000L) {
                say(ctx.getString(R.string.msg_time_limit_reached))
                return
            }
            val screenOff = power?.isInteractive == false
            if (MainActivity.isVisible || screenOff) {
                // Enquanto o usuário mexe nos próprios controles, não toque neles;
                // com a tela apagada, o toque cairia na tela de bloqueio.
                activeSince?.let { activeBefore += now - it }
                activeSince = null
                colorWaitSince.clear()
                delay(if (screenOff) SCREEN_OFF_CHECK_MS else TICK_MS)
                continue
            }
            // Espere a troca de janelas antes de enviar o primeiro toque ao alvo.
            val settleRemaining = TARGET_SETTLE_MS - (now - MainActivity.lastHiddenAtMs)
            if (settleRemaining > 0) {
                delay(settleRemaining)
                continue
            }
            if (activeSince == null) activeSince = now

            if (screenDirty || now - lastScreenCheck >= SCREEN_CHECK_MS) {
                lastScreenCheck = now
                screenDirty = false
                val fresh = ScreenCapture.realSize(ctx)
                if (fresh != screen) warnedRotation = false
                screen = fresh
            }

            val active = PointStore.pontosAtivos()
            if (active.isEmpty()) {
                say(ctx.getString(R.string.msg_bot_no_points, bot.name))
                return
            }
            val captureLost = active.any { it.useColor } && !ScreenCapture.ready
            if (captureLost && !warnedCaptureLost) say(ctx.getString(R.string.msg_capture_lost))
            warnedCaptureLost = captureLost

            var attemptedTap = false
            for (p in schedule.due(active, now)) {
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
                        if (!warnedColor && !captureLost && now - waitingSince >= COLOR_WAIT_WARNING_MS) {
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
                schedule.defer(p.id, startedAt, p.intervalMs)
                if (completed) {
                    failedGestures = 0
                    _clickCount.value += 1
                    if (bot.tapLimit > 0 && _clickCount.value >= bot.tapLimit) {
                        say(ctx.getString(R.string.msg_tap_limit_reached, bot.tapLimit))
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
