# Notas de lançamento — ControleGitHub v2.9.0

Canal oficial: https://github.com/playertwo1/controlegithub/releases/tag/v2.9.0

## O que mudou

- O detalhe de um repositório ganhou o botão **Abrir no navegador**. Ele abre a página do repositório no GitHub pelo navegador do aparelho, sem repassar o token do app. O botão aparece mesmo antes de os detalhes carregarem. Sem navegador instalado, o app avisa "Nenhum navegador disponível" (PR #7).

## Artefato

- **Arquivo:** ControleGitHub-v2.9.0.apk (12.866.779 bytes)
- **Pacote:** com.playertwo.controlegithub
- **Versão:** 2.9.0 (versionCode = 114)
- **Requisitos:** Android 8.0 (API 26) ou superior
- **SHA-256:** 265CCE6CD14AF561ACB9770542A0B866E7E613CAD7C42B2B7895C353400CB6DD
- **Certificado de assinatura:** c622fc491da08aee1b9e196db0cc7ba92784eefc02c047c387049042ad0aa2ec (APK Signature Scheme v2), o mesmo da v2.8.0, então instala como atualização.

## Validação

- `assembleRelease` com o JDK do Android Studio. Assinatura v2 confirmada pelo `apksigner`; o certificado é o mesmo da v2.8.0.
- `aapt` confirmou o pacote `com.playertwo.controlegithub`, `versionCode 114` e `versionName 2.9.0`.
- `testDebugUnitTest` e `lintDebug` aprovados, incluindo a conferência do `SHA256SUMS.txt`.
- O CI da `main` falhou uma vez depois do merge da PR #7, num teste de cancelamento HTTP que a #7 não alterou. A nova execução passou. O diagnóstico está na PR #8.
- Toque no botão em emulador ou aparelho físico: `NOT_RUN`.
