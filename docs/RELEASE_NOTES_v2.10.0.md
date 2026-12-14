# Notas de lançamento — ControleGitHub v2.10.0

Canal oficial: https://github.com/playertwo1/controlegithub/releases/tag/v2.10.0

## O que mudou

- Acessibilidade: primitivas compartilhadas e correções nas telas principais; suíte semântica de regressão.
- Layout responsivo único e lista unificada de pull requests; estado de navegação preservado com `rememberSaveable`.
- Resumo diário com várias fontes, banners de erro/horário e correções nos fluxos secundários.
- Rascunhos do editor Markdown salvos de forma durável.
- Compose BOM 2026.06.01 e R8 ativado: APK de 12,9 MB para 2,1 MB.

## Artefato

- **Arquivo:** ControleGitHub-v2.10.0.apk (2.112.139 bytes)
- **Pacote:** com.playertwo.controlegithub
- **Versão:** 2.10.0 (versionCode = 115)
- **Requisitos:** Android 8.0 (API 26) ou superior
- **SHA-256:** DE62797C92FF7FF91B2A895F6D0CF69D5891AE0A270240158D8EA5F9CD4EAD21
- **Certificado de assinatura:** c622fc491da08aee1b9e196db0cc7ba92784eefc02c047c387049042ad0aa2ec (APK Signature Scheme v2), o mesmo da v2.9.0, então instala como atualização.

## Validação

- `assembleRelease` assinado com a chave de produção; `apksigner` confirma o mesmo certificado da v2.9.0.
- `check_plan.py`, `assembleDebug`, `assembleDebugAndroidTest`, `testDebugUnitTest` e `lintDebug` aprovados localmente na `main` limpa (CI do GitHub bloqueado por cobrança).
- Não testado em hardware: `NOT_RUN`.
