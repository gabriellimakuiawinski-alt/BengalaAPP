package com.example.access.backend

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.access.BuildConfig
import com.example.access.ai.AiClient
import com.example.access.ai.AiKeys
import com.example.access.ai.AnalysisException
import com.example.access.ai.createAiClient
import com.example.access.assistant.AssistantChat
import com.example.access.audio.Haptics
import com.example.access.audio.Speaker
import com.example.access.bluetooth.AccessBluetoothService
import com.example.access.bluetooth.BengalaBridge
import com.example.access.bluetooth.BengalaListener
import com.example.access.bluetooth.BluetoothAccess
import com.example.access.data.AccessStorage
import com.example.access.data.decodeScaled
import com.example.access.data.rotateJpeg
import com.example.access.update.AppUpdater
import java.io.File
import com.example.access.navigation.ExternalApps
import com.example.access.navigation.NavResult
import com.example.access.navigation.ReturnToApp
import com.example.access.navigation.RouteParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordenador do app. Existe uma única instância por processo, compartilhada pelo serviço
 * Bluetooth (que continua rodando com a tela apagada) e pela interface.
 *
 * Aqui só se ligam as peças; cada uma vive no seu pacote e fala com as outras por contratos:
 *   bluetooth/  -> BengalaListener        ai/         -> AiClient
 *   data/       -> AccessStorage          audio/      -> Speaker, Haptics
 *   navigation/ -> ExternalApps, ReturnToApp, RouteParser
 *   assistant/  -> AssistantChat
 *
 * Quem "mostra" lê [state]; quem "pede" chama as funções públicas (via AccessViewModel).
 */
object AccessRepository {
    private var initialized = false
    private lateinit var context: Context
    private lateinit var storage: AccessStorage
    private lateinit var speaker: Speaker
    private lateinit var haptics: Haptics
    private lateinit var apps: ExternalApps
    private lateinit var returner: ReturnToApp
    @Volatile private lateinit var ai: AiClient
    @Volatile private lateinit var assistant: AssistantChat
    private lateinit var updater: AppUpdater

    /** Versão nova encontrada no GitHub e o APK já baixado dela (se houver). */
    @Volatile private var pendingUpdate: AppUpdater.Found? = null
    @Volatile private var downloadedApk: File? = null
    private var overlayHintShown = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val analysisRunning = AtomicBoolean(false)

    /** Até quando as perguntas ao assistente levam a última foto sem a pessoa pedir (ms). */
    @Volatile private var sceneUntil = 0L

    /** "Parar voz" durante uma resposta em streaming: as frases seguintes não são faladas. */
    @Volatile private var streamMuted = false

    private enum class SpeechPurpose { DESTINATION, ASSISTANT, SCENE }
    private var speechPurpose = SpeechPurpose.DESTINATION

    private val _state = MutableStateFlow(AccessUiState())
    val state: StateFlow<AccessUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<AccessEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<AccessEvent> = _events.asSharedFlow()

    /** Chamado uma vez, na thread principal, pela classe Application. */
    @Synchronized
    fun init(appContext: Context) {
        if (initialized) return
        context = appContext.applicationContext
        storage = AccessStorage(context)
        speaker = Speaker(context)
        haptics = Haptics(context)
        apps = ExternalApps(context) { message(it) }
        returner = ReturnToApp(context)
        buildAi()
        updater = AppUpdater(context, BuildConfig.VERSION_CODE)

        val settings = storage.loadSettings()
        speaker.setRate(settings.speechRate.value)
        _state.update {
            it.copy(
                settings = settings,
                overlayGranted = Settings.canDrawOverlays(context),
                update = it.update.copy(currentVersion = BuildConfig.VERSION_NAME)
            )
        }
        BengalaBridge.listener = bengalaListener
        initialized = true

        // Histórico e imagem podem demorar um pouco: carregam fora da thread principal.
        scope.launch(Dispatchers.IO) {
            val history = storage.loadHistory()
            val lastImage = storage.loadLastImage()
            _state.update { it.copy(history = history, lastImage = lastImage) }
            // Procura versão nova no GitHub no máximo a cada 6 horas.
            val now = System.currentTimeMillis()
            if (settings.autoCheckUpdates && now - storage.lastUpdateCheck > UPDATE_CHECK_INTERVAL_MS) {
                checkForUpdate(silent = true)
            }
        }
    }

    // ---------- Eventos vindos da bengala (serviço Bluetooth) ----------

    private val bengalaListener = object : BengalaListener {
        override fun onConnectionChanged(status: String, connected: Boolean) {
            val before = _state.value.isConnected
            _state.update { it.copy(connectionStatus = status, isConnected = connected) }
            if (before != connected && _state.value.settings.announceConnection) {
                speak(if (connected) "Bengala conectada." else "Bengala desconectada.", interrupt = false)
            }
        }

        override fun onPhotoRequested() {
            setStage(AnalysisStage.REQUESTING)
            buzz { tap() }
            speak("Capturando a foto.")
        }

        override fun onPhotoStarted(bytes: Int) {
            setStage(AnalysisStage.RECEIVING)
        }

        override fun onPhotoReceived(jpeg: ByteArray) {
            handlePhoto(jpeg)
        }

        override fun onPhotoFailed(reason: String) {
            failure(reason)
        }

        override fun onBengalaText(text: String) {
            // PONG / ESP32_OK: o serviço já atualiza o estado da conexão.
        }
    }

    private fun handlePhoto(received: ByteArray) {
        if (!analysisRunning.compareAndSet(false, true)) {
            message("Ainda estou analisando a foto anterior.")
            return
        }
        setStage(AnalysisStage.ANALYZING)
        val stamp = now()
        scope.launch(Dispatchers.IO) {
            try {
                // A câmera fica deitada na bengala: deixa a foto em pé antes de mostrar, salvar e analisar.
                val jpeg = rotateJpeg(received, _state.value.settings.photoRotation.degrees)
                storage.saveLastImage(jpeg, stamp)
                val bitmap = decodeScaled(jpeg)
                _state.update { it.copy(lastImage = bitmap?.let { b -> LastImage(b, stamp, "") }) }

                val detailed = _state.value.settings.detailedAnalysis
                val live = LiveSpeech(vibrate = true) { partial ->
                    // Mostra o texto na tela conforme chega.
                    _state.update { it.copy(lastAnalysis = partial) }
                }
                val outcome: Result<String> = try {
                    Result.success(ai.describe(jpeg, detailed, live::onSentence))
                } catch (e: AnalysisException) {
                    Result.failure(e)
                } catch (e: Exception) {
                    Result.failure(AnalysisException("Não consegui analisar a imagem. Verifique a internet."))
                }
                outcome
                    .onSuccess { completeAnalysis(it, alreadySpoken = live.spoke) }
                    .onFailure { failure(it.message ?: "Não consegui analisar a imagem.") }
            } finally {
                analysisRunning.set(false)
            }
        }
    }

    private fun completeAnalysis(text: String, alreadySpoken: Boolean) {
        storage.saveLastImageAnalysis(text)
        addHistory("Análise do ambiente", text)
        // Nos próximos minutos, perguntas ao assistente já vão com esta foto ("o que tem à direita?").
        sceneUntil = System.currentTimeMillis() + SCENE_WINDOW_MS
        _state.update {
            it.copy(
                lastAnalysis = text,
                lastImage = it.lastImage?.copy(analysis = text),
                stage = AnalysisStage.IDLE,
                assistantUseImage = it.lastImage != null
            )
        }
        if (!alreadySpoken) {
            buzz { success() }
            speak(text)
        }
    }

    /**
     * Fala cada frase assim que a IA a entrega: a primeira corta o "Capturando a foto",
     * as seguintes entram na fila. [onText] recebe o texto acumulado para mostrar na tela.
     */
    private class LiveSpeech(private val vibrate: Boolean = false, private val onText: (String) -> Unit) {
        @Volatile var spoke = false
            private set
        private val shown = StringBuilder()

        init { AccessRepository.streamMuted = false }

        fun onSentence(sentence: String) {
            val first = !spoke
            spoke = true
            synchronized(shown) {
                if (shown.isNotEmpty()) shown.append(' ')
                shown.append(sentence)
                onText(shown.toString())
            }
            if (first && vibrate) AccessRepository.buzz { success() }
            if (!AccessRepository.streamMuted) AccessRepository.speak(sentence, interrupt = first)
        }
    }

    /** Falha na captura, no envio ou na análise: avisa por voz, vibração e mensagem, sem sujar o histórico. */
    private fun failure(reason: String) {
        setStage(AnalysisStage.IDLE)
        buzz { error() }
        speak(reason)
        message(reason)
    }

    private fun setStage(stage: AnalysisStage) {
        _state.update { it.copy(stage = stage) }
    }

    private fun buzz(action: Haptics.() -> Unit) {
        if (_state.value.settings.haptics) haptics.action()
    }

    // ---------- Ações pedidas pela interface ----------

    fun startBluetoothService(reconnect: Boolean = false) {
        if (!_state.value.settings.autoConnect && !reconnect) return
        if (!BluetoothAccess.hasConnectPermission(context)) {
            bengalaListener.onConnectionChanged("Permissão Bluetooth necessária", false)
            return
        }
        val intent = Intent(context, AccessBluetoothService::class.java)
        if (reconnect) intent.action = AccessBluetoothService.ACTION_RECONNECT
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (_: Exception) {
            bengalaListener.onConnectionChanged("Não foi possível iniciar o serviço Bluetooth", false)
        }
    }

    fun requestAnalysis() {
        if (_state.value.stage != AnalysisStage.IDLE) return
        if (!BluetoothAccess.hasConnectPermission(context)) {
            failure("Permita o Bluetooth nas configurações do Android para falar com a bengala.")
            return
        }
        val intent = Intent(context, AccessBluetoothService::class.java)
            .setAction(AccessBluetoothService.ACTION_REQUEST_ANALYSIS)
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (_: Exception) {
            failure("Não foi possível solicitar a foto.")
        }
    }

    fun repeatLastAnalysis() {
        val text = _state.value.lastAnalysis
        speaker.speak(if (text.isBlank()) "Ainda não há nenhuma análise para repetir." else text)
    }

    /** Fala o texto a pedido da pessoa, mesmo com a resposta por voz desligada. */
    fun speakText(text: String) = speaker.speak(text)

    fun stopSpeaking() {
        streamMuted = true
        speaker.stop()
    }

    /** Pergunta o destino em voz alta e, quando termina de falar, pede ao shell para ouvir. */
    fun startVoiceRoute() {
        if (!_state.value.overlayGranted && !overlayHintShown) {
            overlayHintShown = true
            message("Dica: em Configurações, conceda \"Exibir sobre outros apps\" para o ACCESS voltar sozinho depois do Maps.")
        }
        speechPurpose = SpeechPurpose.DESTINATION
        speak("Para onde você quer ir?") {
            _events.tryEmit(AccessEvent.LaunchSpeechRecognizer("Para onde você quer ir?"))
        }
    }

    /** Pergunta "Como posso ajudar?" e ouve a pergunta para o assistente. */
    fun startVoiceAssistant() {
        speechPurpose = SpeechPurpose.ASSISTANT
        speak("Pode falar. Como posso ajudar?") {
            _events.tryEmit(AccessEvent.LaunchSpeechRecognizer("Como posso ajudar?"))
        }
    }

    /** Resultado do reconhecimento de voz (destino de rota ou pergunta ao assistente). */
    fun onSpeechResult(heard: String?) {
        val text = heard?.trim().orEmpty()
        when (speechPurpose) {
            SpeechPurpose.ASSISTANT -> {
                if (text.isBlank()) speak("Não consegui entender. Tente novamente.") else askAssistant(text)
            }
            SpeechPurpose.SCENE -> {
                if (text.isBlank()) speak("Não consegui entender. Tente novamente.") else askAssistant(text, forceImage = true)
            }
            SpeechPurpose.DESTINATION -> {
                if (text.isBlank()) {
                    speak("Não consegui entender o destino. Tente novamente.")
                    return
                }
                val spoken = RouteParser.parse(text)
                if (spoken.destination.isBlank()) {
                    speak("Não ouvi o destino. Toque em ir para e diga o lugar, por exemplo: Avenida Paulista de ônibus.")
                    return
                }
                val mode = spoken.mode ?: _state.value.settings.travelMode
                speak("Destino reconhecido: ${spoken.destination}. Abrindo rota ${mode.spoken}.")
                openRoute(spoken.destination, mode)
            }
        }
    }

    fun onSpeechFailed() {
        speak(
            if (speechPurpose != SpeechPurpose.DESTINATION) "Não consegui ouvir. Tente novamente."
            else "Não foi possível reconhecer o destino."
        )
    }

    /** Abre a rota no Google Maps. Sem [mode], usa o modo escolhido nas configurações. */
    fun openRoute(destination: String, mode: TravelMode = _state.value.settings.travelMode) {
        val clean = destination.trim()
        if (clean.isBlank()) {
            message("Informe um destino primeiro.")
            return
        }
        _state.update { it.copy(lastDestination = clean) }
        when (apps.openRoute(clean, mode)) {
            NavResult.MAPS_NAVIGATION -> {
                addHistory("Rota (${mode.label})", clean)
                returner.scheduleReturn {
                    speak("Rota iniciada no Google Maps. As instruções de voz continuam no Maps.")
                }
            }
            NavResult.MAPS_PREVIEW -> {
                addHistory("Rota (${mode.label})", clean)
                message("Escolha a rota de transporte público na tela do Google Maps.")
            }
            NavResult.WEB -> addHistory("Rota (${mode.label})", clean)
            NavResult.FAILED -> message("Não foi possível abrir o Google Maps. Verifique sua conexão e tente novamente.")
        }
    }

    fun setTravelMode(mode: TravelMode) {
        updateSettings { it.copy(travelMode = mode) }
    }

    // ---------- Assistente dentro do app ----------

    fun setAssistantUseImage(enabled: Boolean) {
        val on = enabled && _state.value.lastImage != null
        // Ligado à mão: continua ligado até a pessoa desligar.
        sceneUntil = if (on) Long.MAX_VALUE else 0L
        _state.update { it.copy(assistantUseImage = on) }
    }

    fun clearAssistantChat() {
        _state.update { it.copy(assistantMessages = emptyList()) }
    }

    /** Pede mais detalhes da última foto analisada, sem tirar outra. */
    fun askMoreDetails() {
        if (_state.value.lastImage == null) {
            speak("Ainda não há imagem analisada. Toque em analisar primeiro.")
            return
        }
        askAssistant("Me dê mais detalhes desse ambiente, com as distâncias aproximadas.", forceImage = true)
    }

    /** Pergunta "O que você quer saber?" e ouve uma pergunta sobre o último ambiente analisado. */
    fun startVoiceSceneQuestion() {
        if (_state.value.lastImage == null) {
            speak("Ainda não há imagem analisada. Toque em analisar primeiro.")
            return
        }
        speechPurpose = SpeechPurpose.SCENE
        speak("O que você quer saber sobre o ambiente?") {
            _events.tryEmit(AccessEvent.LaunchSpeechRecognizer("O que você quer saber sobre o ambiente?"))
        }
    }

    /**
     * Envia a pergunta ao assistente. Vai com a última foto quando [forceImage] é verdadeiro ou
     * quando a chave "usar a última imagem" está ligada (ela desliga sozinha minutos após a análise).
     */
    fun askAssistant(text: String, forceImage: Boolean = false) {
        val question = text.trim()
        val current = _state.value
        if (question.isBlank()) return
        if (current.assistantBusy) {
            message("Ainda estou respondendo a pergunta anterior.")
            return
        }
        val now = System.currentTimeMillis()
        if (forceImage && current.lastImage != null) sceneUntil = maxOf(sceneUntil, now + SCENE_WINDOW_MS)
        val sceneValid = current.lastImage != null && now <= sceneUntil
        val withImage = sceneValid && (forceImage || current.assistantUseImage)
        val description = current.lastImage?.analysis?.takeIf { it.isNotBlank() } ?: current.lastAnalysis

        val history = (current.assistantMessages + ChatMessage(true, question, withImage)).takeLast(50)
        // Marca "ocupado" já, antes de sair desta thread, para um segundo toque não duplicar a pergunta.
        _state.update {
            it.copy(assistantMessages = history, assistantBusy = true, assistantUseImage = withImage || (sceneValid && it.assistantUseImage))
        }
        scope.launch(Dispatchers.IO) {
            val imageBytes = if (withImage) storage.loadLastImageBytes() else null
            // A resposta aparece e é falada frase por frase, conforme chega.
            val live = LiveSpeech { partial ->
                _state.update {
                    it.copy(assistantMessages = (history + ChatMessage(false, partial)).takeLast(50))
                }
            }
            val answer = assistant.ask(history, imageBytes, description, live::onSentence)

            _state.update {
                it.copy(assistantMessages = (history + ChatMessage(false, answer)).takeLast(50), assistantBusy = false)
            }
            if (!live.spoke) speak(assistant.cleanForSpeech(answer))
        }
    }

    fun openGoogleMaps() = apps.openGoogleMaps()
    fun openOverlaySettings() = apps.openOverlaySettings()

    fun refreshPermissions() {
        _state.update { it.copy(overlayGranted = Settings.canDrawOverlays(context)) }
    }

    fun clearHistory() {
        storage.saveHistory(emptyList())
        _state.update { it.copy(history = emptyList()) }
    }

    fun clearLastImage() {
        scope.launch(Dispatchers.IO) { storage.clearLastImage() }
        _state.update { it.copy(lastImage = null, assistantUseImage = false) }
    }

    // ---------- Chaves da IA ----------

    /**
     * Cria a IA com as chaves digitadas nos Ajustes. Se não houver, usa as do local.properties
     * (só existem em builds feitos no próprio computador; o APK do GitHub vem sem chave).
     */
    private fun buildAi() {
        val nvidia = storage.loadNvidiaKey().ifBlank { BuildConfig.NVIDIA_API_KEY }
        val gemini = storage.loadGeminiKey().ifBlank { BuildConfig.GEMINI_API_KEY }
        val client = createAiClient(
            AiKeys(
                nvidiaKey = nvidia,
                nvidiaModels = BuildConfig.NVIDIA_MODELS,
                nvidiaChatModels = BuildConfig.NVIDIA_CHAT_MODELS,
                geminiKey = gemini,
                geminiModels = BuildConfig.GEMINI_MODELS,
                openRouterKey = BuildConfig.OPENROUTER_API_KEY
            )
        )
        ai = client
        assistant = AssistantChat(client)
        _state.update { it.copy(aiKeys = AiKeyStatus(nvidia = nvidia.isNotBlank(), gemini = gemini.isNotBlank())) }
    }

    fun saveAiKeys(nvidia: String?, gemini: String?) {
        storage.saveAiKeys(nvidia, gemini)
        buildAi()
        val keys = _state.value.aiKeys
        speak(
            when {
                keys.nvidia && keys.gemini -> "Chaves salvas. A NVIDIA analisa e o Gemini fica de reserva."
                keys.nvidia -> "Chave da NVIDIA salva."
                keys.gemini -> "Chave do Gemini salva."
                else -> "Nenhuma chave de IA configurada. A análise não vai funcionar sem uma chave."
            }
        )
    }

    // ---------- Atualização pelo GitHub ----------

    private fun setUpdate(transform: (UpdateState) -> UpdateState) {
        _state.update { it.copy(update = transform(it.update)) }
    }

    /** [silent]: verificação automática, só avisa se houver versão nova. */
    fun checkForUpdate(silent: Boolean) {
        if (_state.value.update.busy) return
        setUpdate { it.copy(busy = true, status = if (silent) "" else "Procurando versão nova...") }
        scope.launch(Dispatchers.IO) {
            try {
                val found = updater.check()
                storage.lastUpdateCheck = System.currentTimeMillis()
                pendingUpdate = found
                if (found != null) {
                    setUpdate { it.copy(available = found.update, status = "", busy = false) }
                    speak("Tem uma versão nova do ACCESS, a ${found.update.versionName}. Toque em Atualizar para instalar.")
                } else {
                    setUpdate {
                        it.copy(available = null, busy = false, status = if (silent) "" else "Você já tem a versão mais nova.")
                    }
                    if (!silent) speak("Você já tem a versão mais nova.")
                }
            } catch (e: Exception) {
                val reason = (e as? AppUpdater.UpdateException)?.message ?: "Não consegui procurar atualização agora."
                setUpdate { it.copy(busy = false, status = if (silent) "" else reason) }
                if (!silent) speak(reason)
            }
        }
    }

    /** Baixa a versão nova e abre o instalador do Android. */
    fun installUpdate() {
        val found = pendingUpdate
        if (found == null) {
            checkForUpdate(silent = false)
            return
        }
        if (_state.value.update.busy) return
        if (!updater.canInstall()) {
            speak("Permita que o ACCESS instale atualizações. Depois volte e toque em Atualizar de novo.")
            try { updater.openInstallPermission() } catch (_: Exception) {
                message("Abra as configurações do Android e permita que o ACCESS instale apps.")
            }
            return
        }
        val ready = downloadedApk?.takeIf { it.exists() && it.name.contains(found.update.versionName) }
        if (ready != null) {
            openInstaller(ready)
            return
        }
        setUpdate { it.copy(busy = true, status = "Baixando a versão ${found.update.versionName}...") }
        speak("Baixando a atualização.")
        scope.launch(Dispatchers.IO) {
            try {
                val apk = updater.download(found) { percent ->
                    if (percent >= 0) setUpdate { it.copy(status = "Baixando: $percent%") }
                }
                downloadedApk = apk
                setUpdate { it.copy(busy = false, status = "Pronto para instalar.") }
                openInstaller(apk)
            } catch (e: Exception) {
                val reason = (e as? AppUpdater.UpdateException)?.message ?: "Não consegui baixar a atualização."
                setUpdate { it.copy(busy = false, status = reason) }
                speak(reason)
            }
        }
    }

    private fun openInstaller(apk: File) {
        speak("Abrindo o instalador. Confirme a atualização.")
        try {
            updater.install(apk)
        } catch (_: Exception) {
            message("Não consegui abrir o instalador do Android.")
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val updated = transform(_state.value.settings)
        storage.saveSettings(updated)
        speaker.setRate(updated.speechRate.value)
        _state.update { it.copy(settings = updated) }
    }

    // ---------- Utilidades internas ----------

    /** Fala respeitando a configuração "Resposta por voz". */
    fun speak(text: String, interrupt: Boolean = true, onFinished: (() -> Unit)? = null) {
        if (_state.value.settings.voiceEnabled) speaker.speak(text, interrupt, onFinished) else onFinished?.invoke()
    }

    fun message(text: String) {
        _events.tryEmit(AccessEvent.ShowMessage(text))
    }

    @Synchronized
    private fun addHistory(title: String, text: String) {
        val updated = (listOf(HistoryItem(title, now(), text)) + _state.value.history).take(100)
        storage.saveHistory(updated)
        _state.update { it.copy(history = updated) }
    }

    private const val SCENE_WINDOW_MS = 5 * 60 * 1000L
    private const val UPDATE_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

    private fun now(): String =
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date())
}
