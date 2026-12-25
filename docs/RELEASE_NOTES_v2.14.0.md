# Notas de lançamento — ControleGitHub v2.14.0

Canal oficial: https://github.com/playertwo1/controlegithub/releases/tag/v2.14.0

## O que mudou

- **Busca de código e localizador de arquivos:** pesquisa de código no repositório com paginação até 1.000 resultados, carregamento incremental e recuperação de erro ou limite de taxa; índice pré-computado com seleção top-K no localizador de arquivos; navegação direta para a branch padrão com aviso ao abrir um resultado e restauração do estado após rotação (`#82`, `#84`, `#89`, `#90`).
- **GitHub Actions:** suporte a inputs declarados no disparo manual de workflows com preservação dos valores após mudanças de configuração e teclado numérico para campos numéricos (`#82`, `#85`).
- **Logout, cache e ciclo de vida:** barreira `AccountCacheWriteBarrier` impedindo gravações tardias no cache após saída ou expiração da sessão; guarda geracional no `GitHubSessionManager` contra regravação de credenciais ou limpeza indevida durante renovação/carregamento concorrente; limpeza local independente do ciclo de vida da Activity (`SessionCleanup` e `AppSessionRuntime`) com reenvio completo na tentativa de limpeza.
- **CI, acessibilidade e validação (`C32.1`):** workflows de CI e release atualizados para ações compatíveis com Node 24 (`#88`), melhorias de acessibilidade no painel de PRs e lista de repositórios (`#82`), e fechamento da validação do Painel de PRs (`C32.1`).

## Instalação

- Pacote `com.playertwo.controlegithub`, versão `2.14.0` (`versionCode = 119`), Android 8.0 (API 26) ou superior.
- Arquivo de distribuição: `ControleGitHub-v2.14.0.apk`.
- Atualiza por cima da `v2.13.0` mantendo os dados locais: mesmo certificado de assinatura (`c622fc491da08aee1b9e196db0cc7ba92784eefc02c047c387049042ad0aa2ec`, APK Signature Scheme v2).
- O hash SHA-256 do APK é registrado em `SHA256SUMS.txt` na release (e em `docs/RELEASE.md` após a geração do binário).

Não testado em aparelho físico (`C21.3` permanece `PLANNED` / `NOT_RUN`).
