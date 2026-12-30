# Worker de observação

O worker lê PRs públicos autorizados e grava uma fila local. Ele não envia mudanças ao GitHub.

## Instalar e configurar

Use Java 17. Compile e rode pelo projeto:

```powershell
./gradlew :worker:installDist
# Executável: worker/build/install/worker/bin/worker.bat
```

Crie `%LOCALAPPDATA%/ControleGitHubWorker/config.json` com a lista exata de repositórios e bases. Exemplo:

```json
{"repositories":[{"repository":"playertwo1/controlegithub","bases":["main"]}]}
```

Uma lista vazia não faz chamadas de rede. Bases e repositórios fora dessa lista são ignorados.

## Token

Crie um token fine-grained restrito aos repositórios da configuração, com `Metadata: Read-only`, `Contents: Read-only`, `Pull requests: Read-only` e `Commit statuses: Read-only`. O worker aceita somente repositórios públicos.

Abra um terminal interativo e rode `worker/build/install/worker/bin/worker.bat token salvar`; digite o token no campo oculto. O token vai para o Gerenciador de Credenciais do Windows. Para removê-lo, rode `worker/build/install/worker/bin/worker.bat token apagar`.

## Usar e apagar os dados

Rode `worker/build/install/worker/bin/worker.bat observar --uma-vez` para um ciclo ou `worker/build/install/worker/bin/worker.bat observar` para atualizar a cada minuto. `worker/build/install/worker/bin/worker.bat fila` mostra a última fila salva e a identifica como antiga depois que o processo reinicia.

Para apagar tudo, rode `worker.bat token apagar` e remova a pasta `%LOCALAPPDATA%/ControleGitHubWorker`. Essa pasta contém a configuração e o banco local.
