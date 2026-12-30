# ControleGitHub v2.15.0

## Novo

- **Aba Autopilot no Painel de PRs:** mostra a ordem de integração, quem é o próximo e por que cada PR está parado.
- **Integrar pela fila:** segure o botão no próximo PR. O app lê tudo de novo antes de enviar e só diz "Integrado" depois da confirmação do GitHub. "Atualizar branch" traz a base para um PR atrasado.
- **"Por que parou":** cada PR mostra, regra por regra, o que falta para integrar.
- **Aviso antes de um merge arriscado**, como sem checks ou com a branch atrasada. O merge continua permitido, depois de marcar "Entendo o risco".
- **Movimento em todo o app:** menu, telas, Início, repositórios, issues, Kanban, pull requests, avisos, Actions e tema. Com as animações do Android desligadas, tudo vai direto ao fim.

## Alterado

- "Pronto" só aparece quando todas as regras foram lidas e aprovadas. Se algo não puder ser lido, o app diz que não foi possível confirmar.

## Limites

- Num repositório que não deixa o app ler as regras da branch, nenhum PR aparece como "Pronto".
- O Autopilot ainda não integra sozinho: cada merge depende do seu toque.
- Não testado em aparelho com TalkBack nem com merge pela fila em repositório real.

Pacote `com.playertwo.controlegithub`, versão `2.15.0` (`versionCode = 123`), Android 8.0 (API 26) ou superior.
