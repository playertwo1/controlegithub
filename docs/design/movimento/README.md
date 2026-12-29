<!-- Gerado por fonte/gerar.js a partir de fonte/cenas.js. Edite a fonte, não este arquivo. -->
# Movimento — animações de referência

33 animações para as telas atuais e para o Autopilot. São **maquetes**, não
capturas do app: nada aqui comprova implementação. Contas, repositórios, números e
endereços são fictícios. O status de cada fatia fica em
[`plan/tasks.json`](../../../plan/tasks.json).

Para ver tudo junto, com pausa e filtro, abra `fonte/index.html` no navegador.

## Regras

| Uso | Duração | Curva |
|---|---|---|
| Resposta ao toque, troca de rótulo | 150 ms | padrão `(0.2, 0, 0, 1)` |
| Troca de conteúdo no mesmo lugar | 200–250 ms | padrão |
| Recolher, abrir, mudar de aba | 300 ms | padrão |
| Entrar numa tela, subir uma folha | 350 ms | entrada `(0.05, 0.7, 0.1, 1)` |
| Sair | 150–250 ms | saída `(0.3, 0, 0.8, 0.15)` |
| Linhas de "Por que parou" (24) | 120 ms entre linhas, até oito linhas | entrada |
| Segurar para integrar (25) | 900 ms de pressão, medidos por relógio | linear |
| Barra crescendo, rolagem até o alvo | 500–600 ms, uma vez | padrão |

1. O movimento explica uma mudança: de onde veio, para onde foi ou o que terminou. Sem isso, não anima.
2. Sucesso só aparece depois da confirmação do GitHub. Animação nunca antecipa resultado. Onde o app já muda na hora e desfaz se falhar, como marcar aviso lido, mantém assim.
3. Progresso usa medida real (bytes, etapas). Sem medida, use o indicador indeterminado.
4. Nada anima em laço, exceto espera real e o ponto de PC conectado.
5. Item de lista entra em cascata só na primeira carga, 40 ms entre itens e no máximo seis. A exceção é a referência 24.
6. A posição da lista e o foco do leitor de tela não mudam por causa da animação.
7. Com a escala de animação do Android em 0, tudo vai direto ao estado final. A informação continua completa. Tempo de pressão não é animação: continua valendo.
8. Ação crítica não depende de gesto longo: com TalkBack, segurar vira toque duplo com diálogo.
9. A interface responde durante a animação; tocar de novo interrompe a anterior.

### Em Compose

| Movimento | API |
|---|---|
| Abrir e recolher bloco | `AnimatedVisibility` com `expandVertically`/`shrinkVertically` |
| Itens de `LazyColumn` | `Modifier.animateItem()` com `key` estável |
| Trocar rótulo, ícone ou etiqueta | `AnimatedContent` ou `Crossfade` |
| Cor, contorno e opacidade | `animateColorAsState`, `animateFloatAsState` |
| Abrir detalhe e voltar | animar as camadas que `MainActivity.kt` já mantém compostas (`graphicsLayer`), com direção; `AnimatedContent` descartaria a tela de baixo e a rolagem |
| Indicador do menu | `animateDpAsState` com deslocamento em `Modifier.offset { }` |
| Folha e diálogo | movimento do Material 3; não reescrever |
| Segurar para integrar | contagem por relógio em `pointerInput`; a animação só desenha o preenchimento; ação de semântica equivalente |

As durações e curvas ficam em um único arquivo, `AppMotion.kt`. A primeira fatia que precisar dele cria só o que usa; as outras reaproveitam. Nenhuma tela define números próprios.

## Telas atuais

A coluna "Hoje no app" mostra onde a maquete vai além do que existe. **Função nova não
está autorizada**: a fatia de movimento anima só o que já existe, e a função entra
apenas se o proprietário aprovar um contrato para ela.

| **01 Entrar com o GitHub** | **02 Menu flutuante** | **03 Abrir e voltar** |
|---|---|---|
| <img src="01-acesso.webp" width="240" alt="Entrar com o GitHub"> | <img src="02-menu.webp" width="240" alt="Menu flutuante"> | <img src="03-abrir-detalhe.webp" width="240" alt="Abrir e voltar"> |
| **04 Início carregando** | **05 Favoritar e filtrar** | **06 Star no GitHub** |
| <img src="04-inicio.webp" width="240" alt="Início carregando"> | <img src="05-repositorios.webp" width="240" alt="Favoritar e filtrar"> | <img src="06-detalhe-repositorio.webp" width="240" alt="Star no GitHub"> |
| **07 Buscar e filtrar issues** | **08 Mover cartão no Kanban** | **09 Comentar e reagir** |
| <img src="07-issues.webp" width="240" alt="Buscar e filtrar issues"> | <img src="08-kanban.webp" width="240" alt="Mover cartão no Kanban"> | <img src="09-issue.webp" width="240" alt="Comentar e reagir"> |
| **10 Escolher labels** | **11 Painel de PRs** | **12 Checks chegando** |
| <img src="10-criar-issue.webp" width="240" alt="Escolher labels"> | <img src="11-painel-prs.webp" width="240" alt="Painel de PRs"> | <img src="12-detalhe-pr.webp" width="240" alt="Checks chegando"> |
| **13 Diff e comentário na linha** | **14 Marcar aviso como lido** | **15 Execução em andamento** |
| <img src="13-diff.webp" width="240" alt="Diff e comentário na linha"> | <img src="14-avisos.webp" width="240" alt="Marcar aviso como lido"> | <img src="15-actions.webp" width="240" alt="Execução em andamento"> |
| **16 Ir direto ao erro** | **17 Navegar no código** | **18 Resultado de busca** |
| <img src="16-logs.webp" width="240" alt="Ir direto ao erro"> | <img src="17-codigo.webp" width="240" alt="Navegar no código"> | <img src="18-busca-codigo.webp" width="240" alt="Resultado de busca"> |
| **19 Baixar e instalar APK** | **20 Trocar o tema** | **21 Falha, repetir e recuperar** |
| <img src="19-releases.webp" width="240" alt="Baixar e instalar APK"> | <img src="20-aparencia.webp" width="240" alt="Trocar o tema"> | <img src="21-erro-e-repetir.webp" width="240" alt="Falha, repetir e recuperar"> |
| **22 Sem conexão** | **33 Aviso antes de merge arriscado** |   |
| <img src="22-offline.webp" width="240" alt="Sem conexão"> | <img src="33-aviso-risco.webp" width="240" alt="Aviso antes de merge arriscado"> |   |

| ID | Comportamento | Hoje no app | Onde | Fatia | Quadros |
|---|---|---|---|---|---|
| 01 | **Entrar com o GitHub.** O código aparece em grupo, a cópia confirma no próprio botão e a espera só vira “Conta conectada” quando o GitHub autoriza. | “Código copiado” aparece abaixo do botão e, ao autorizar, o app entra direto. O rótulo no botão e “Conta conectada” são funções novas. | `GitHubSignIn.kt`, `DeviceSignInFlow.kt` | C41.2 | [ver](quadros/01-acesso.webp) |
| 02 | **Menu flutuante.** O indicador desliza entre as abas em 300 ms enquanto o conteúdo troca por esmaecimento. As abas não deslizam: elas são irmãs, não uma sequência. | Só falta o movimento. | `MainActivity.kt` | C41.1 | [ver](quadros/02-menu.webp) |
| 03 | **Abrir e voltar.** O detalhe entra 60 dp pela direita, a lista recua 30 dp, com esmaecimento em 350 ms; Voltar faz o caminho inverso, mais rápido, e a lista está no mesmo ponto. | Só falta o movimento. | `MainActivity.kt`, `NavigationStateSavers.kt` | C41.1 | [ver](quadros/03-abrir-detalhe.webp) |
| 04 | **Início carregando.** Os blocos vazios guardam o espaço exato do conteúdo. O dado real entra por cima, em cascata de 40 ms, sem empurrar nada. | Só falta o movimento. | `GitHubHomeScreen.kt`, `DailySummary.kt` | C41.2 | [ver](quadros/04-inicio.webp) |
| 05 | **Favoritar e filtrar.** A estrela preenche com uma mola curta. Ao filtrar, só o que sai recolhe; o que fica desliza para o lugar novo. | Só falta o movimento. | `GitHubRepositoriesScreen.kt`, `RepositoryFavorites.kt` | C41.3 | [ver](quadros/05-repositorios.webp) |
| 06 | **Star no GitHub.** O botão mostra a espera e só vira “Com star” depois do 204 do GitHub. O número rola um dígito junto com a confirmação. | Só falta o movimento. | `GitHubRepositoryDetailScreen.kt`, `GitHubRepositorySocial.kt` | C41.3 | [ver](quadros/06-detalhe-repositorio.webp) |
| 07 | **Buscar e filtrar issues.** O contador do filtro muda junto com a lista. Itens que saem recolhem em 300 ms; nada pisca nem volta ao topo. | O contador “Mostrando X de Y” só existe no Painel de PRs. Em issues é função nova. | `GitHubIssuesScreen.kt`, `WorkListSearchFilterBar.kt` | C41.4 | [ver](quadros/07-issues.webp) |
| 08 | **Mover cartão no Kanban.** O cartão sai de uma coluna e pousa na outra, que abre espaço antes. Mover não altera a issue no GitHub. | Mover é por diálogo. Arrastar é função nova; sem ela, anima só a mudança de coluna. | `GitHubIssuesScreen.kt`, `KanbanStore.kt` | C41.4 | [ver](quadros/08-kanban.webp) |
| 09 | **Comentar e reagir.** O comentário só entra na lista quando o GitHub confirma; até lá, o texto fica no campo. A reação sobe um número com mola. | Só falta o movimento. | `GitHubIssueDetailScreen.kt`, `CommentActionsAndReactions.kt` | C41.4 | [ver](quadros/09-issue.webp) |
| 10 | **Escolher labels.** A folha sobe em 350 ms e o fundo escurece junto. A marca de seleção é desenhada; ao fechar, as labels já estão no formulário. | Só falta o movimento. | `GitHubCreateIssueScreen.kt`, `IssueMetadataPickerSheet.kt` | C41.4 | [ver](quadros/10-criar-issue.webp) |
| 11 | **Painel de PRs.** As barras crescem uma vez, na primeira leitura. Tocar num cartão contorna a escolha e leva a lista até o filtro. | Só falta o movimento. | `PullRequestDashboardScreen.kt`, `PullRequestDashboardSummaryUi.kt` | C41.5 | [ver](quadros/11-painel-prs.webp) |
| 12 | **Checks chegando.** Cada check troca a espera pelo resultado no próprio lugar. O verde do topo só vem quando todos terminam; uma falha aparece na hora. | Os checks são lidos ao abrir e ao atualizar. Atualização automática é função nova. | `GitHubPullRequestsScreen.kt`, `PullRequestInsights.kt` | C41.5 | [ver](quadros/12-detalhe-pr.webp) |
| 13 | **Diff e comentário na linha.** O arquivo abre na vertical a partir do cabeçalho. A linha escolhida acende e continua visível acima da folha do comentário. | Só falta o movimento. | `UnifiedDiffBlock.kt`, `InlineReviewCommentSheet.kt` | C41.5 | [ver](quadros/13-diff.webp) |
| 14 | **Marcar aviso como lido.** O ponto encolhe na hora e volta se o GitHub recusar. Em “Não lidas”, o cartão recolhe depois, para dar tempo de ver o que saiu. | Só falta o movimento. | `GitHubNotificationsScreen.kt`, `GitHubNotificationsTriage.kt` | C41.6 | [ver](quadros/14-avisos.webp) |
| 15 | **Execução em andamento.** Só o job em andamento gira. A linha avança por job concluído, nunca por tempo estimado. | A tela mostra jobs e não se atualiza sozinha. Anima quando o usuário atualiza. A barra de progresso é função nova. | `GitHubActionsScreen.kt` | C41.6 | [ver](quadros/15-actions.webp) |
| 16 | **Ir direto ao erro.** “Ir para o erro” rola até a linha e ela acende uma vez. As linhas do log não entram animadas: texto longo precisa estar pronto para ler. | O log é texto em blocos. “Ir para o erro” é função nova. | `GitHubActionJobLogs.kt`, `GitHubActionsScreen.kt` | C41.6 | [ver](quadros/16-logs.webp) |
| 17 | **Navegar no código.** Entrar numa pasta empurra a lista para a esquerda e acrescenta o caminho no topo. A direção mostra se você desceu ou subiu. | Só falta o movimento. | `GitHubCodeBrowserScreen.kt` | C41.3 | [ver](quadros/17-codigo.webp) |
| 18 | **Resultado de busca.** Os resultados entram em cascata curta, no máximo seis itens. O trecho encontrado é marcado depois, para o olho ir direto nele. | O trecho encontrado não é destacado. O destaque é função nova. | `GitHubCodeBrowserScreen.kt` | C41.3 | [ver](quadros/18-busca-codigo.webp) |
| 19 | **Baixar e instalar APK.** O próprio botão vira a barra, com bytes reais. “Instalar” só aparece depois que o SHA-256 confere. | Sem hash publicado na release, o app avisa e ainda oferece instalar. Bloquear é decisão do proprietário. | `GitHubReleasesScreen.kt`, `GitHubReleaseDownloadWorker.kt` | C41.3 | [ver](quadros/19-releases.webp) |
| 20 | **Trocar o tema.** As cores fazem uma transição única de 300 ms na tela inteira. Nada muda de posição. | Só falta o movimento. | `AppTheme.kt`, `MainActivity.kt` | C41.6 | [ver](quadros/20-aparencia.webp) |
| 21 | **Falha, repetir e recuperar.** O aviso empurra a lista, sem cobrir. A última leitura continua visível. Ao recuperar, o aviso recolhe e o horário atualiza. | Só falta o movimento. | `GitHubErrorBanner.kt`, `AccessibilityComponents.kt` | C41.2 | [ver](quadros/21-erro-e-repetir.webp) |
| 22 | **Sem conexão.** A faixa entra pelo topo e as ações que escrevem perdem o destaque juntas. Nada some da tela. | Só falta o movimento. | `MainActivity.kt`, `GitHubCache.kt` | C41.2 | [ver](quadros/22-offline.webp) |
| 33 | **Aviso antes de merge arriscado.** O merge é permitido, mas o aviso lista os riscos antes. O botão fica desligado até marcar “Entendo o risco”, e Cancelar tem o destaque. | O app não avisa. Aprovado pelo proprietário para a C33.2. | `PullRequestActionsAndDiff.kt` | C33.2, C41.5 | [ver](quadros/33-aviso-risco.webp) |

## Autopilot

Estas telas ainda não existem no app. O Autopilot entra como segundo lado do Painel
de PRs; o menu continua com quatro abas.

| **23 Fila viva** | **24 Por que parou** | **25 Segurar para integrar** |
|---|---|---|
| <img src="23-fila.webp" width="240" alt="Fila viva"> | <img src="24-motivo.webp" width="240" alt="Por que parou"> | <img src="25-segurar.webp" width="240" alt="Segurar para integrar"> |
| **26 Estado do PC e pausa** | **27 Parear com o PC** | **28 Rebase limpo** |
| <img src="26-pausa.webp" width="240" alt="Estado do PC e pausa"> | <img src="27-parear.webp" width="240" alt="Parear com o PC"> | <img src="28-rebase.webp" width="240" alt="Rebase limpo"> |
| **29 Relatório do dia** | **30 Reparo com aprovação** | **31 PRs duplicados** |
| <img src="29-relatorio.webp" width="240" alt="Relatório do dia"> | <img src="30-reparo.webp" width="240" alt="Reparo com aprovação"> | <img src="31-duplicados.webp" width="240" alt="PRs duplicados"> |
| **32 Publicar com aprovação** |   |   |
| <img src="32-release.webp" width="240" alt="Publicar com aprovação"> |   |   |

| ID | Comportamento | Hoje no app | Onde | Fatia | Quadros |
|---|---|---|---|---|---|
| 23 | **Fila viva.** O contorno marca o único PR em operação. Integrado, o cartão recolhe e o contador sobe. O PR vermelho fica no lugar e não trava os outros. | Tela nova. | nova aba Autopilot no Painel de PRs | C34.1, C36.1 | [ver](quadros/23-fila.webp) |
| 24 | **Por que parou.** As regras entram na ordem em que são avaliadas, 120 ms entre linhas. A conclusão vem por último, já com a ação que resolve. | Tela nova. | nova folha no detalhe do PR | C33.2, C41.5 | [ver](quadros/24-motivo.webp) |
| 25 | **Segurar para integrar.** O botão enche em 900 ms de pressão real, mesmo sem animação, e vibra ao completar; soltar antes cancela. “Integrado” só aparece com a confirmação do GitHub. No TalkBack, vira toque duplo com diálogo. | Tela nova. | `PullRequestActionsAndDiff.kt` | C34.2 | [ver](quadros/25-segurar.webp) |
| 26 | **Estado do PC e pausa.** O ponto pulsa só enquanto o PC responde. Pausar muda tudo em 150 ms, sem animação de espera: é um freio. | Tela nova. | nova tela Controle do Autopilot | C35.2 | [ver](quadros/26-pausa.webp) |
| 27 | **Parear com o PC.** O traço liga os dois aparelhos só depois que o código confere dos dois lados. O endereço e o nome do PC ficam visíveis antes de confirmar. | Tela nova. | nova tela Parear PC | C35.2 | [ver](quadros/27-parear.webp) |
| 28 | **Rebase limpo.** Os commits do PR sobem e reencaixam na ponta da main. O movimento explica a operação uma vez; depois, só a etiqueta muda. | Tela nova. | detalhe do item na aba Autopilot | C36.2 | [ver](quadros/28-rebase.webp) |
| 29 | **Relatório do dia.** Os números entram prontos, sem contagem falsa. A barra cresce por situação e cada linha abre os PRs correspondentes. | Tela nova. | `DailySummary.kt` | C36.3 | [ver](quadros/29-relatorio.webp) |
| 30 | **Reparo com aprovação.** As linhas alteradas entram uma a uma para o olho seguir a mudança. Enviar ao PR nunca faz merge: devolve o PR para a fila. | Tela nova. | nova tela Precisa de você | C38.2 | [ver](quadros/30-reparo.webp) |
| 31 | **PRs duplicados.** Os dois PRs se aproximam e o trecho igual acende nos dois. Fechar exige confirmação; o cartão só sai depois dela. | Tela nova. | nova seção no Painel de PRs | C39.1 | [ver](quadros/31-duplicados.webp) |
| 32 | **Publicar com aprovação.** As etapas acendem em ordem e param na sua aprovação. A linha não passa desse ponto sozinha. | Tela nova. | `GitHubReleasesScreen.kt` | C40.1 | [ver](quadros/32-release.webp) |

## Refazer

```bash
cd docs/design/movimento/fonte
node gerar.js          # tudo
node gerar.js 05,23    # só algumas
node gerar.js texto    # só este README
```

Requer `playwright` com Chromium e Python com Pillow. Cada arquivo deve ficar abaixo de 500 KB.
