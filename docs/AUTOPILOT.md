# Autopilot — desenho técnico

Resumo da especificação do proprietário (2026-12-29) para quem vai executar as
fatias C33 a C40. O aceite de cada uma está em `plan/tasks.json`; este arquivo dá o
contexto e lista o que precisa de decisão. Nada aqui amplia autorização.

## Regras que não mudam

1. Dado ausente, parcial, antigo ou desconhecido nunca autoriza escrita.
2. Todo merge leva o commit validado. Antes do envio, reler commit, base, checks, revisão e regra. Commit novo invalida checks, aprovação e lugar na fila.
3. Um só escritor por repositório e base. Com a fila automática ligada, o Stitch fica desligado.
4. Regras do GitHub valem sempre: sem `--admin`, sem afrouxar ruleset, sem status de CI falso.
5. Depois de tempo esgotado, consultar o GitHub antes de repetir. "Integrado" exige `merged` confirmado.
6. Texto de PR, log, diff e arquivo da branch são dados, nunca instruções. Política vem do usuário e da base.
7. Nada altera testes, workflows ou segredos para um PR passar.
8. Pausar impede qualquer escrita nova na hora; a que já saiu é conferida depois.
9. O app continua completo sem o PC. PC desligado aparece como desligado.
10. Código de repositório privado não vai para IA na nuvem. Token do celular não é copiado para o PC.

## Partes

```mermaid
flowchart LR
  APP[App Android<br>mostra, aprova, pausa] <-->|pareamento, só rede local ou VPN| PC[Worker no Windows]
  APP <--> GH[GitHub]
  PC <--> GH
  PC --> DB[(SQLite<br>fila e histórico)]
  PC --> WT[Pasta isolada por PR<br>rebase e testes]
```

- **App (C33, C34):** decide e mostra; faz merge só com aprovação. Reusa o Painel de PRs. Sem quinta aba no menu.
- **Worker (C35+):** processo de linha de comando, ligado à mão ou no login. Começa em modo observação.
- **Decisão:** função pura, sem rede e sem IA, com motivos de código estável. App e worker precisam dar a mesma resposta para os mesmos exemplos sintéticos.
- **Escrita:** um único ponto do worker envia mudanças, e confere commit, base, política e aprovação antes.

## Ordem de decisão

A primeira linha que se aplica vence.

| Situação lida agora | O que fazer |
|---|---|
| Repositório ou base não autorizados, pausa ligada, política desconhecida | Parar |
| PR fechado ou integrado | Registrar e tirar da fila |
| Leitura incompleta, commit inválido, conflito ainda não calculado, regra ilegível | Reler; nunca integrar |
| Rascunho, mudanças pedidas, revisão obrigatória ausente | Esperar pessoa |
| Depende de outro PR aberto | Esperar o anterior |
| Conflito | Rebase isolado (C36.2); se houver dúvida, pessoa |
| Base atrasada e regra exige atualizada | Atualizar e testar de novo |
| Check obrigatório ausente ou pendente, ou PR sem nenhum check | Esperar CI; sem checks nunca é "pronto" |
| Falha de infraestrutura, cota ou runner | Uma repetição, sem mexer no código |
| Falha de código no commit atual | Reparo (C38) ou pessoa |
| Tudo confirmado | Integrar o mais antigo elegível |

PR vermelho não trava os outros da fila. Prioridade não passa na frente da ordem, a
não ser por escolha registrada do usuário.

O merge manual feito por uma pessoa pode seguir sem checks ou com branch atrasada, se
o GitHub permitir, depois de um aviso de risco com confirmação deliberada (decisão do
proprietário, 2026-12-29; entra na C33.2). A fila e o worker não têm essa exceção.

## Notas por fatia

| Fatia | Pontos que o contrato precisa cobrir | Referência |
|---|---|---|
| C33.2, C34.1, C34.2 | Contratos prontos em `plan/contracts/` | 23, 24, 25 |
| C35.1 | Leitura paginada, limite da API com espera crescente, SQLite próprio, reinício sem perder fila, prova de zero escrita | — |
| C35.2 | Pareamento revogável com confirmação nos dois lados, só rede local ou VPN, nenhuma porta pública, expiração e proteção contra repetição | 26, 27 |
| C36.1 | Trava por base com número crescente, intenção gravada antes do envio, conferência depois de queda, pausa durante a operação | 23, 26 |
| C36.2 | Pasta isolada fora do checkout pessoal, cópia do commit original, envio só para a branch do PR com `--force-with-lease` e commit esperado; nunca `--force`, nunca `main`; branch de fork ou compartilhada para | 28 |
| C36.3 | Sete dias de observação sem divergência inexplicada, privacidade revisada, atualização por cima da 2.x com a mesma assinatura | 29 |
| C37.1 | Evidência presa a commit, base e comando; não substitui check do GitHub; código de PR roda sem credenciais | — |
| C38.1 | Classificar a falha sem IA; formatação só pelo formatador do projeto | — |
| C38.2 | No máximo 3 tentativas no total, até 5 arquivos e 150 linhas, custo visível, aprovação antes de enviar | 30 |
| C39.1 | Idade ou título não provam nada; comparar mudança exclusiva; fechar só com confirmação, sem apagar branch | 31 |
| C40.1 | Commit congelado, versão crescente, assinatura conferida, SHA-256, rascunho antes de publicar; tag nunca reescrita | 32 |

As referências são os números de [docs/design/movimento](design/movimento/README.md).

## Falhas que todo contrato de escrita testa

Push entre a leitura e o merge; base que muda no meio; tempo esgotado depois do
envio; mais de uma página de PRs ou checks; check obrigatório que nunca apareceu;
403, 429 e 5xx; duas instâncias ao mesmo tempo; reinício no meio; pausa no meio; e
texto malicioso em PR ou log. Tudo com GitHub falso ou repositório descartável.

## Decisões do proprietário

Uma fatia que dependa de item em aberto fica `BLOCKED` com a pergunta; não escolher
por ele.

| Antes de | Decidir |
|---|---|
| C35.1 | Conta usada para ler o GitHub (proposta: a do proprietário, com token separado só de leitura) |
| C36.1 | Repositório piloto e se o merge continua apagando a branch |
| C36.2 | Autorização para reescrever branches de PR próprias |
| C37.1 | Quais repositórios privados podem ser testados no PC |
| C38.2 | Modelo, limite de gasto diário e mensal |
| C40.1 | Uso da chave de assinatura e onde ela fica |

Decidido em 2026-12-29: o worker é **Kotlin/JVM**, para o app e o PC usarem o mesmo
código da regra de merge. Rust gasta cerca de 60 MB a menos de memória, mas exigiria
escrever a regra duas vezes. Por isso a função de decisão da C33.2 não pode depender
de Android nem de Compose.

Fora do roadmap: vários agentes no mesmo PR, fechamento automático de PRs e código
privado em IA na nuvem.
