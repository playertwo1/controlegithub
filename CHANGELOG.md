# Changelog — ControleGitHub

Todas as mudanças notáveis deste projeto serão documentadas neste arquivo.

O formato é baseado em [Keep a Changelog](https://keepachangelog.com/pt-BR/1.0.0/),
e este projeto adere ao [Versionamento Semântico](https://semver.org/lang/pt-BR/).

---

## [Não publicado]

### Segurança

- A assinatura do APK na CI passa a usar o ambiente `release`, para que a chave só seja liberada depois de aprovação.

## [2.15.1] — 2026-12-30

Esta versão também inclui o conteúdo preparado na 2.15.0 (#109), que não chegou a receber tag.

### Corrigido

- Leitores de tela (TalkBack) passam a anunciar sozinhos os avisos assíncronos de sessão, carregamento e favoritos em Início e Repositórios, sem mudar o layout (#110).

## [2.15.0] — 2026-12-30

### Adicionado

- Aba Autopilot no Painel de PRs: mostra a ordem de integração de cada repositório e base, quem é o próximo e por que cada um está parado. Um PR parado não trava os seguintes, e um PR empilhado espera o anterior.
- Integrar pela fila, um PR por vez: segure o botão até o fim (ou confirme em um diálogo com o TalkBack). O app lê tudo de novo antes de enviar e só diz "Integrado" depois da confirmação do GitHub. "Atualizar branch" traz a base para um PR atrasado.
- Movimento na navegação: o indicador do menu desliza entre as abas, o detalhe entra pela direita e Voltar faz o caminho inverso. Com as animações do Android desligadas, tudo vai direto ao fim.
- Início: na primeira carga, blocos vazios guardam o lugar do perfil, das contagens e do resumo, e o dado real entra sem deslocar a página. Avisos de falha e de leitura salva abrem e recolhem empurrando a lista.
- Repositórios, código e releases: a estrela do favorito enche ao tocar, a lista desliza ao filtrar, a contagem de estrelas rola depois da confirmação do GitHub, as pastas entram e saem pelo lado certo e o download mostra uma barra com os bytes recebidos.
- Issues e Kanban: os itens deslizam ao filtrar, o cartão movido entra depois que a coluna abre espaço, o comentário enviado abre o próprio lugar depois da confirmação do GitHub e a reação confirma com uma mola curta.
- Avisos, Actions e tema: marcar como lido encolhe o ponto na hora e, em "Não lidas", o aviso só sai da lista depois; os jobs ficam na tela durante a atualização e trocam a espera pelo resultado no lugar; o tema muda numa transição só.
- Pull requests: as barras do painel crescem uma vez, a situação da CI troca no próprio lugar, o arquivo do diff abre a partir do cabeçalho, a linha comentada sobe para ficar visível acima da folha e as regras de "Por que parou" entram em ordem.
- "Por que parou": o Painel de PRs e o detalhe do pull request mostram, regra por regra, o que falta para integrar (rascunho, revisão, conflito, base atrasada, checks obrigatórios e demais checks).
- Aviso antes de um merge arriscado, como sem checks ou com a branch atrasada. O merge continua permitido, mas só depois de marcar "Entendo o risco".

### Alterado

- No detalhe do pull request, "Pronto" passa a exigir que todas as regras tenham sido lidas e aprovadas. Se algo não puder ser lido, o app diz que não foi possível confirmar.
- No Painel de PRs, "Pronto p/ merge" também depende da resposta do GitHub sobre o merge. Uma branch atrasada só aparece no cartão quando a base exige atualização; "Por que parou" mostra o atraso sempre.

## [2.14.3] — 2026-12-29

### Corrigido

- Merge de pull request: o app só envia o pedido com o commit carregado na tela. Sem commit confirmado, nada é enviado e a tela pede para atualizar.
- Auto-merge do Stitch (hoje desligado no GitHub): o merge fica preso ao commit cujos checks foram lidos e exige `build` e `instrumented` com sucesso.

## [2.14.2] — 2026-12-27

### Alterado

- Visualizador de código: ações do arquivo (copiar, compartilhar, copiar link e abrir no GitHub) reunidas em uma barra própria, com links do GitHub validados antes do uso (#92).

### Corrigido

- Contraste das superfícies nos temas claro e escuro (#96).
- Aviso quando não é possível compartilhar o link de um arquivo (#96).
- Tela de login: confirmação ao copiar o código de autorização, ou aviso se a cópia falhar (#96).

## [2.14.0] — 2026-12-25

### Adicionado

- Navegador de código: busca de código no repositório (`#82`), localizador rápido de arquivos com índice pré-computado (`RepoTreeIndex`) e fila top-K (`#89` já integrado na `main`), paginação de resultados até 1.000 itens com carregamento incremental, troca para a branch padrão com aviso ao abrir resultado e preservação de estado na rotação (`#90` já integrado na `main`), além de casos de teste não redundantes portados da `#84` (`#83`, `#84` e `#85` fechadas como substituídas pela `#82`).
- GitHub Actions: suporte a inputs declarados no disparo manual de workflows (`#82`), com persistência dos valores digitados durante mudanças de configuração, chave por repositório e teclado numérico para campos numéricos (`#93` já integrado na `main`, substituindo `#85`).
- Barreira `AccountCacheWriteBarrier` bloqueando gravações tardias no cache SQLite para contas encerradas até novo login ou restauração iniciada após a saída.

### Alterado

- Workflows de CI e release no GitHub Actions atualizados na `main` para versões compatíveis com Node 24 (`#88`, `#91`).
- Melhorias de acessibilidade no painel de PRs, na lista de repositórios e nos controles de disparo do Actions (`#82`, `#93` já integrado na `main`), com conclusão da validação do painel de PRs (`C32.1`); `C21.3` (aceite físico) permanece `PLANNED` / `NOT_RUN`.

### Corrigido

- Sair da conta: uma leitura ou revalidação de sessão ainda em andamento não regrava mais o cache da conta que saiu (`AccountCacheWriteBarrier`).
- Sessão (`GitHubSessionManager`): guarda geracional e exclusão mútua nas operações de armazenamento impedem que uma renovação de token ou carregamento de perfil concorrente regrave credenciais após `logout()` ou apague a sessão de um novo `persist()`.
- Limpeza no logout e expiração (`SessionCleanup`, `AppSessionRuntime` e `MainActivity`): a limpeza de trabalhos em segundo plano, cache SQLite, rascunhos Markdown, Kanban, histórico recente e favoritos executa em escopo de aplicação não interrompido pela destruição imediata da Activity, com execução única e limpeza completa em `onRetrySessionCleanup`.

## [2.13.0] — 2026-12-24

### Adicionado

- Painel de PRs: situação de todos os pull requests abertos nos repositórios da conta, resumo por repositório, busca, filtros e ordenação, com a última leitura disponível offline (#80).
- GitHub Actions: disparo manual de workflow com escolha da branch (#78).

### Alterado

- O resumo de PRs nos cartões de repositório ignora repositórios sem atividade e faz as consultas em paralelo (#73).
- Exclusões usam estilo de ação destrutiva (#75).

### Corrigido

- O texto do comentário de revisão em linha é preservado, e descartar pede confirmação; títulos marcados como cabeçalhos para leitores de tela (#77).
- Diálogos abertos continuam abertos após rotação e outras mudanças de configuração (#75, #78).
- Erros ao carregar o veredito de CI passam a ser exibidos, e o resumo de PRs atualiza junto com a tela (#74).

## [2.12.0] — 2026-12-20

### Adicionado

- Cartões de repositório mostram PRs abertos, quantos estão verdes para merge e quantos precisam ser vistos (uma consulta GraphQL por lote de 20 repositórios; sem dados se a consulta falhar).
- Tela de PR: veredito de CI no topo ("Tudo verde", "com falha", "em andamento") e botão "Abrir no navegador".
- Lista de PRs do repositório em ordem cronológica (mais novos primeiro) com a idade ("Criado há 3 dias").
- Seletores pesquisáveis de labels e responsáveis ao criar e editar issues (#56).
- Edição, exclusão e barra de reações com emoji em comentários de issues e PRs (#67).
- Exibição de filtros ativos (busca, label e autor) no Kanban (#63).
- Resumo de filtros ativos, limpeza em um toque e dica de paginação nas notificações (#68).

### Alterado

- A tela Issues e PRs do repositório abre direto na aba Pull requests.
- Cabeçalho de execução do Actions rola junto com os jobs, estado salvo do diálogo e estilo do botão de confirmação de cancelamento (#62).
- Persistência do estado de instalação de releases e tokens `primaryContainer` azuis no tema (#66).
- Compose BOM `2024.12.01` → `2026.06.01` (o mais novo compatível com `compileSdk = 36`).
- A release usa R8 e redução de recursos. Guarde `app/build/outputs/mapping/release/mapping.txt` de cada release para ler pilhas de erro.

## [2.11.0] — 2026-12-18

### Adicionado

- Barra de busca e filtros compartilhada nas listas de Issues e Pull Requests.
- Botões de reexecutar e cancelar no detalhe de execução do GitHub Actions.

### Alterado

- Buscas de branches e tags em paralelo, e verificações de repositórios vazios em paralelo.
- Release de destino buscada diretamente em paralelo com a primeira página.

## [2.10.0] — 2026-12-14

### Adicionado

- Primitivas de acessibilidade compartilhadas, layout responsivo único, estado de navegação persistido, resumo diário multi-fonte, banners de erro/horário e salvamento durável de rascunhos do editor Markdown.

### Alterado

- Compose BOM atualizado e R8 ativado na release (ver acima); o APK caiu de 12,9 MB para 2,1 MB.

## [2.9.0] — 2026-12-05

### Adicionado

- Botão **Abrir no navegador** no detalhe do repositório: abre a página no GitHub pelo navegador do aparelho, sem repassar o token do app.

## [2.8.0] — 2026-12-02

### Alterado

- **Meus Repositórios** passa a abrir com ordenação inicial **Push recente** (`pushed_at` decrescente, sem data por último) em um menu compacto `Ordem`, mantendo o aviso sobre itens carregados enquanto houver páginas pendentes.
- Os filtros avançados (visibilidade, favoritos, linguagem, saúde e **Por linha** 1/2/3) passam a começar recolhidos no botão **Filtros** (com contagem dos filtros ativos); recolher preserva os filtros e **Limpar filtros** não altera busca, ordem nem quantidade por linha.
- Repositórios com saúde **Vazio** confirmado, **Parado** ou **Abandonado** exibem contorno vermelho em **Meus Repositórios** complementando o texto de saúde, sem alterar **Explorar GitHub**.

## [2.7.2] — 2026-12-02

### Corrigido

- Tocar em um aviso de **Release** (na abertura fria, com o app já aberto ou pelo detalhe da notificação) agora abre e focaliza a release exata correspondente ao repositório da notificação, buscando inclusive além da primeira página e usando cache offline quando disponível.
- Quando o identificador da release estiver ausente, o endereço for inválido/divergente ou a release não estiver disponível offline ou no servidor, o app informa o motivo explícito e exibe a lista de releases do repositório sem substituir pela release mais nova.

## [2.7.1] — 2026-11-26

### Corrigido

- Um aviso individual abre o item de origem no app. Vários avisos chegam separados, cada um com o próprio destino, e o resumo abre a aba **Avisos**.
- O README exibe imagens hospedadas pelo GitHub quando entram na tela. As imagens de outros sites continuam disponíveis por toque.
- A tela de repositórios reutiliza as chaves de sessão para evitar o bloqueio na análise do compilador Kotlin.

## [2.7.0] — 2026-11-23

### Adicionado

- Seletor de 1, 2 ou 3 repositórios por linha.
- Ordenação e filtro por saúde. O estado **Vazio** é exibido quando o GitHub confirma a condição com HTTP 409.
- Ajustes no cabeçalho, no alinhamento do seletor e na validação do layout a 412 dp.

## [2.6.1] — 2026-11-05

### Corrigido

- Tocar em imagens de README abre a prévia dentro do app; links externos continuam com confirmação antes de abrir no navegador.

### Verificação

- `assembleDebug`, `testDebugUnitTest` (223/223) e `lintDebug`: **PASS**.
- `compileDebugAndroidTestKotlin`: **PASS**; testes instrumentados **NOT_RUN** nesta sessão.
- `clean assembleRelease`, assinatura v2, metadados e SHA-256 do APK: **PASS**.

## [2.6.0] — 2026-11-04

### Adicionado

- Em **Explorar GitHub**, filtros Hoje, Esta semana e Este mês listam repositórios com push no período, ordenados pelo total atual de estrelas.
- Renderização de texto HTML em READMEs e resolução de imagens relativas ao repositório para carregamento sob demanda.

### Verificação

- `assembleDebug`, `testDebugUnitTest` (223/223) e `lintDebug` **PASS**.
- `compileDebugAndroidTestKotlin` **PASS**; testes instrumentados **NOT_RUN** nesta sessão.
- `clean assembleRelease`, verificação de assinatura e metadados do APK **PASS**.

## [2.0.0] — 2026-10-23

Nova versão principal do ControleGitHub. As mudanças C22.1–C24.1 acrescentam leitura e edição Markdown e navegação de arquivos de código. Esta release usa uma nova chave de assinatura; a instalação existente da 1.0.0 precisa ser removida antes da instalação, o que apaga os dados locais do aplicativo.

### Adicionado

- Leitura de Markdown e tabelas GFM, com classificação segura de links e confirmação para navegação HTTPS externa.
- Editor Markdown com formatação, abas Escrever/Prévia, rascunhos locais por conta e item, e sugestões baseadas em participantes carregados.
- Navegação da árvore de código com breadcrumb, linhas numeradas, destaque local e aviso para arquivos binários ou acima de 1 MB.

### Alterado

- `versionName` atualizado para `2.0.0` e `versionCode` para `101`.
- A assinatura de release lê `.secrets/signing.properties`, ignorado pelo Git, resolve o keystore a partir da raiz do projeto e falha quando uma tarefa Release não tem assinatura de produção válida.
- Release publicada com a chave nova; instalações v1.0.0 exigem reinstalação e não preservam dados locais.

### Verificação

- `assembleRelease` **PASS** com JDK/SDK do Android Studio.
- `apksigner` **PASS**, assinatura APK v2 e certificado de produção (SHA-256: `c622fc491da08aee1b9e196db0cc7ba92784eefc02c047c387049042ad0aa2ec`).
- `aapt` confirmou pacote `com.playertwo.controlegithub`, versão `2.0.0` e código `101`.
- SHA-256 do APK: `64A3549593E6EC7CC10D70F6E49B56FD3FBA6E4BB65FF11015CA1F46575AF8D8`.
- Validação em aparelho físico: **NOT_RUN**.

## [1.0.0] — 2026-10-18

Lançamento oficial da versão **1.0.0** do ControleGitHub para Android. Primeira versão estável e operante, cobrindo os Marcos M0, M1, M2, M3 e M4 do roadmap.

### Adicionado

#### Autenticação, Sessão e Painel Executivo (M1)
- Autenticação segura via **OAuth Device Flow** (`https://github.com/login/device`), sem necessidade de digitação de senhas no app.
- Armazenamento seguro de credenciais com criptografia AES-256-GCM via `AndroidKeyStore` em `SecureSessionStore.kt`.
- Painel Executivo (Dashboard) com métricas consolidadas em tempo real: volume de repositórios, issues abertas e notificações.
- Exploração de Repositórios com busca por nome, ordenação por atualização/estrelas/nome e filtros dinâmicos.
- Detalhes do repositório com linguagem predominante, contagem de estrelas/forks e atalhos rápidos.

#### Triagem Diária e Resiliência Offline (M2)
- Visualização detalhada de **Issues** com metadados, labels, responsáveis e timeline de comentários.
- Inspeção rica de **Pull Requests**, incluindo arquivos modificados, status de validação de CI e revisões existentes.
- Central de **Notificações** com marcação individual de leitura (PATCH HTTP) e paginação transparente.
- Integração com **GitHub Actions**: listagem de fluxos de trabalho, histórico de execuções, jobs e visualizador otimizado de logs de compilação.
- **Cache Local SQLite** nativo (`controlegithub_cache.db`) com revalidação condicional via HTTP ETag (`304 Not Modified`), permitindo uso offline integral com badge visual de data/hora.

#### Ações e Produtividade (M3)
- Gestão ativa de Issues: criação rápida com proteção anti-duplo clique, edição de título/corpo, comentários e alternância de estado (abrir/fechar).
- Revisão colaborativa de Pull Requests: submissão de comentários e envio de pareceres (*Aprovar*, *Comentar*, *Solicitar alterações* com justificativa obrigatória) com bloqueio nativo de auto-revisão.
- Sistema de **Favoritos** locais persistido no Preferences DataStore.
- **Quadro Kanban Local de 4 Colunas** (*A fazer*, *Em andamento*, *Em revisão*, *Concluído*) com movimentação instantânea de cartões sem alterar dados no repositório remoto do GitHub.
- **Resumo Diário (Últimas 24h)**: janela temporal estrita com fuso horário local e botão de exportação em Markdown para a área de transferência.
- **Sincronização em Segundo Plano**: agendamento via `JobScheduler` com restrições de Wi-Fi e bateria, revalidação ETag e expurgo atômico de jobs no logout.
- **Alertas Locais Configuráveis**: canal de notificação `controlegithub_alerts` com deduplicação de avisos e filtro opcional para menções e atribuições.
- Suporte a temas Claro, Escuro e Sistema, contraste WCAG AA e acessibilidade completa (TalkBack e fontes ampliadas até 200%).

#### Robustez, Qualidade e Lançamento (M4)
- Matriz de compatibilidade Android minSdk 26 (Android 8.0 Oreo) a compileSdk/targetSdk 36 (Android 16+).
- Layouts responsivos para orientações Retrato e Paisagem, e telas compactas (< 600 dp) e expandidas (≥ 600 dp).
- Orçamento de carregamento do painel e cache medido em ~8 ms (limite de 2.000 ms) e zero ANRs sob ausência prolongada de conectividade.
- Pacote assinado de produção com esquema APK Signature Scheme v2 verificado via `apksigner`.
- Arquivo canônico de integridade `SHA256SUMS.txt`.
- Documentação completa de lançamento: Notas de Versão, Manual do Usuário e Guia de Operação, Suporte e Rollback.

### Segurança e Privacidade
- Arquitetura estritamente **local-first**: conexão direta exclusiva com `https://api.github.com`, sem servidores intermediários ou telemetria de terceiros.
- Backup em nuvem estritamente desabilitado (`android:allowBackup="false"`).
- Regras de extração de dados excluindo todos os domínios locais (`data_extraction_rules.xml`).
- Bloqueio proativo de armazenamento de tokens ou endpoints de autenticação no cache SQLite.
- Expurgo atômico de credenciais, chaves criptográficas e dados locais no logout.
- Licença MIT formal ([LICENSE](LICENSE)) e política de segurança documentada ([SECURITY.md](SECURITY.md)).
