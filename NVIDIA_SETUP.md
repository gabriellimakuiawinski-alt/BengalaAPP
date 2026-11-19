# ACCESS v3.1 — IA da NVIDIA

## Configurar no app (APK baixado do GitHub)

Abra **Ajustes → Chaves da IA**, cole a chave da NVIDIA (e, se quiser, a do Gemini) e toque em
**Salvar chaves**. Pronto: não precisa recompilar nada.

## Configurar no computador (2 minutos)

1. Abra o `local.properties` na raiz do projeto (o Android Studio cria esse arquivo com `sdk.dir=...`).
2. Acrescente a linha, com a sua chave (começa com `nvapi-`):
   ```
   NVIDIA_API_KEY=nvapi-sua-chave
   ```
3. Opcional, mas recomendado: mantenha também `GEMINI_API_KEY=...`. Ele vira **reserva automática**
   quando a NVIDIA estiver ocupada ou o limite gratuito acabar.
4. No Android Studio: **File → Sync Project with Gradle Files** e depois **Run**.

A chave fica só no `local.properties`, que não vai para o Git (está no `.gitignore`).

## O que mudou

- **Resposta mais rápida**: a foto é reduzida (até 1024 px, cerca de 120 KB) antes do envio e a
  resposta chega em *streaming*. A voz começa a falar a primeira frase enquanto o resto ainda chega,
  e o texto aparece na tela aos poucos.
- **Distância aproximada**: a descrição diz "a cerca de 2 metros", "uns 3 metros", "longe".
  São estimativas da IA a partir da foto, não uma medição: servem de orientação, não de garantia.
- **Mais detalhes do mesmo ambiente**: depois de cada análise aparecem os botões
  **Mais detalhes** (descrição mais completa da mesma foto) e **Perguntar** (pergunta por voz, como
  "o que tem à direita?" ou "a porta está aberta?"). As respostas ficam na aba Assistente.
- **Perguntas seguidas**: por 5 minutos depois de cada análise, as perguntas no Assistente já vão
  com a foto e com a descrição feita. A chave "Perguntar sobre a última imagem" mostra isso e pode
  ser desligada; ligada à mão, fica ligada até você desligar.
- **Chat comum**: com a chave desligada, o Assistente funciona como uma IA de conversa normal,
  sobre qualquer assunto.

## Modelos

Padrão (o app tenta na ordem e pula o que não responder):

| Uso              | Modelos                                                                 |
|------------------|-------------------------------------------------------------------------|
| Imagem           | `meta/llama-4-maverick-17b-128e-instruct`, `google/gemma-3-27b-it`, `meta/llama-3.2-90b-vision-instruct` |
| Conversa comum   | `meta/llama-4-maverick-17b-128e-instruct`, `meta/llama-3.3-70b-instruct` |

Para trocar, use `NVIDIA_MODELS` e `NVIDIA_CHAT_MODELS` no `local.properties` (nomes iguais aos do
build.nvidia.com, separados por vírgula). Se a NVIDIA tirar um modelo do catálogo, o app pula para o
próximo sozinho.

## Limites do plano gratuito

- Cerca de 40 pedidos por minuto por conta (somando todos os modelos). Uso normal da bengala fica bem abaixo.
- O plano gratuito é para testes e protótipos. Para um produto vendido, o caminho é um servidor próprio
  que guarde a chave (o app chamaria esse servidor implementando outro `AiClient`).

## Erros que o app fala

| Mensagem                                   | O que fazer                                   |
|--------------------------------------------|-----------------------------------------------|
| "Configure NVIDIA_API_KEY..."              | A chave não está no `local.properties`. Coloque e recompile. |
| "A NVIDIA recusou a chave..."              | Chave errada ou revogada. Gere outra no build.nvidia.com. |
| "O limite gratuito da NVIDIA acabou..."    | Espere um minuto (ou configure o Gemini como reserva). |
| "Nenhum modelo da NVIDIA está disponível..." | Confira os nomes em `NVIDIA_MODELS`.        |
