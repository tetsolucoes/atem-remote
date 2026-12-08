# ATEM Remote — painel de corte para ATEM Constellation (Android)

App Android nativo (Kotlin + Jetpack Compose) que controla um switcher Blackmagic ATEM
Constellation (HD / 4K / 8K, 1 a 4 M/E) pela rede, usando o mesmo protocolo do
ATEM Software Control (UDP 9910). Não precisa de servidor ou ponte: o tablet/celular fala direto com o switcher.

## O que tem na tela

| Área | Função |
|---|---|
| **PROGRAM** (vermelho) | Corte direto no PGM. Opcional: exigir toque longo (Configurações) |
| **PREVIEW** (verde) | Seleção do PVW |
| **Bancos** | Entradas em grupos (1–10, 11–20…) + banco EXTRA (Black, Barras, Cores, Media Players, SuperSource, saídas de M/E). Pontinho vermelho/verde mostra em qual banco está o PGM/PVW |
| **CUT / AUTO** | Botões grandes; AUTO pisca durante a transição e mostra frames restantes |
| **T-bar** | Arraste vertical, com a alavanca ficando na ponta (igual ao hardware). Barra âmbar mostra o progresso real vindo do switcher |
| Estilo / Rate | MIX · DIP · WIPE · DVE · STING, rate em frames (− / +) |
| PREV TRANS | Ensaio da transição no preview |
| PRÓX. TRANS | BKGD / KEY 1–4 (seleção da próxima transição) |
| ON AIR | Upstream keyers por M/E |
| DSK 1–4 | TIE · CUT · AUTO (no M/E 1) |
| FTB | Fade to black (segure para acionar, para evitar acidente) |
| M/E 1–4 | Troca o M/E controlado (aparece só se o switcher tiver mais de um) |

Os botões disparam **no toque** (não ao soltar), com vibração, para o corte sair no tempo.
A tela fica sempre ligada, em tela cheia e em paisagem. O app mantém o Wi-Fi em modo de baixa latência
enquanto aberto, e desconecta ao ir para segundo plano (libera a vaga de cliente no switcher).

## Como gerar o APK

### Opção A — GitHub (sem instalar nada)
1. Crie um repositório (pode ser privado) e envie o conteúdo desta pasta.
2. Abra a aba **Actions**. O workflow **Build APK** roda sozinho a cada push (ou rode manualmente em *Run workflow*).
3. Ao terminar (~5 min), baixe o artefato **ATEM-Remote-APK** e instale o `app-release.apk` no Android
   (permita "instalar apps de fontes desconhecidas").

### Opção B — Android Studio
1. Abra a pasta no Android Studio (Ladybug ou mais novo) e aguarde o Gradle sincronizar.
2. Conecte o aparelho com depuração USB e clique em **Run**, ou use *Build › Build APK(s)*.

Requisitos: Android 8.0+ (API 26). Pensado para tablet, mas funciona em celular na horizontal
(diminua os botões por banco para 6 ou 8 nas Configurações).

## Primeiro uso
1. O tablet precisa estar na mesma rede (ou com rota) que o switcher.
2. Toque em ⚙, informe o IP do ATEM (o mesmo do ATEM Software Control) e toque em **Conectar**.
3. O status passa de CONECTANDO → SINCRONIZANDO → ONLINE e os nomes das entradas aparecem.

Dica: use Wi-Fi 5 GHz dedicado à produção. O protocolo do ATEM é UDP e sofre com Wi-Fi congestionado.

## Estrutura
```
app/src/main/java/com/atemremote/
  atem/AtemClient.kt     protocolo UDP (handshake, ack, retransmissão, parser de estado)
  atem/AtemCommands.kt   comandos (CPgI, CPvI, DCut, DAut, CTPs, CTTp, FtbA, CKOn, CDsL, DDsA…)
  atem/AtemState.kt      modelo de estado
  SwitcherViewModel.kt   conexão, preferências, bancos de fontes
  MainActivity.kt        tela cheia, tela ligada, Wi-Fi lock
  ui/SwitcherScreen.kt   layout do painel
  ui/Components.kt       botão de painel e T-bar
```
O pacote `atem` é Kotlin puro (sem Android), dá para reaproveitar em outro projeto ou testar na JVM.

Protocolo baseado na engenharia reversa pública do ATEM (projeto open source *atem-connection*).
A Blackmagic não documenta oficialmente esse protocolo; uma atualização de firmware pode mudar algo.
