package com.example.access.ai

import org.json.JSONObject

/*
 * Peças em Kotlin puro (sem Android) usadas pelo streaming da NVIDIA.
 * Testadas em app/src/test/.../ai/StreamTextTest.kt.
 */

/**
 * Lê uma linha do fluxo SSE ("data: {...}") e devolve o pedaço de texto que ela traz.
 * Devolve null para linhas sem texto (comentários, keep-alive, "[DONE]", raciocínio interno).
 */
internal fun sseDelta(line: String): String? {
    val trimmed = line.trim()
    if (!trimmed.startsWith("data:")) return null
    val data = trimmed.removePrefix("data:").trim()
    if (data.isEmpty() || data == "[DONE]") return null
    return try {
        val choice = JSONObject(data).optJSONArray("choices")?.optJSONObject(0) ?: return null
        val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: return null
        // "reasoning_content" (pensamento do modelo) é ignorado de propósito.
        if (delta.isNull("content")) null else delta.optString("content", "").ifEmpty { null }
    } catch (_: Exception) {
        null
    }
}

/** Indica se a linha SSE marca o fim da resposta. */
internal fun sseDone(line: String): Boolean = line.trim() == "data: [DONE]" || line.trim() == "data:[DONE]"

/**
 * Junta os pedaços que chegam do streaming e entrega FRASES completas assim que ficam prontas,
 * para a voz começar a falar antes de a resposta inteira chegar.
 *
 * Também remove blocos <think>...</think> que alguns modelos escrevem antes da resposta.
 */
internal class SentenceStream(
    private val minChars: Int = 24,
    private val onSentence: (String) -> Unit
) {
    private val pending = StringBuilder()
    private val full = StringBuilder()
    private var inThink = false
    private var thinkBuffer = StringBuilder()
    var emitted = 0
        private set

    /** Texto já recebido (sem o raciocínio), útil para mostrar ou salvar no fim. */
    val text: String get() = full.toString().replace(Regex("[*_#`]+"), "").trim()

    /** Pedaço final que pode ser o começo de "<think>" (ex.: "<th"): espera o próximo pedaço. */
    private var carry = ""

    fun push(chunk: String) {
        var rest = carry + chunk
        carry = ""
        while (rest.isNotEmpty()) {
            if (inThink) {
                thinkBuffer.append(rest)
                val end = thinkBuffer.indexOf(THINK_END)
                if (end < 0) return
                rest = thinkBuffer.substring(end + THINK_END.length)
                thinkBuffer = StringBuilder()
                inThink = false
                continue
            }
            val start = rest.indexOf(THINK_START)
            if (start >= 0) {
                append(rest.substring(0, start))
                inThink = true
                rest = rest.substring(start + THINK_START.length)
                continue
            }
            val hold = partialTagLength(rest)
            append(rest.substring(0, rest.length - hold))
            carry = rest.substring(rest.length - hold)
            rest = ""
        }
    }

    private fun partialTagLength(text: String): Int {
        for (len in minOf(THINK_START.length - 1, text.length) downTo 1) {
            if (THINK_START.startsWith(text.substring(text.length - len))) return len
        }
        return 0
    }

    private fun append(piece: String) {
        if (piece.isEmpty()) return
        full.append(piece)
        pending.append(piece)
        flushSentences()
    }

    /** Fala tudo o que sobrou no fim da resposta. */
    fun finish() {
        if (!inThink && carry.isNotEmpty()) append(carry)
        carry = ""
        val last = cleanSentence(pending.toString())
        pending.setLength(0)
        if (last.isNotEmpty()) emit(last)
    }

    private fun flushSentences() {
        while (true) {
            val cut = findCut(pending) ?: return
            val sentence = cleanSentence(pending.substring(0, cut))
            pending.delete(0, cut)
            if (sentence.isNotEmpty()) emit(sentence)
        }
    }

    private fun emit(sentence: String) {
        emitted++
        onSentence(sentence)
    }

    /**
     * Posição logo depois de um fim de frase (. ! ? ou quebra de linha) seguido de espaço,
     * desde que a frase já tenha [minChars] letras (evita cortar em "Sr." ou "1.").
     */
    private fun findCut(buffer: CharSequence): Int? {
        for (i in 0 until buffer.length - 1) {
            val c = buffer[i]
            val next = buffer[i + 1]
            val ends = (c == '.' || c == '!' || c == '?' || c == ';') && next.isWhitespace()
            val newline = c == '\n'
            if ((ends || newline) && i + 1 >= minChars) return i + 1
        }
        return null
    }

    private fun cleanSentence(raw: String): String =
        raw.replace(Regex("[*_#`]+"), "").replace(Regex("\\s+"), " ").trim()

    private companion object {
        const val THINK_START = "<think>"
        const val THINK_END = "</think>"
    }
}
