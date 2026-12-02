# Controle GitHub: abrir a release exata ao tocar no aviso

**Prioridade:** P2. Especificação para o agente implementar; não é uma correção já entregue.

**Evidência na v2.7.1.** [A tela de notificações](https://github.com/playertwo1/controlegithub/blob/v2.7.1/app/src/main/java/com/playertwo/controlegithub/GitHubNotificationsScreen.kt#L178-L232) ativa Releases por um booleano, sem passar o ID. Assim, o toque abre a lista do repositório, não a release específica. Revisão de código, não teste físico. Complementa o #4 sem reabrir o escopo de README.

### Implementação
1. Faça o resolvedor produzir um destino tipado para Release quando houver referência inequívoca e correspondente àquele repositório na sessão. Encaminhe o destino pela abertura do Android até a tela de release e busque/focalize o item exato mesmo que ele não apareça na primeira página.
2. Quando o destino não for confiável, estiver inacessível ou não estiver disponível offline, indique o motivo e ofereça a lista do mesmo repositório, quando possível. Não use a release mais nova como substituta. Preserve restrições do cliente GitHub, estado de lido e retorno para Avisos.
3. Preserve navegação de issue, PR, resumo de avisos e as imagens inline do README.

### Aceite
- [ ] Fixture com duas releases no mesmo repo: tocar na antiga abre a antiga, na abertura fria e com app já aberto.
- [ ] ID ausente, repo divergente e offline sem cache têm fallback explícito. Offline com o item em cache pode abrir o alvo exato.
- [ ] Valide em emulador e, se disponível, Android real. Sem acesso ao aparelho, marque NOT_RUN e informe o que foi coberto por testes.

### Entrega do agente

Antes de editar, confirme o comportamento na base atual e leia as orientações do repositório. Mantenha o escopo, apresente diff, comandos/resultados e limites da validação. Não faça merge, release ou alterações em contas reais.
