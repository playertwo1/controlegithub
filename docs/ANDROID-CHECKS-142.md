# Android checks #142: diagnóstico do teste de cancelamento

## Evidência

- [#142 — job build](https://github.com/playertwo1/controlegithub/actions/runs/47502578375/job/145619673959): push em `main`, commit [5b44c03](https://github.com/playertwo1/controlegithub/commit/5b44c03f429812a686ae3954ee076f351ca95afe), Temurin 17.0.21. Setup, plano, SDK, compilação Kotlin e `assembleDebug` passaram. A falha ocorreu em `:app:testDebugUnitTest`: 246 testes, 1 falha e 2 ignorados. O lint iniciou, mas sua conclusão não ficou demonstrada no log.
- O único erro registrado foi `GitHubIssueDetailCancellationTest.cancellingLoaderDisconnectsAnInFlightDetailRequest` (AssertionError na linha 33). [A linha](https://github.com/playertwo1/controlegithub/blob/5b44c03f429812a686ae3954ee076f351ca95afe/app/src/test/java/com/playertwo/controlegithub/GitHubIssueDetailCancellationTest.kt#L24-L34) verifica se o retorno do worker foi `Failed`; o log não mostra se houve retorno diferente ou exceção no worker. Nenhum artefato de teste foi publicado por essa execução.
- [#141 — PR #7](https://github.com/playertwo1/controlegithub/actions/runs/47453185065) passou. Os blobs de `GitHubIssueDetailCancellationTest.kt`, `GitHubIssueDetail.kt` e `GitHubHttpClient.kt` são idênticos em `02c83d0` (main anterior) e `5b44c03` (merge). O #7 não modificou o caminho de cancelamento; não há evidência para desfazer o atalho **Abrir no navegador**.

## Hipótese e próxima correção

O teste usa uma conexão HTTP local e duas threads. O servidor sinaliza o recebimento e libera a resposta também por tempo (5 s); o worker publica o resultado somente se não lançar exceção. O log disponível não distingue resultado inesperado, exceção na conexão ou temporização. A causa do teste vermelho está localizada, mas a causa raiz de execução não está confirmada. Não aumentar timeouts, aceitar sucesso após cancelamento, aplicar retries ou ignorar o teste sem reproduzir e identificar o comportamento.

1. Rodar abaixo em checkout isolado do mesmo SHA e JDK, preservando o XML de `testDebugUnitTest` (apenas fixtures sintéticos).
2. Se falhar, capturar explicitamente o resultado/erro do worker e sincronizar a liberação da resposta com o teste. Manter o contrato: cancelar a requisição em voo, terminar o worker e devolver `CANCELLED`. Se a causa estiver na conexão real, corrigir somente o ponto reproduzido.
3. Validar o teste focado repetidamente, depois a suíte completa e o check da PR; validar main somente após merge aprovado pelo dono.

```bash
python3 scripts/check_plan.py
./gradlew :app:testDebugUnitTest --tests '*GitHubIssueDetailCancellationTest' --rerun-tasks --console=plain
./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain
```

Validação desta PR: revisão dos logs e comparação de blobs executadas; Gradle, reprodução da falha, teste físico, APK de release e publicação: **NOT_RUN**. Esta PR é documental, não altera versão nem código Android.
