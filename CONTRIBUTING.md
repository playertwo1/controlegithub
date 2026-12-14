# Contribuição

Leia `AGENTS.md`, descreva o problema e mantenha o diff focado.
Instale os hooks locais com `pre-commit install` e execute `pre-commit run --all-files`
para validar higiene de arquivos, segredos e `plan/tasks.json`.
Formate código Kotlin e scripts Gradle com `./gradlew spotlessApply` e verifique com
`./gradlew spotlessCheck`. Antes de abrir ou atualizar um PR, execute os mesmos comandos do CI:
`python3 scripts/check_plan.py` e
`./gradlew spotlessCheck assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug --console=plain`.
Para mudanças na navegação, execute o teste instrumentado com emulador
(`./gradlew connectedDebugAndroidTest`). Registre o que executou e o que ficou NOT_RUN.
Atualize imagens apenas quando a interface mudar; não inclua dados privados.

PRs devem descrever problema, comportamento resultante e evidência.
Mudanças relevantes recebem auditoria independente antes de serem consideradas
concluídas. Não altere resultados para ocultar erros.
