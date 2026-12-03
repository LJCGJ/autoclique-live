package com.autoclique.live.ui

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.autoclique.live.R
import com.autoclique.live.capture.CaptureService
import com.autoclique.live.capture.ProjectionRequestActivity
import com.autoclique.live.capture.ScreenCapture
import com.autoclique.live.data.Backup
import com.autoclique.live.data.PointStore
import com.autoclique.live.databinding.ActivityMainBinding
import com.autoclique.live.databinding.DialogBotLimitsBinding
import com.autoclique.live.databinding.DialogPointEditorBinding
import com.autoclique.live.engine.AutoClicker
import com.autoclique.live.model.Bot
import com.autoclique.live.model.ClickPoint
import com.autoclique.live.service.OverlayService
import com.autoclique.live.util.Consent
import com.autoclique.live.util.Insets
import com.autoclique.live.util.Perms
import com.autoclique.live.util.Tempo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPEN_EDITOR_FOR = "openEditorFor"

        /** O overlay usa isto para não repetir os avisos que esta tela já mostra. */
        @Volatile
        var isVisible = false
            private set

        var lastHiddenAtMs = 0L
            private set

        /** Em tela dividida o app fica visível o tempo todo, então o clicador nunca sairia da pausa. */
        private const val MENU_DUPLICAR = 1
        private const val MENU_EXPORTAR = 2
        private const val MENU_IMPORTAR = 3
        private const val BACKUP_FILE_NAME = "autoclique-bots.json"

        @Volatile
        var isSplitScreen = false
            private set
    }

    private lateinit var b: ActivityMainBinding
    private lateinit var adapter: PointAdapter

    /** Evita que preencher o Spinner por código dispare onItemSelected. */
    private var ignorarSpinner = false

    private val notifPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshPermissions() }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) exportarPara(uri)
        }

    // "*/*": alguns gerenciadores de arquivo não reconhecem .json como application/json.
    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importarDe(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Sem o aceite da divulgacao, nenhuma parte do app fica acessivel —
        // inclusive os botoes que pedem acessibilidade e sobreposicao.
        if (!Consent.aceitou(this)) {
            startActivity(Intent(this, DisclosureActivity::class.java))
            finish()
            return
        }

        enableEdgeToEdge()
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        Insets.apply(b.root, b.header)

        PointStore.init(this)

        adapter = PointAdapter(
            onToggle = { point, checked -> PointStore.upsert(point.copy(enabled = checked)) },
            onEdit = { point -> showEditor(point) }
        )
        b.list.layoutManager = LinearLayoutManager(this)
        b.list.adapter = adapter

        b.btnAdd.setOnClickListener { launchPicker(null) }
        b.btnToggle.setOnClickListener { AutoClicker.toggle(this) }

        configurarBots()
        configurarPermissoes()
        observar()

        handleIntent(intent)
    }

    // ------------------------------------------------------------------ bots

    private fun configurarBots() {
        b.spBots.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (ignorarSpinner) return
                val bot = PointStore.bots.value.getOrNull(pos) ?: return
                PointStore.selecionarBot(bot.id)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        b.btnBotNovo.setOnClickListener {
            pedirNome(getString(R.string.bot_criar_titulo), "") { nome ->
                PointStore.criarBot(nome)
                toast(getString(R.string.bot_criado, nome))
            }
        }

        b.btnBotRenomear.setOnClickListener {
            val bot = PointStore.botAtual() ?: return@setOnClickListener
            pedirNome(getString(R.string.bot_renomear_titulo), bot.name) { nome ->
                PointStore.renomearBot(bot.id, nome)
            }
        }

        b.btnBotLimits.setOnClickListener { PointStore.botAtual()?.let(::editarLimites) }

        b.btnBotMais.setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                menu.add(0, MENU_DUPLICAR, 0, R.string.bot_duplicar)
                menu.add(0, MENU_EXPORTAR, 1, R.string.backup_exportar)
                menu.add(0, MENU_IMPORTAR, 2, R.string.backup_importar)
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        MENU_DUPLICAR -> duplicarBotAtual()
                        MENU_EXPORTAR -> abrirSeletorDeArquivo { exportLauncher.launch(BACKUP_FILE_NAME) }
                        MENU_IMPORTAR -> abrirSeletorDeArquivo { importLauncher.launch(arrayOf("*/*")) }
                    }
                    true
                }
            }.show()
        }

        b.btnBotExcluir.setOnClickListener {
            val bot = PointStore.botAtual() ?: return@setOnClickListener
            val qtd = PointStore.pontosDoBot(bot.id).size
            val message = if (qtd == 0) {
                getString(R.string.bot_excluir_vazio_msg, bot.name)
            } else {
                resources.getQuantityString(R.plurals.bot_excluir_msg, qtd, bot.name, qtd)
            }
            AlertDialog.Builder(this)
                .setTitle(R.string.bot_excluir_titulo)
                .setMessage(message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ ->
                    if (AutoClicker.running.value) AutoClicker.stop()
                    PointStore.excluirBot(bot.id)
                }
                .show()
        }
    }

    private fun duplicarBotAtual() {
        val bot = PointStore.botAtual() ?: return
        val copia = PointStore.duplicarBot(bot.id, getString(R.string.copy_name, bot.name)) ?: return
        toast(getString(R.string.bot_duplicado, copia.name))
    }

    /**
     * O seletor de arquivos do sistema cobre o app; com o clicador ligado, os
     * toques cairiam nele. Por isso o bot para antes.
     */
    private fun abrirSeletorDeArquivo(abrir: () -> Unit) {
        if (AutoClicker.running.value) AutoClicker.stop()
        runCatching(abrir).onFailure { toast(getString(R.string.backup_sem_seletor)) }
    }

    private fun exportarPara(uri: Uri) {
        val bots = PointStore.bots.value
        val pontos = PointStore.points.value
        lifecycleScope.launch {
            val resultado = withContext(Dispatchers.IO) {
                runCatching {
                    val texto = Backup.encode(bots, pontos)
                    // "wt" trunca: sem isso, sobrescrever um arquivo maior deixa lixo no fim.
                    val arquivo = checkNotNull(contentResolver.openOutputStream(uri, "wt"))
                    arquivo.use { it.write(texto.toByteArray(Charsets.UTF_8)) }
                }
            }
            toast(
                when {
                    resultado.isSuccess -> resources.getQuantityString(R.plurals.backup_exportado, bots.size, bots.size)
                    resultado.exceptionOrNull() is Backup.BackupTooLarge -> getString(R.string.backup_grande_demais)
                    else -> getString(R.string.backup_falha_gravar)
                }
            )
        }
    }

    private fun importarDe(uri: Uri) {
        lifecycleScope.launch {
            val conteudo = withContext(Dispatchers.IO) {
                runCatching {
                    val texto = contentResolver.openInputStream(uri)!!.use { input ->
                        // Lê um pouco além do limite só para detectar arquivo grande demais.
                        val buffer = CharArray(Backup.MAX_CHARS + 1)
                        val reader = input.reader(Charsets.UTF_8)
                        var total = 0
                        while (total < buffer.size) {
                            val n = reader.read(buffer, total, buffer.size - total)
                            if (n < 0) break
                            total += n
                        }
                        String(buffer, 0, total)
                    }
                    Backup.decode(texto)
                }.getOrNull()
            }
            if (conteudo == null) {
                toast(getString(R.string.backup_invalido))
                return@launch
            }
            if (!PointStore.importar(conteudo)) {
                toast(getString(R.string.backup_limite, Backup.MAX_BOTS, Backup.MAX_POINTS))
                return@launch
            }
            val qtd = conteudo.bots.size
            toast(resources.getQuantityString(R.plurals.backup_importado, qtd, qtd))
        }
    }

    private fun editarLimites(bot: Bot) {
        val fields = DialogBotLimitsBinding.inflate(layoutInflater)
        with(fields) {
            etTapLimit.setText(bot.tapLimit.takeIf { it > 0 }?.toString().orEmpty())
            etTimeLimit.setText(bot.timeLimitSeconds.takeIf { it > 0 }?.toString().orEmpty())
            etStartDelay.setText(bot.startDelaySeconds.takeIf { it > 0 }?.toString().orEmpty())
            etJitter.setText(bot.intervalJitterPercent.takeIf { it > 0 }?.toString().orEmpty())
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.bot_limits_title)
            .setView(fields.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .show()

        fun readLimit(field: EditText): Int? {
            val text = field.text.toString().trim()
            val value = if (text.isEmpty()) 0 else text.toIntOrNull()?.takeIf { it >= 0 }
            field.error = if (value == null) getString(R.string.bot_limit_invalid) else null
            return value
        }

        fun readUpTo(field: EditText, max: Int): Int? {
            val text = field.text.toString().trim()
            val value = if (text.isEmpty()) 0 else text.toIntOrNull()?.takeIf { it in 0..max }
            field.error = if (value == null) getString(R.string.bot_option_range, max) else null
            return value
        }

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val taps = readLimit(fields.etTapLimit)
            val seconds = readLimit(fields.etTimeLimit)
            val delay = readUpTo(fields.etStartDelay, Bot.MAX_START_DELAY_SECONDS)
            val jitter = readUpTo(fields.etJitter, Bot.MAX_JITTER_PERCENT)
            if (taps != null && seconds != null && delay != null && jitter != null) {
                PointStore.salvarOpcoes(bot.id, taps, seconds, delay, jitter)
                dialog.dismiss()
            }
        }
    }

    /** Caixa simples de texto, usada para criar e para renomear um bot. */
    private fun pedirNome(titulo: String, valorInicial: String, aoConfirmar: (String) -> Unit) {
        val campo = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            hint = getString(R.string.bot_nome_hint)
            setText(valorInicial)
            setSelection(valorInicial.length)
        }
        val margem = (24 * resources.displayMetrics.density).toInt()
        val caixa = android.widget.FrameLayout(this).apply {
            setPadding(margem, margem / 2, margem, 0)
            addView(campo)
        }

        AlertDialog.Builder(this)
            .setTitle(titulo)
            .setView(caixa)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val nome = campo.text.toString().trim()
                if (nome.isNotBlank()) aoConfirmar(nome)
            }
            .show()
    }

    private fun redesenharBots() {
        val bots = PointStore.bots.value
        val nomes = bots.map { it.name }
        val ad = ArrayAdapter(this, android.R.layout.simple_spinner_item, nomes)
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)

        ignorarSpinner = true
        b.spBots.adapter = ad
        val idx = bots.indexOfFirst { it.id == PointStore.botAtivo.value }
        if (idx >= 0) b.spBots.setSelection(idx)
        ignorarSpinner = false

        // Com um bot só, excluir deixaria a lista vazia; o store recria outro
        // na hora, então o botão só confunde. Melhor escondê-lo.
        b.btnBotExcluir.isEnabled = bots.size > 1
        b.btnBotExcluir.alpha = if (bots.size > 1) 1f else 0.4f
    }

    // --------------------------------------------------------------- fluxos

    private fun observar() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    PointStore.bots.collect { redesenharBots() }
                }
                launch {
                    // A lista mostra só os pontos do bot selecionado, então
                    // precisa reagir tanto a mudanças nos pontos quanto no bot.
                    combine(PointStore.points, PointStore.botAtivo) { todos, botId ->
                        todos.filter { it.botId == botId }
                    }.collect { lista ->
                        adapter.submit(lista)
                        b.tvEmpty.visibility = if (lista.isEmpty()) View.VISIBLE else View.GONE
                        redesenharBots()
                    }
                }
                launch {
                    combine(
                        AutoClicker.running,
                        AutoClicker.clickCount,
                        AutoClicker.capturePermissionNeeded
                    ) { running, count, needsCapture ->
                        Triple(running, count, needsCapture)
                    }.collect { (running, count, needsCapture) ->
                        b.btnToggle.text = getString(if (running) R.string.stop else R.string.start)
                        b.tvStatus.text = when {
                            running && needsCapture -> getString(R.string.status_capture_required)
                            running -> getString(R.string.status_waiting_for_target, count)
                            count > 0 -> getString(R.string.status_stopped_count, count)
                            else -> getString(R.string.status_stopped)
                        }
                        refreshCapturePermission()
                    }
                }
                launch { AutoClicker.messages.collect { toast(it) } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (!::b.isInitialized) return
        val id = intent?.getStringExtra(EXTRA_OPEN_EDITOR_FOR) ?: return
        intent.removeExtra(EXTRA_OPEN_EDITOR_FOR)
        PointStore.find(id)?.let { point ->
            b.root.post { if (!isFinishing && !isDestroyed) showEditor(point) }
        }
    }

    override fun onStart() {
        super.onStart()
        if (::b.isInitialized) {
            isSplitScreen = isInMultiWindowMode
            isVisible = true
            AutoClicker.pauseTiming()
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        isSplitScreen = isInMultiWindowMode
    }

    override fun onResume() {
        super.onResume()
        // Se saímos no onCreate por falta de consentimento, o binding nem existe.
        if (!::b.isInitialized) return
        refreshPermissions()
    }

    override fun onStop() {
        if (::b.isInitialized) {
            lastHiddenAtMs = SystemClock.elapsedRealtime()
            isVisible = false
        }
        super.onStop()
    }

    // ----------------------------------------------------------- permissões

    private fun configurarPermissoes() {
        b.btnPermAccessibility.setOnClickListener { explicarAcessibilidade() }
        b.btnPermOverlay.setOnClickListener { startActivity(Perms.overlaySettingsIntent(this)) }
        b.btnPermNotification.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        b.btnPermCapture.setOnClickListener {
            if (ScreenCapture.ready) {
                CaptureService.stop(this)
                b.root.postDelayed({ refreshPermissions() }, 400)
            } else {
                ProjectionRequestActivity.request(this, autoStart = false)
            }
        }
    }

    /**
     * Passo a passo antes de abrir as configurações do sistema. Testadores
     * confundiam o serviço do app com o TalkBack e não achavam o AutoClique na
     * lista — a explicação vem antes, não num toast que some em 2 s.
     */
    private fun explicarAcessibilidade() {
        // getText (e não getString) preserva o <b> do recurso.
        AlertDialog.Builder(this)
            .setTitle(R.string.a11y_help_title)
            .setMessage(getText(R.string.a11y_help_body))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.a11y_help_open) { _, _ ->
                toast(getString(R.string.msg_find_in_list))
                startActivity(Perms.accessibilitySettingsIntent())
            }
            .show()
    }

    private fun refreshPermissions() {
        fun mark(button: android.widget.Button, granted: Boolean) {
            button.text = if (granted) getString(R.string.granted) else getString(R.string.grant)
            button.alpha = if (granted) 0.5f else 1f
        }
        mark(b.btnPermAccessibility, Perms.isAccessibilityEnabled(this))
        mark(b.btnPermOverlay, Perms.canDrawOverlays(this))
        mark(b.btnPermNotification, Perms.hasNotificationPermission(this))
        refreshCapturePermission()
        b.btnPermNotification.isEnabled = !Perms.hasNotificationPermission(this)
    }

    private fun refreshCapturePermission() {
        val granted = ScreenCapture.ready
        b.btnPermCapture.text = getString(when {
            granted -> R.string.granted
            AutoClicker.capturePermissionNeeded.value -> R.string.reauthorize_capture
            else -> R.string.grant
        })
        b.btnPermCapture.alpha = if (granted) 0.5f else 1f
    }

    // -------------------------------------------------------------- pontos

    /** Abre a mira em tela cheia e manda o app para segundo plano. */
    private fun launchPicker(pointId: String?) {
        if (!Perms.canDrawOverlays(this)) {
            toast(getString(R.string.msg_overlay_first))
            startActivity(Perms.overlaySettingsIntent(this))
            return
        }
        OverlayService.ensureRunning(this)
        OverlayService.showPicker(this, pointId)
        toast(getString(R.string.msg_open_target))
        moveTaskToBack(true)
    }

    private fun showEditor(point: ClickPoint) {
        val d = DialogPointEditorBinding.inflate(LayoutInflater.from(this))

        d.etName.setText(point.name)
        d.etInterval.setText(Tempo.msParaSegundos(point.intervalMs))
        d.etDuration.setText(point.tapDurationMs.toString())
        d.etPoll.setText(Tempo.msParaSegundos(point.pollMs))
        d.tvCoords.text = getString(R.string.editor_position, point.x, point.y)
        d.cbColor.isChecked = point.useColor
        d.sbTolerance.progress = point.tolerance
        d.colorBox.visibility = if (point.useColor) View.VISIBLE else View.GONE
        d.vColor.paintSwatch(point.targetColor)
        d.tvColor.text = if (point.hasColor) getString(R.string.editor_color_saved, hex(point.targetColor))
        else getString(R.string.editor_color_none)
        d.tvTolerance.text = getString(R.string.tolerance_value, getString(R.string.field_tolerance), point.tolerance)

        // Taxa de cliques recalculada a cada tecla digitada.
        fun atualizarTaxa() {
            val ms = Tempo.segundosParaMs(d.etInterval.text.toString())
            d.tvTaxa.text = if (ms == null) "—" else Tempo.cliquesPorSegundo(this, ms)
        }
        atualizarTaxa()
        d.etInterval.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = atualizarTaxa()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        d.cbColor.setOnCheckedChangeListener { _, checked ->
            d.colorBox.visibility = if (checked) View.VISIBLE else View.GONE
        }
        d.sbTolerance.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                d.tvTolerance.text = getString(R.string.tolerance_value, getString(R.string.field_tolerance), value)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.editor_title)
            .setView(d.root)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.delete, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val intervalo = Tempo.segundosParaMs(d.etInterval.text.toString())
                if (intervalo == null) {
                    toast(getString(R.string.editor_interval_invalid))
                    return@setOnClickListener
                }
                // Sem cor gravada o gatilho compararia a tela com targetColor = 0, e o
                // motor ignora o alfa: o ponto só tocaria sobre preto puro.
                if (d.cbColor.isChecked && !point.hasColor) {
                    toast(getString(R.string.editor_color_required))
                    return@setOnClickListener
                }
                val updated = point.copy(
                    name = d.etName.text.toString().ifBlank { point.name },
                    intervalMs = intervalo,
                    tapDurationMs = d.etDuration.text.toString().toLongOrNull()?.coerceIn(1L, 5000L)
                        ?: point.tapDurationMs,
                    pollMs = Tempo.segundosParaMs(d.etPoll.text.toString()) ?: point.pollMs,
                    useColor = d.cbColor.isChecked,
                    tolerance = d.sbTolerance.progress
                )
                PointStore.upsert(updated)
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                PointStore.remove(point.id)
                dialog.dismiss()
            }
        }

        d.btnRemark.setOnClickListener {
            dialog.dismiss()
            launchPicker(point.id)
        }
        d.btnDuplicate.setOnClickListener {
            // Copia o ponto como está salvo; o que foi digitado e não salvo fica de fora.
            val copia = PointStore.duplicar(point.id, getString(R.string.copy_name, point.name))
            dialog.dismiss()
            if (copia != null) toast(getString(R.string.point_duplicado, copia.name))
        }

        dialog.show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
