# ACCESS — app da Bengala Tech

App Android (Kotlin + Compose) que se liga por Bluetooth à bengala inteligente Bengala Tech
(ESP32-CAM). A bengala tira a foto, a IA descreve o ambiente com distâncias aproximadas e o app
fala o resultado. Também tem assistente por voz, rotas no Google Maps e histórico.

Site de apresentação: https://gabriellimakuiawinski-alt.github.io/BengalaAPP/

## Baixar o app

Cada envio para a branch `main` gera um APK novo em **Releases** (lado direito desta página).
Baixe o arquivo `ACCESS-3.2.<número>.apk` no celular e instale.

Depois de instalado, o próprio app avisa quando sai uma versão nova e atualiza por
**Ajustes → Atualizações → Atualizar agora** (o Android pede para confirmar a instalação).

## Primeiro uso

1. Pareie a bengala nas configurações Bluetooth do Android.
2. Abra o ACCESS → **Ajustes → Chaves da IA** e cole a chave da NVIDIA
   (gratuita em build.nvidia.com). A do Gemini é opcional e serve de reserva.
   As chaves ficam só no celular: o APK publicado aqui não tem nenhuma chave dentro.

## Como o APK é gerado

O arquivo `.github/workflows/apk.yml` compila, roda os testes e publica a Release.
Para assinar sempre com a mesma chave (sem isso uma versão não instala por cima da outra),
o repositório precisa de dois segredos em **Settings → Secrets and variables → Actions**:

| Segredo                     | Conteúdo                                   |
|-----------------------------|--------------------------------------------|
| `ACCESS_KEYSTORE_BASE64`    | o arquivo de assinatura em base64          |
| `ACCESS_KEYSTORE_PASSWORD`  | a senha desse arquivo                      |

Sem os segredos o código ainda é compilado e testado, mas nenhuma Release é publicada.

## Compilar no computador

Abra esta pasta no Android Studio. Para testar sem digitar as chaves no app, coloque
`NVIDIA_API_KEY=...` no `local.properties` (veja `local.properties.example`); esse arquivo
nunca vai para o Git.

## Pastas

- `app/` — o app. A organização das camadas está em `ARQUITETURA.md`.
- `firmware/BengalaTech/BengalaTech.ino` — firmware da ESP32-CAM.
- `NVIDIA_SETUP.md` — detalhes da IA, modelos e limites do plano gratuito.
