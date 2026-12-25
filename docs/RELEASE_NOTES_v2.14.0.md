# Notas de lançamento — ControleGitHub v2.14.0

Canal oficial: https://github.com/playertwo1/controlegithub/releases/tag/v2.14.0

## O que mudou

- **Busca de código e localizador de arquivos:** pesquisa de código no repositório (`#82`) com índice pré-computado e seleção top-K (`#89` já integrado na `main`), navegação direta para a branch padrão com aviso ao abrir resultado, paginação até 1.000 resultados com carregamento incremental e restauração de estado após rotação (`#90` já integrado na `main`), além de casos de teste não redundantes de busca de código portados da `#84` (`#83`/`#84`/`#85` fechadas como substituídas pela `#82`).
- **GitHub Actions:** suporte a inputs declarados no disparo manual de workflows (`#82`) com persistência dos valores após mudanças de configuração e teclado numérico para campos numéricos (`#93` já integrado na `main`, substituindo `#85`).
- **Logout, cache e ciclo de vida (M2):** barreira `AccountCacheWriteBarrier` impedindo gravações tardias no cache após saída ou expiração da sessão; guarda geracional no `GitHubSessionManager` contra regravação de credenciais ou limpeza indevida durante renovação/carregamento concorrente; limpeza local independente do ciclo de vida da Activity (`SessionCleanup`, `AppSessionRuntime` e `MainActivity`) com execução única e limpeza completa em `onRetrySessionCleanup`.
- **CI, acessibilidade e validação (`C32.1`):** workflows de CI e release atualizados na `main` para ações compatíveis com Node 24 (`#88`, `#91`), semântica de acessibilidade no Compose no painel de PRs, lista de repositórios e controles do Actions (`#82`, `#93`), e fechamento da validação do Painel de PRs (`C32.1`).

## Instalação

- Pacote `com.playertwo.controlegithub`, versão `2.14.0` (`versionCode = 119`), Android 8.0 (API 26) ou superior.
- Arquivo de distribuição: `ControleGitHub-v2.14.0.apk` (2.428.450 bytes).
- Atualiza por cima da `v2.13.0` mantendo os dados locais: mesmo certificado de assinatura (`c622fc491da08aee1b9e196db0cc7ba92784eefc02c047c387049042ad0aa2ec`, APK Signature Scheme v2).
- SHA-256 do APK: `44A0E571D88A80B7AB9305D5CDF1A8063889517FAA0E240DE1E51DA40943B72B` (registrado em `docs/RELEASE.md` e em `SHA256SUMS.txt` na release).

Não testado em aparelho físico (`C21.3` permanece `PLANNED` / `NOT_RUN`).
