# Worker de observação

O worker lê PRs públicos autorizados e grava fila e histórico locais. Ele não envia mudanças ao GitHub.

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

Uma lista vazia não faz chamadas de rede. PRs empilhados entram na fila da base final autorizada; filas cuja base final não está na lista são ignoradas.

## Token

Crie um token fine-grained restrito aos repositórios da configuração, com `Metadata: Read-only`, `Contents: Read-only`, `Pull requests: Read-only` e `Commit statuses: Read-only`. O worker aceita somente repositórios públicos.

Abra um terminal interativo e rode `worker/build/install/worker/bin/worker.bat token salvar`; digite o token no campo oculto. O token vai para o Gerenciador de Credenciais do Windows. Para removê-lo, rode `worker/build/install/worker/bin/worker.bat token apagar`.

## Usar e apagar os dados

- `worker.bat observar --uma-vez`: executa um ciclo de leitura.
- `worker.bat observar`: executa continuamente a cada 5 minutos; em falhas transitórias registra código e próximo horário, marca a fila salva como antiga e tenta no próximo ciclo (encerra apenas em HTTP 401, configuração inválida ou segunda instância).
- `worker.bat fila`: apenas lê e exibe a última fila na ordem real, com base autorizada, horário da leitura e indicação `(antiga)` quando aplicável; funciona mesmo com `observar` ativo.

Para apagar tudo, rode `worker.bat token apagar` e remova a pasta `%LOCALAPPDATA%/ControleGitHubWorker`. Essa pasta contém a configuração e o banco local.
