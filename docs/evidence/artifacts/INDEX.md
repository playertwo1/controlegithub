# Evidência bruta fora do git

Os `logcat-<classe>-<teste>.txt` gerados pelo Gradle em `connectedDebugAndroidTest` não são mais
versionados. Os relatórios HTML, os XML JUnit, os `.log` e os `.md` de evidência continuam aqui.

| Pasta de origem (C21.2) | Arquivos | Bytes originais |
|---|---:|---:|
| `C21.2-connected-after-api28-20261021/` | 204 | 24.365.872 |
| `C21.2-connected-after-api28-final-20261021/` | 204 | 23.796.187 |
| `C21.2-isolated-saf-api28-20261021/` | 1 | 35.909 |
| `C21.2-isolated-saf-api28-first-attempt-20261021/` | 1 | 230.623 |
| **Total** | **410** | **48.428.591** |

Pacote: `controlegithub-C21.2-logcat-20261021.tar.gz`, 4.298.290 bytes. Inclui um `SHA256SUMS`
com o hash de cada arquivo, com o caminho original.

SHA-256 do pacote: `9e5e178803113d5f067ad076933e2cc6d9f0d9eb1b57f9e45166096a23f5cfa1`

Onde está: armazenamento local do dono do repositório (`Documentos/controlegithub-evidencia/`); não foi
publicado em release. Os mesmos arquivos continuam no histórico do git, por exemplo em
`git show ebe3ea8:<caminho original>`.
