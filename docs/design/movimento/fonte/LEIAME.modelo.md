<!-- Gerado por fonte/gerar.js a partir de fonte/cenas.js. Edite a fonte, não este arquivo. -->
# Movimento — animações de referência

{{TOTAL}} animações para as telas atuais e para o Autopilot. São **maquetes**, não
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

{{GRADE_APP}}

{{TABELA_APP}}

## Autopilot

Estas telas ainda não existem no app. O Autopilot entra como segundo lado do Painel
de PRs; o menu continua com quatro abas.

{{GRADE_AUTOPILOT}}

{{TABELA_AUTOPILOT}}

## Refazer

```bash
cd docs/design/movimento/fonte
node gerar.js          # tudo
node gerar.js 05,23    # só algumas
node gerar.js texto    # só este README
```

Requer `playwright` com Chromium e Python com Pillow. Cada arquivo deve ficar abaixo de 500 KB.
