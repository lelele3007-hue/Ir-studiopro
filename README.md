# IR Studio Pro

Aplicativo Android para clonar controles remotos infravermelhos e montar
controles personalizados no celular (arrastar botoes, escolher emoji de
cada tecla e emitir pelo emissor infravermelho do aparelho).

## Versao de teste atual (diagnostico)

Esta primeira versao serve para identificar a pecinha receptora IR USB-C:

- Declara USB host e aceita qualquer dispositivo USB (VID/PID ainda
  desconhecidos) via `device_filter.xml`.
- Pede permissao USB em tempo de execucao.
- Mostra nome, VID/PID, fabricante/produto, interfaces e endpoints.
- Le dados do endpoint IN (bulk/interrupt) e mostra os bytes em
  hexadecimal com horario, em log rolavel, com botoes para limpar e
  copiar o log.
- Mostra se o celular tem emissor infravermelho
  (`ConsumerIrManager.hasIrEmitter`) e as frequencias suportadas.

Com o formato dos dados confirmado, a proxima versao tera a tela de
montar o controle personalizado e a emissao das teclas clonadas.

## Build

O APK e compilado pelo GitHub Actions (workflow `build.yml`) com
`gradle assembleDebug` e publicado como artifact e na release
`teste-v1`.
