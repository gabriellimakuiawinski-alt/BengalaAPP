package com.example.access.ai

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * IA pela API gratuita da NVIDIA (build.nvidia.com), no formato da OpenAI (chat/completions).
 *
 * - [visionModels]: modelos que enxergam imagem. Se um não existir mais para a chave, estiver
 *   sem cota ou fora do ar, o app tenta o próximo da lista.
 * - [chatModels]: modelos para conversa sem imagem (assistente comum).
 * - A resposta chega em streaming: cada frase é entregue a [onSentence] assim que fica pronta,
 *   e a voz começa a falar enquanto o resto ainda está chegando.
 */
internal class NvidiaClient(
    private val apiKey: String,
    visionModels: List<String>,
    chatModels: List<String>
) : AiClient {

    private val vision = visionModels.clean().ifEmpty { DEFAULT_VISION }
    private val chat = chatModels.clean().ifEmpty { vision }

    private fun List<String>.clean() = map { it.trim() }.filter { it.isNotEmpty() }

    /** Este modelo não serve agora (inexistente, sem cota, não aceita o pedido): tenta o próximo. */
    private class SkipModel(val reason: Reason) : Exception()
    private enum class Reason { MISSING, QUOTA, BUSY, TIMEOUT, OFFLINE, REJECTED }

    // ---------- Descrição do ambiente ----------

    override fun describe(jpeg: ByteArray, detailed: Boolean, onSentence: ((String) -> Unit)?): String {
        val image = ImagePrep.forAi(jpeg)
        val instructions = if (detailed) Prompts.DESCRIBE_DETAILED else Prompts.DESCRIBE_SHORT
        // As instruções vão dentro da mensagem do usuário: alguns modelos de visão da NVIDIA
        // recusam a mensagem "system" quando há imagem.
        val content = JSONArray()
            .put(textPart(instructions.trim() + "\n\nDescreva agora o que a câmera da bengala está vendo."))
            .put(imagePart(image))
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", content))
        return run(vision, messages, maxTokens = if (detailed) 320 else 150, temperature = 0.2, onSentence = onSentence)
    }

    // ---------- Assistente (com ou sem imagem) ----------

    override fun chat(history: List<AiMessage>, imageJpeg: ByteArray?, onSentence: ((String) -> Unit)?): String {
        val recent = history.takeLast(14).dropWhile { !it.fromUser }
        if (recent.isEmpty()) throw AnalysisException("Não ouvi nenhuma pergunta.")
        val messages = JSONArray()
        val image = imageJpeg?.let { ImagePrep.forAi(it) }

        if (image == null) {
            messages.put(JSONObject().put("role", "system").put("content", Prompts.ASSISTANT.trim()))
        }
        recent.forEachIndexed { index, message ->
            val isLast = index == recent.lastIndex
            when {
                message.fromUser && isLast && image != null -> {
                    // Com imagem: instruções + pergunta + foto na mesma mensagem (compatível com todos os modelos).
                    val text = Prompts.ASSISTANT_WITH_IMAGE.trim() + "\n\nPergunta da pessoa: " + message.text
                    messages.put(
                        JSONObject().put("role", "user")
                            .put("content", JSONArray().put(textPart(text)).put(imagePart(image)))
                    )
                }
                else -> messages.put(
                    JSONObject().put("role", if (message.fromUser) "user" else "assistant").put("content", message.text)
                )
            }
        }
        val models = if (image != null) vision else chat
        return run(models, messages, maxTokens = 450, temperature = 0.4, onSentence = onSentence)
    }

    // ---------- HTTP ----------

    private fun textPart(text: String) = JSONObject().put("type", "text").put("text", text)

    private fun imagePart(jpeg: ByteArray): JSONObject = JSONObject().put("type", "image_url").put(
        "image_url",
        JSONObject().put("url", "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP))
    )

    private fun run(
        models: List<String>,
        messages: JSONArray,
        maxTokens: Int,
        temperature: Double,
        onSentence: ((String) -> Unit)?
    ): String {
        val key = apiKey.trim()
        if (key.isBlank()) {
            throw AnalysisException("Configure NVIDIA_API_KEY no arquivo local.properties e recompile o app.")
        }
        var last = Reason.MISSING
        for (model in models) {
            val payload = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("max_tokens", maxTokens)
                .put("temperature", temperature)
                .put("top_p", 0.9)
                .put("stream", true)
                .toString()
                .toByteArray(Charsets.UTF_8)
            for (attempt in 1..2) {
                val sentences = SentenceStream { onSentence?.invoke(it) }
                try {
                    return stream(model, key, payload, sentences)
                } catch (e: SkipModel) {
                    last = e.reason
                    // Se a pessoa já ouviu parte da resposta, devolve o que chegou em vez de recomeçar.
                    if (sentences.emitted > 0) {
                        sentences.finish()
                        return sentences.text
                    }
                    // Servidor ocupado (5xx) costuma passar rápido: tenta de novo no mesmo modelo.
                    // Demora sem resposta: melhor pular logo para o próximo modelo.
                    val retrySameModel = attempt == 1 && e.reason == Reason.BUSY
                    if (!retrySameModel) break
                    try { Thread.sleep(RETRY_DELAY_MS) } catch (_: InterruptedException) { break }
                }
            }
        }
        throw AnalysisException(
            when (last) {
                Reason.OFFLINE -> "Sem conexão com a internet. Verifique a rede e tente de novo."
                Reason.QUOTA -> "O limite gratuito da NVIDIA acabou por agora. Espere um minuto e tente de novo."
                Reason.BUSY, Reason.TIMEOUT -> "A IA da NVIDIA está ocupada. Tente novamente em instantes."
                Reason.REJECTED -> "A NVIDIA não aceitou o pedido. Tente outra foto ou confira NVIDIA_MODELS."
                Reason.MISSING -> "Nenhum modelo da NVIDIA está disponível para esta chave. Confira NVIDIA_MODELS."
            }
        )
    }

    /** Faz o pedido em streaming e devolve o texto completo. */
    private fun stream(model: String, key: String, payload: ByteArray, sentences: SentenceStream): String {
        val conn = (URL(URL_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            // Tempo máximo sem receber nada (o primeiro pedaço pode demorar no plano gratuito).
            readTimeout = 25_000
            doOutput = true
            setFixedLengthStreamingMode(payload.size)
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream")
        }
        try {
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val body = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                handleError(code, body)
            }
            val type = conn.contentType.orEmpty()
            if (!type.contains("event-stream")) {
                // Alguns modelos ignoram "stream" e devolvem a resposta inteira de uma vez.
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val text = JSONObject(body).optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content").orEmpty()
                sentences.push(text)
            } else {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (sseDone(line)) break
                        sseDelta(line)?.let { sentences.push(it) }
                    }
                }
            }
            sentences.finish()
            val answer = sentences.text
            if (answer.isBlank()) throw SkipModel(Reason.REJECTED)
            return answer
        } catch (e: SkipModel) {
            throw e
        } catch (e: AnalysisException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw SkipModel(Reason.TIMEOUT)
        } catch (e: IOException) {
            throw SkipModel(Reason.OFFLINE)
        } catch (e: Exception) {
            throw SkipModel(Reason.REJECTED)
        } finally {
            conn.disconnect()
        }
    }

    private fun handleError(code: Int, body: String): Nothing {
        when (code) {
            401, 403 -> throw AnalysisException(
                "A NVIDIA recusou a chave (erro $code). Confira NVIDIA_API_KEY no local.properties."
            )
            404, 410 -> throw SkipModel(Reason.MISSING)
            429 -> throw SkipModel(Reason.QUOTA)
            400, 413, 415, 422 -> {
                if (body.contains("api key", ignoreCase = true) || body.contains("unauthorized", ignoreCase = true)) {
                    throw AnalysisException("A NVIDIA recusou a chave. Confira NVIDIA_API_KEY no local.properties.")
                }
                throw SkipModel(Reason.REJECTED)
            }
            408, 500, 502, 503, 504 -> throw SkipModel(Reason.BUSY)
            else -> throw SkipModel(Reason.REJECTED)
        }
    }

    private companion object {
        const val URL_API = "https://integrate.api.nvidia.com/v1/chat/completions"
        const val RETRY_DELAY_MS = 800L
        val DEFAULT_VISION = listOf(
            "meta/llama-4-maverick-17b-128e-instruct",
            "google/gemma-3-27b-it",
            "meta/llama-3.2-90b-vision-instruct"
        )
    }
}
