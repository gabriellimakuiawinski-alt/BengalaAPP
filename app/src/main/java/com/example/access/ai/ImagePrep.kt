package com.example.access.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/**
 * Deixa a foto leve antes de enviar à IA: menos bytes = upload mais rápido e resposta mais rápida.
 * A API gratuita da NVIDIA também recusa imagens grandes enviadas direto no pedido (base64),
 * por isso o JPEG final fica abaixo de [maxBytes].
 */
internal object ImagePrep {
    fun forAi(jpeg: ByteArray, maxSide: Int = 1024, maxBytes: Int = 120_000): ByteArray {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            if (longest <= 0) return jpeg
            if (longest <= maxSide && jpeg.size <= maxBytes) return jpeg

            var sample = 1
            while (longest / (sample * 2) >= maxSide) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return jpeg
            val scale = maxSide.toFloat() / maxOf(decoded.width, decoded.height)
            val bitmap = if (scale < 1f) {
                Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt(), (decoded.height * scale).toInt(), true)
                    .also { if (it !== decoded) decoded.recycle() }
            } else decoded

            var quality = 82
            var out: ByteArray
            do {
                out = ByteArrayOutputStream().use { stream ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
                    stream.toByteArray()
                }
                quality -= 12
            } while (out.size > maxBytes && quality >= 40)
            bitmap.recycle()
            out
        } catch (_: Throwable) {
            jpeg
        }
    }
}
