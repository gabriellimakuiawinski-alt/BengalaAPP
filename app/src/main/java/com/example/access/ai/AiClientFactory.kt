package com.example.access.ai

/** Chaves e modelos lidos do local.properties (via BuildConfig). */
internal class AiKeys(
    val nvidiaKey: String,
    val nvidiaModels: String,
    val nvidiaChatModels: String,
    val geminiKey: String,
    val geminiModels: String,
    val openRouterKey: String
)

/**
 * Escolhe a IA conforme as chaves configuradas no local.properties:
 *  1. NVIDIA_API_KEY      -> NVIDIA (build.nvidia.com). Se GEMINI_API_KEY também existir,
 *                            o Gemini vira reserva automática quando a NVIDIA falhar.
 *  2. GEMINI_API_KEY      -> Gemini direto (chave gratuita do Google AI Studio)
 *  3. OPENROUTER_API_KEY  -> OpenRouter
 *  4. nenhuma             -> o cliente da NVIDIA avisa, por voz e texto, que falta a chave
 */
internal fun createAiClient(keys: AiKeys): AiClient {
    val gemini = keys.geminiKey.takeIf { it.isNotBlank() }?.let { GeminiClient(it, keys.geminiModels.split(',')) }
    val openRouter = keys.openRouterKey.takeIf { it.isNotBlank() }?.let { OpenRouterClient(it) }
    val backup: AiClient? = gemini ?: openRouter

    if (keys.nvidiaKey.isNotBlank() || backup == null) {
        val nvidia = NvidiaClient(keys.nvidiaKey, keys.nvidiaModels.split(','), keys.nvidiaChatModels.split(','))
        return if (backup != null) FallbackAiClient(nvidia, backup) else nvidia
    }
    return backup
}
