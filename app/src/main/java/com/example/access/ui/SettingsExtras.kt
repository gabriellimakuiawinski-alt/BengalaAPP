package com.example.access.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.access.backend.AccessActions
import com.example.access.backend.AccessUiState

/** Chaves da IA digitadas no próprio app (o APK do GitHub vem sem chave). */
@Composable
internal fun AiKeysCard(state: AccessUiState, actions: AccessActions) {
    val c = Ax.colors
    var nvidia by rememberSaveable { mutableStateOf("") }
    var gemini by rememberSaveable { mutableStateOf("") }
    val keys = state.aiKeys

    AxCard(highlight = !keys.nvidia && !keys.gemini) {
        Text("Chaves da IA", color = c.text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(4.dp))
        Text(
            "NVIDIA: " + (if (keys.nvidia) "configurada" else "não configurada") +
                ". Gemini: " + (if (keys.gemini) "configurada" else "não configurada") + ".",
            color = if (keys.nvidia || keys.gemini) c.success else c.warning,
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "As chaves ficam guardadas só neste celular. Deixe um campo vazio para manter a chave atual.",
            color = c.muted, fontSize = 14.sp, lineHeight = 20.sp
        )
        Spacer(Modifier.height(12.dp))
        KeyField("Chave da NVIDIA (começa com nvapi-)", nvidia) { nvidia = it }
        Spacer(Modifier.height(10.dp))
        KeyField("Chave do Gemini (reserva, opcional)", gemini) { gemini = it }
        Spacer(Modifier.height(12.dp))
        PrimaryButton(
            "Salvar chaves",
            {
                actions.saveAiKeys(nvidia.ifBlank { null }, gemini.ifBlank { null })
                nvidia = ""
                gemini = ""
            },
            Modifier.fillMaxWidth(),
            IconKind.Check,
            enabled = nvidia.isNotBlank() || gemini.isNotBlank()
        )
    }
}

@Composable
private fun KeyField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        textStyle = TextStyle(fontSize = 17.sp),
        colors = axTextFieldColors()
    )
}

/** Versão atual, versão nova no GitHub e o botão de atualizar. */
@Composable
internal fun UpdateCard(state: AccessUiState, actions: AccessActions) {
    val c = Ax.colors
    val u = state.update
    AxCard(highlight = u.available != null) {
        Text("Atualizações", color = c.text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(4.dp))
        Text("Versão instalada: ${u.currentVersion}", color = c.muted, fontSize = 15.sp)
        u.available?.let { new ->
            Spacer(Modifier.height(4.dp))
            Text("Versão nova disponível: ${new.versionName}", color = c.success, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (new.notes.isNotBlank()) {
                Text(new.notes, color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
            }
        }
        if (u.status.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                u.status,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = c.text, fontSize = 15.sp
            )
        }
        Spacer(Modifier.height(12.dp))
        if (u.available != null) {
            PrimaryButton("Atualizar agora", { actions.installUpdate() }, Modifier.fillMaxWidth(), IconKind.Refresh, enabled = !u.busy)
        } else {
            SecondaryButton("Procurar atualização", { actions.checkForUpdate() }, Modifier.fillMaxWidth(), IconKind.Refresh, enabled = !u.busy)
        }
        Spacer(Modifier.height(4.dp))
        SettingSwitch(
            "Procurar sozinho",
            "Ao abrir o app, confere se saiu uma versão nova no GitHub.",
            state.settings.autoCheckUpdates
        ) { actions.setAutoCheckUpdates(it) }
    }
}

/** Aviso no Início quando há versão nova. */
@Composable
internal fun UpdateBanner(state: AccessUiState, actions: AccessActions) {
    val c = Ax.colors
    val new = state.update.available ?: return
    AxCard(highlight = true) {
        Text("Versão nova: ${new.versionName}", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        if (state.update.status.isNotBlank()) {
            Text(
                state.update.status,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = c.muted, fontSize = 14.sp
            )
        }
        Spacer(Modifier.height(10.dp))
        PrimaryButton("Atualizar o ACCESS", { actions.installUpdate() }, Modifier.fillMaxWidth(), IconKind.Refresh, enabled = !state.update.busy)
    }
}

/** Aviso no Início quando falta a chave da IA. */
@Composable
internal fun MissingKeyBanner(state: AccessUiState, onOpenSettings: () -> Unit) {
    val c = Ax.colors
    if (state.aiKeys.nvidia || state.aiKeys.gemini) return
    AxCard(highlight = true) {
        Text("Falta a chave da IA", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text(
            "Sem ela o ACCESS não consegue descrever o ambiente. Digite a chave da NVIDIA em Ajustes.",
            color = c.muted, fontSize = 14.sp, lineHeight = 20.sp
        )
        Spacer(Modifier.height(10.dp))
        SecondaryButton("Abrir Ajustes", onOpenSettings, Modifier.fillMaxWidth(), IconKind.Settings)
    }
}
