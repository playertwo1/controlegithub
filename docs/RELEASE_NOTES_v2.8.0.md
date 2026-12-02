# Notas de lançamento — ControleGitHub v2.8.0

Canal oficial: https://github.com/playertwo1/controlegithub/releases/tag/v2.8.0

## O que mudou

- **Busca, Ordem e Filtros** ficam visíveis no topo de **Meus Repositórios**. A ordenação inicial passa a ser **Push recente** (pelo campo `pushed_at`), com as demais ordens em um menu compacto `Ordem`; enquanto houver páginas pendentes, a tela informa que a ordenação considera os itens carregados.
- **Filtros** começa recolhido, exibindo a contagem de filtros ativos. Ao abrir, mostra visibilidade, favoritos, linguagem, saúde e **Por linha** (1/2/3). Recolher mantém os filtros ativos; **Limpar filtros** limpa apenas esses critérios sem alterar a ordenação, a busca nem a grade.
- **Vazio confirmado, Parado e Abandonado** passam a exibir contorno vermelho na lista **Meus Repositórios**, complementando o texto de saúde existente. Arquivado, Sem dados, Pouco movimento, Ativo e a tela **Explorar GitHub** não recebem contorno vermelho.

## Artefato

- **Arquivo:** ControleGitHub-v2.8.0.apk (12.866.779 bytes)
- **Pacote:** com.playertwo.controlegithub
- **Versão:** 2.8.0 (versionCode = 113)
- **Requisitos:** Android 8.0 (API 26) ou superior
- **SHA-256:** 17259C1958D6B1871D21592D9761B76E7108A2CEFD0D067F24EAB419D65CC6F8
- **Certificado de assinatura:** c622fc491da08aee1b9e196db0cc7ba92784eefc02c047c387049042ad0aa2ec (APK Signature Scheme v2)

## Validação

- `clean assembleRelease` com o JDK do Android Studio. Assinatura v2 confirmada; certificado SHA-256 idêntico ao da v2.7.2.
- `aapt` confirmou o pacote `com.playertwo.controlegithub`, `versionCode 113` e `versionName 2.8.0`.
- `assembleDebug`, `testDebugUnitTest` e `lintDebug` aprovados (incluindo verificação de `SHA256SUMS.txt`).
- Testes instrumentados no emulador `golfinho_api36` (API 36): `GitHubRepositoriesFilterScreenTest`, `GitHubRepositoriesEmptyStateTest`, `OfflineCacheUiTest` e `RefreshUiTest` aprovados (20/20), cobrindo ordem inicial por push recente com itens sem data, troca de ordem, abertura/recolhimento com filtros ativos, limpeza sem alterar ordem/colunas, paginação, temas claro e escuro, 1/2/3 colunas e isolamento de Explorar GitHub. Aparelho físico e TalkBack manual: `NOT_RUN`.
