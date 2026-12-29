# Prompt — executar o roadmap

Copie o texto abaixo para a IA, uma fatia por vez. Para escolher a fatia, troque a
primeira linha por "Execute a tarefa C41.1".

```text
Execute a próxima tarefa do roadmap do ControleGitHub.

1. Leia AGENTS.md, PROJECT_STATE.md e docs/EXECUTION.md. Rode python3 scripts/check_plan.py
   e use a primeira tarefa elegível.
2. Leia o contrato dela em plan/contracts/. Para C33 a C40, leia também docs/AUTOPILOT.md.
   Para telas e animações, siga docs/design/movimento/README.md; são maquetes com dados
   fictícios, não copie os dados.
3. Confira se a main mudou e se já existe PR aberto para a mesma tarefa. Trabalhe em uma
   branch nova, só no escopo do contrato, reaproveitando o código que ele cita.
4. Se faltar uma decisão minha, marque a tarefa como BLOCKED com a pergunta, me avise
   e siga para outra elegível independente. Se não houver, pare.
5. Rode todos os comandos da seção Verificação. Registre em docs/evidence/ o comando, o
   resultado e o commit testado. O que não rodou é NOT_RUN, nunca PASS. Não desative,
   pule nem afrouxe teste.
6. Peça uma auditoria independente do diff e corrija o que ela achar.
7. Atualize plan/tasks.json, PROJECT_STATE.md e, se o usuário notar a mudança,
   CHANGELOG.md. Abra um PR e me diga o que mudou, o que foi testado e o que ficou
   pendente. Não faça merge nem release sem eu pedir.
```

Hoje há dois caminhos independentes: `C33.2` (motivo do bloqueio) e `C41.1` (base de
movimento). O estado atual está sempre em `plan/tasks.json`.
