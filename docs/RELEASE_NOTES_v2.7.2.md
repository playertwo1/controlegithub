# Notas de lançamento — ControleGitHub v2.7.2

Canal oficial: https://github.com/playertwo1/controlegithub/releases/tag/v2.7.2

## O que mudou

- Tocar em um aviso de **Release** (com o aplicativo fechado ou já aberto) agora abre diretamente a release exata apontada pela notificação, em vez de parar na lista geral de releases do repositório.
- Se a release não estiver na primeira página, o app pagina automaticamente e consulta o endpoint da release até localizá-la.
- Quando o identificador estiver ausente, o endereço apontar para outro repositório/origem não confiável ou a release estiver indisponível offline sem cache, o aplicativo mostra o motivo explícito e exibe a lista de releases do mesmo repositório sem usar a release mais nova como substituta.
- O acesso offline abre a release exata quando ela está no cache local, preservando navegação de issues, pull requests, resumo de avisos, estado de lido e imagens inline do README.

## Artefato

- **Arquivo:** ControleGitHub-v2.7.2.apk (12.866.779 bytes)
- **Pacote:** com.playertwo.controlegithub
- **Versão:** 2.7.2 (versionCode = 112)
- **Requisitos:** Android 8.0 (API 26) ou superior
- **SHA-256:** 3413A4AED4C6A00D547128457484E107ADBE6AFCFBE5B0EE2FEE553F4833D381
- **Certificado de assinatura:** c622fc491da08aee1b9e196db0cc7ba92784eefc02c047c387049042ad0aa2ec (APK Signature Scheme v2)

## Validação

- `clean assembleRelease` com o JDK do Android Studio. Assinatura v2 confirmada; certificado SHA-256 idêntico ao da v2.7.1.
- `aapt` confirmou o pacote `com.playertwo.controlegithub`, `versionCode 112` e `versionName 2.7.2`.
- `assembleDebug`, `testDebugUnitTest` e `lintDebug` aprovados (incluindo verificação de `SHA256SUMS.txt` e testes unitários de destino/cache de release).
- Testes instrumentados no emulador `golfinho_api36` (API 36): `GitHubNotificationsScreenTest`, `GitHubNotificationsTest` e `NavigationTest` aprovados (31/31), cobrindo duas releases no mesmo repositório, abertura fria e com app aberto, página 2, ID ausente, repositório divergente e offline com/sem cache. Aparelho físico: `NOT_RUN`.
