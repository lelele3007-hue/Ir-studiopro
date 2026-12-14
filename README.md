# IR Studio Pro

Aplicativo Android de controle remoto infravermelho personalizável:
monte seus controles arrastando botões, escolha emoji, nome, tamanho e
cor de cada tecla, aprenda os códigos do controle original com um
receptor IR USB-C e emita pelo emissor infravermelho do próprio celular.

## Como funciona

- **Usar**: aponte o celular para o aparelho e toque numa tecla.
  O controle de exemplo "Minha TV" já vem com o botão ↩️ Voltar
  aprendido de verdade.
- **Editar** (✏️): arraste os botões para onde quiser e toque num botão
  para mudar nome, emoji, tamanho e cor, testar a emissão ou excluir.
- **Aprender uma tecla**: no modo edição, toque no botão e depois em
  "Aprender código com a pecinha". Plugue o receptor USB-C, autorize o
  USB e espere a tela ficar verde dizendo AGORA (o celular vibra) —
  durante a preparação, ainda não aperte a tecla. Com a janela de
  captura aberta (25 s, com contagem na tela), aperte a tecla do
  controle original bem pertinho da lente do receptor (5 a 10 cm),
  podendo apertar várias vezes. Teste o código capturado e salve.
- **Vários controles**: toque no nome do controle no topo para trocar
  ou criar controles novos (TV, ar-condicionado, ventilador...).
- **Backup**: menu ☰ → Exportar/Importar controles em texto JSON.
- **Diagnóstico**: menu ☰ → Diagnóstico da pecinha, com log copiável.

A pecinha só é necessária na hora de aprender. Para usar no dia a dia,
quem emite é o infravermelho do celular (permissão `TRANSMIT_IR`).

## Hardware de aprendizado

Receptor IR USB-C **Tiqiaa Tview** (VID `0x10C4`, PID `0x8468`, HID,
endpoints bulk IN `0x81` / OUT `0x01`). Protocolo documentado por XenRE
(Habr, 2020) e pelo driver LIRC `tiqiaa_lirc`: pacotes `"ST" cmdId cmd
"EN"` fragmentados em blocos de até 56 bytes com cabeçalho de 5 bytes.
Comandos: `V`=versão, `S`=modo envio, `R`=modo recepção, `C`=cancela,
`O`=pede captura, `D`=dados IR. Sequência de recepção (como o
ZaZaRemote): handshake `L → V → S → R → C`; antes de cada aprendizado
a preparação completa é refeita (`C → L → S → R → C → O`) e, após
captura, tempo esgotado ou cancelamento, a pecinha volta ao idle
(`C → L`, o reset documentado). Durante a janela de captura o pedido
é rearmado periodicamente (`C → O`, sem reset completo), e toques
repetidos em "Tentar de novo" não reiniciam a tentativa. Se ela não responder, o app reconecta
uma vez automaticamente antes de pedir para replugar.
Tempos IR: bit alto = pulso, 7 bits baixos = ticks de 16 µs.

Capturas com o quadro repetido (tecla segurada) são limpas para um
único quadro quando o trecho após a pausa longa repete o início do
sinal; pausas longas legítimas dentro de um quadro único (ex.:
ar-condicionado) são preservadas.

## Detalhes técnicos

- Java puro, sem bibliotecas externas (JSON via `org.json` do Android).
- `minSdk 26`, `targetSdk 36`, emissão a 38 kHz por padrão.
- Persistência local em `SharedPreferences` (JSON); os dados sobrevivem
  a fechar/abrir o app e a atualizar o APK.
- Blindagens anti-crash em todas as chamadas USB/IR opcionais.

## Build

Projeto Gradle padrão (`gradle assembleDebug`). O APK entregue foi
compilado localmente com JDK 17 + Android SDK 36 (aapt2/javac/d8/
zipalign/apksigner) e assinado com a mesma chave das versões de teste,
então instala por cima delas.
