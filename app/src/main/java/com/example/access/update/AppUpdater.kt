package com.example.access.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.access.backend.AppUpdate
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Atualização do ACCESS pelas Releases do GitHub.
 *
 * O GitHub Actions publica cada APK numa Release com a etiqueta "v3.2.<código>", em que <código>
 * é o versionCode do APK. O app compara esse número com o seu e, se for maior, baixa o APK
 * e abre o instalador do Android (a pessoa confirma a instalação).
 */
internal class AppUpdater(
    private val context: Context,
    private val currentVersionCode: Int,
    private val repo: String = "gabriellimakuiawinski-alt/BengalaAPP"
) {
    class UpdateException(message: String) : Exception(message)

    /** Versão encontrada + endereço do APK. */
    class Found(val update: AppUpdate, val apkUrl: String)

    private val updatesDir = File(context.cacheDir, "updates")

    /** Bloqueia. Devolve a versão nova, ou null se o app já está na mais recente. */
    fun check(): Found? {
        val body = get("https://api.github.com/repos/$repo/releases/latest")
            ?: return null // 404: ainda não há nenhuma Release publicada
        val json = JSONObject(body)
        val tag = json.optString("tag_name")
        val code = versionCodeFromTag(tag) ?: return null
        if (code <= currentVersionCode) return null
        val assets = json.optJSONArray("assets") ?: return null
        var apkUrl: String? = null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                apkUrl = asset.optString("browser_download_url")
                break
            }
        }
        if (apkUrl.isNullOrBlank()) return null
        val name = tag.removePrefix("v")
        val notes = json.optString("body").lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return Found(AppUpdate(name, code, notes), apkUrl)
    }

    /** Bloqueia. Baixa o APK e devolve o arquivo. [onProgress] recebe de 0 a 100 (-1 se o tamanho for desconhecido). */
    fun download(found: Found, onProgress: (Int) -> Unit): File {
        updatesDir.mkdirs()
        updatesDir.listFiles()?.forEach { it.delete() }
        val target = File(updatesDir, "ACCESS-${found.update.versionName}.apk")
        val conn = open(found.apkUrl)
        try {
            if (conn.responseCode !in 200..299) throw UpdateException("O GitHub não entregou o arquivo (erro ${conn.responseCode}).")
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPercent = -2
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        val percent = if (total > 0) (done * 100 / total).toInt() else -1
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent)
                        }
                    }
                }
            }
        } catch (e: IOException) {
            target.delete()
            throw UpdateException("O download parou. Verifique a internet e tente de novo.")
        } finally {
            conn.disconnect()
        }
        return target
    }

    /** O Android só deixa o ACCESS instalar APKs depois que a pessoa permite isso uma vez. */
    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** Abre a tela do Android para permitir "Instalar apps desconhecidos" para o ACCESS. */
    fun openInstallPermission() {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Abre o instalador do Android com o APK baixado. */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    // ---------- HTTP ----------

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "ACCESS-app")
        }

    private fun get(url: String): String? {
        val conn = open(url)
        try {
            val code = conn.responseCode
            if (code == 404) return null
            if (code == 403 || code == 429) throw UpdateException("O GitHub pediu para esperar um pouco. Tente mais tarde.")
            if (code !in 200..299) throw UpdateException("Não consegui falar com o GitHub (erro $code).")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: IOException) {
            throw UpdateException("Sem conexão com a internet.")
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        /** "v3.2.105" -> 105. O último número da etiqueta é o versionCode. */
        fun versionCodeFromTag(tag: String): Int? =
            Regex("(\\d+)\\s*$").find(tag.trim())?.groupValues?.get(1)?.toIntOrNull()
    }
}
