# Spec: reduzir o peso do `docs/` no controlegithub

- Repositório: `playertwo1/controlegithub` (público)
- Base analisada: `main` em `ebe3ea879ed653b4f7fc8c097e1c41e52cea7bbe`
- Data: 12/12/2026
- Aprovação: "Sim, abrir PR com spec no controlegithub para reduzir o peso do docs/"
- Tipo: spec para outra pessoa implementar. Este PR não apaga, converte nem move nenhum arquivo.
- Testes: NOT_RUN (este PR só contém a spec)

## 1. Contexto e evidência

Medições feitas com `git ls-tree -r -l HEAD docs` na base acima (bytes dos blobs, sem depender do sistema de arquivos; há nomes com espaços, por exemplo `results/Pixel_9(AVD) - 17/`).

| Grupo | Arquivos | Bytes | % do repositório |
|---|---:|---:|---:|
| Repositório inteiro (rastreado) | 1.298 | 78.886.689 | 100% |
| `docs/` | 1.057 | 76.742.198 | 97,3% |
| `docs/evidence/` | 1.004 | 64.091.577 | 81,3% |
| `docs/evidence/**` `.txt` | 415 | 48.445.548 | 61,4% |
| — dos quais `logcat-*.txt` | 410 | 48.428.591 | 61,4% |
| `docs/evidence/**` `.png` | 68 | 11.420.212 | 14,5% |
| `docs/design/` (7 PNG + README e 2 JSON) | 10 | 11.511.838 | 14,6% |
| — só os 7 `docs/design/*.png` | 7 | 11.483.379 | 14,6% |
| `docs/screens/` (6 PNG do README) | 6 | 971.037 | 1,2% |
| Todos os PNG em `docs/` | 81 | 23.874.628 | 30,3% |
| `docs/evidence/**` HTML | 301 | 1.191.945 | 1,5% |
| `docs/evidence/**` `.pb` | 8 | 984.551 | 1,2% |
| `docs/evidence/**` XML | 61 | 706.356 | 0,9% |
| `docs/evidence/**` `.log` | 58 | 676.342 | 0,9% |
| `docs/evidence/**` `.textproto` | 3 | 339.653 | 0,4% |
| `docs/evidence/**` `.md` | 61 | 252.676 | 0,3% |

Detalhe das pastas de evidência:

| Pasta | Arquivos | Bytes |
|---|---:|---:|
| `docs/evidence/artifacts/C21.2-connected-after-api28-final-20261021/` | 266 | 24.891.378 |
| `docs/evidence/artifacts/C21.2-connected-after-api28-20261021/` | 254 | 24.550.604 |
| `docs/evidence/` (raiz: 58 `.md`, 56 PNG, 40 `.log`) | 154 | 10.760.572 |
| `docs/evidence/artifacts/C22.1/` | 65 | 1.231.668 |
| `docs/evidence/images/` | 12 | 1.221.421 |
| demais `docs/evidence/artifacts/*` | 253 | ~1.435.000 |

Maiores arquivos:

| Bytes | Arquivo |
|---:|---|
| 1.720.726 | `docs/design/00-overview-oneui-v2.png` |
| 1.708.062 | `docs/design/03-work-final.png` |
| 1.638.521 | `docs/design/04-notifications-actions-v2.png` |
| 1.631.924 | `docs/design/02-repositories-v2.png` |
| 1.623.850 | `docs/design/05-organization-settings-final.png` |
| 1.591.913 | `docs/design/06-system-states-v2.png` |
| 1.568.383 | `docs/design/01-access-v2.png` |
| 1.395.495 | `docs/evidence/C06-device-code.png` |
| 399.667 | `docs/evidence/artifacts/C21.2-connected-after-api28-20261021/logcat-com.playertwo.controlegithub.GitHubRepositoriesFilterScreenTest-searchAndCombinedFiltersStayLocalAndCanBeCleared.txt` |

### O que são os `.txt`

- 410 dos 415 `.txt` são `logcat-<classe>-<teste>.txt`: a saída bruta do logcat do aparelho/emulador capturada pelo Gradle em cada teste instrumentado (`connectedDebugAndroidTest`). Um por teste e por execução. Exemplo de conteúdo: linhas `I TestRunner: started: ...` e milhares de avisos repetidos `W skia: AGTM parsing failed ...`.
- Os outros 5 `.txt` são pequenos (duas saídas de `aapt`, dois códigos de saída e um `lint-results.txt`, somando cerca de 17 KB) e não pesam.
- 408 dos 410 estão em duas pastas de 21/10/2026: `C21.2-connected-after-api28-20261021/` (204) e `C21.2-connected-after-api28-final-20261021/results/Pixel_9(AVD) - 17/` (204). São duas execuções completas da mesma suíte, ou seja, a mesma evidência guardada duas vezes (tentativa e execução final). Os outros 2 estão nas pastas `C21.2-isolated-saf-api28-*`.
- Todos entraram em um único commit: `29fa2e9` (22/10/2026, "C21.2/C22.1: downloads de release e leitura Markdown"), que adicionou 811 arquivos.
- Nenhum script do repositório (`scripts/` só tem `check_plan.py`) nem o workflow `.github/workflows/android.yml` gera ou copia esses arquivos. Foram copiados à mão/por agente a partir de `app/build/outputs/androidTest-results/connected/`, que fica fora do git.
- Precedente interno: `docs/evidence/C08.2.md` diz que "os arquivos brutos de logcat do Gradle ficam em `app/build/outputs/androidTest-results/connected/debug/` e não são versionados".

### Compressão medida (cópia local, nada commitado)

| Conteúdo | Bruto | `.tar.gz` | `.tar.xz` |
|---|---:|---:|---:|
| 410 `logcat-*.txt` | 48.428.591 | 4.271.281 | 1.073.192 |
| Todos os arquivos de texto de `docs/evidence/artifacts/` (825) | 51.117.242 | 4.565.245 | 1.164.596 |
| `docs/evidence/` inteiro (1.004) | 64.091.577 | 15.111.326 | 10.670.756 |

Os logcat comprimem muito (cerca de 91% em `.tar.gz`) porque repetem as mesmas linhas.

### Conversão para WebP medida (Pillow 13, `method=6`, cópia local em pasta temporária, nada commitado)

| Grupo | PNG | PNG (bytes) | WebP sem perdas | Economia | WebP com perdas q90 | Economia |
|---|---:|---:|---:|---:|---:|---:|
| `docs/design/` (1536×1024, RGB) | 7 | 11.483.379 | 7.006.484 | 39,0% | 917.838 | 92,0% |
| `docs/evidence/**` | 68 | 11.420.212 | 3.697.592 | 67,6% | 4.986.464 | 56,3% |
| `docs/screens/` (1080×2424, RGBA) | 6 | 971.037 | 326.044 | 66,4% | 435.184 | 55,2% |
| Total | 81 | 23.874.628 | 11.030.120 | 53,8% (−12,84 MB) | 6.339.486 | 73,4% (−17,54 MB) |

Observações: os mockups de design são imagens geradas, com ruído, e por isso o WebP sem perdas economiza menos neles (39%). O q90 economiza 92% neles, mas é com perdas e precisa de conferência visual. Nas capturas de tela, o sem perdas ganha do q90, então para elas o sem perdas é o certo. Referência: o orbit-pj converteu 22 PNG para WebP sem perdas no commit `04fba25a` (ex.: `arcade.png` 115.759 bytes → `arcade.webp` 54.974 bytes).

### Histórico e tamanho do `.git`

- `git count-objects -vH`: 1 pack, 4.173 objetos, `size-pack: 24.28 MiB`.
- Blobs de todas as refs por prefixo (tamanho no pack): `docs/evidence/` 1.026 blobs, 64,3 MB brutos, 12,8 MB no pack; resto de `docs/` 131 blobs, 13,3 MB brutos, 11,1 MB no pack (quase tudo PNG); demais 961 blobs, 14,3 MB brutos, 1,2 MB no pack.
- A história acrescenta pouco além da árvore atual: nenhum arquivo de `docs/` foi apagado em nenhum commit de todas as branches. Tirar arquivos da árvore atual reduz o clone seguinte, mas o `.git` só diminui com reescrita de histórico (opção c).
- O repositório é público e tem 15 tags e 18 refs `refs/pull/*`.

### Referências a caminhos de `docs/`

- `scripts/check_plan.py` (roda no CI em `.github/workflows/android.yml`) confere que cada `evidence` de `plan/tasks.json` existe como arquivo. Os 54 campos `evidence` apontam para `.md` em `docs/evidence/` (ex.: `docs/evidence/C21.2.md`). Nenhum aponta para `.txt`, logcat ou PNG. Os `.md` de evidência precisam continuar no repositório.
- `README.md` linhas 43 e 47 mostram as 6 imagens `docs/screens/0{1..6}-*.png`.
- `docs/design/README.md` liga os 7 `docs/design/*.png` (linhas 14 a 83). `plan/contracts/C06.2.md:19` cita `docs/design/02-repositories-v2.png`. `PROJECT_STATE.md:339` cita `docs/design/README.md`.
- `docs/evidence/C21.2.md` (linhas 46 a 96) liga as pastas `artifacts/C21.2-*`, os relatórios HTML, os XML JUnit e os `.log`, mas não liga nenhum `logcat-*.txt` individual.
- PNG de evidência citados por caminho: `docs/evidence/C06-real-comparison.md`, `C09.1.md`, `C11.2.md`, `C18.2.md` e `PROJECT_STATE.md:273`.
- `.gitattributes` linhas 5 a 7 tratam `docs/evidence/artifacts/C22.1/*.{pb,log,xml}`.
- Nenhum código Kotlin, Gradle ou workflow referencia `docs/evidence` ou `docs/design`.

## 2. Objetivo

Reduzir o tamanho de `docs/` (hoje 76,7 MB, 97% do repositório) sem perder a rastreabilidade das evidências: manter os `.md` de evidência, os relatórios de resultado (HTML/JUnit) e as imagens usadas em documentos, e impedir que evidências brutas geradas voltem a ser versionadas.

## 3. Escopo e fora de escopo

Escopo:
- `docs/evidence/artifacts/**` gerados por ferramentas (logcat, e opcionalmente HTML/CSS/JS/`.pb`/`.textproto`).
- PNG em `docs/design/`, `docs/screens/` e `docs/evidence/`.
- `.gitignore`, links e referências afetados.

Fora de escopo:
- Mudar código do app, Gradle ou workflow.
- Apagar os `.md` de evidência ou mudar `plan/tasks.json`.
- Reescrever histórico sem um "sim" separado do Rafael (opção c).
- Outros repositórios.

## 4. Opções (recomendada primeiro)

### Opção (a) — Recomendada: parar de versionar a evidência bruta gerada

1. Tirar do índice, sem apagar do histórico, os 410 `docs/evidence/artifacts/**/logcat-*.txt` (`git rm --cached`), e opcionalmente os arquivos auxiliares gerados de relatório HTML (`css/`, `js/`).
2. Antes de tirar, empacotar esses arquivos em um arquivo compactado com `SHA256SUMS` e guardá-los fora do git: como anexo de uma release existente/nova (ex.: "evidence-C21.2") ou como artefato de Actions. **Publicar release ou enviar anexo precisa de ok do Rafael.** Alternativa sem publicação: guardar o pacote no armazenamento local do Rafael e registrar no repositório só o nome, o tamanho e o SHA-256.
3. Adicionar ao `.gitignore`:
   ```
   docs/evidence/artifacts/**/logcat-*.txt
   ```
4. Criar um índice pequeno, `docs/evidence/artifacts/INDEX.md`, com a lista das pastas, a quantidade de arquivos, o tamanho original, o nome do pacote e o SHA-256, e apontar nele a partir de `docs/evidence/C21.2.md`.

Economia estimada na árvore: **48,43 MB** (logcat). O pacote `.tar.gz` tem cerca de 4,3 MB e o `.tar.xz` cerca de 1,1 MB.

Prós: maior ganho com menor risco; os resultados de teste (HTML, JUnit XML, `.log`) e os `.md` continuam versionados; nenhum link de documento quebra, porque nenhum documento cita um logcat individual.
Contras: quem quiser o logcat bruto precisa baixar o pacote; o `.git` continua do mesmo tamanho até a opção (c).

### Opção (b): converter PNG para WebP

1. `docs/design/*.png` (7): WebP sem perdas (−4,48 MB) ou, se o Rafael aceitar perdas após conferência visual, q90 (−10,57 MB).
2. `docs/evidence/**/*.png` (68) e `docs/screens/*.png` (6): WebP sem perdas (−7,72 MB e −0,64 MB).
3. Atualizar as referências: `README.md:43,47`, `docs/design/README.md`, `plan/contracts/C06.2.md:19`, e os `.md` de evidência que citam PNG (`C06-real-comparison.md`, `C09.1.md`, `C11.2.md`, `C18.2.md`, `PROJECT_STATE.md:273`). Adicionar `*.webp binary` ao `.gitattributes`.

Economia estimada: **12,84 MB** com tudo sem perdas; até **17,54 MB** se os mockups de design forem em q90.
Prós: ganho relevante e as imagens continuam visíveis no GitHub (que mostra WebP).
Contras: muda nomes de arquivos e links; precisa conferir visualmente; GitHub em algumas visualizações pode tratar WebP diferente de PNG (conferir no README depois).

Combinação recomendada: (a) + (b) sem perdas, cerca de **61,3 MB** a menos na árvore, deixando `docs/` com cerca de 15,5 MB.

### Opção (c) — Opcional: reescrever o histórico

`git filter-repo` para remover do histórico os blobs de logcat (e os PNG antigos, se (b) for aplicada), seguido de force-push em todas as branches e tags.

**Precisa de um "sim" separado e explícito do Rafael e só depois de (a) e/ou (b) entrarem.** Reescreve o histórico de um repositório público, muda todos os SHAs, invalida clones e forks, e as refs `refs/pull/*` do GitHub continuam guardando os blobs antigos. Ganho: o pack pode cair de cerca de 24 MB para poucos MB.

## 5. Impacto em referências e links

- (a): nenhum link quebra se o índice for criado e `C21.2.md` ganhar uma linha apontando para ele. `check_plan.py` continua passando porque os `.md` de evidência ficam.
- (b): todo link `.png` → `.webp` dos arquivos listados acima precisa ser trocado; conferir com `git grep`.
- (c): links permanentes para commits antigos no GitHub podem deixar de funcionar.

## 6. Critérios de aceite

1. (a) Nenhum `logcat-*.txt` rastreado em `docs/evidence/`; `.gitignore` impede novos.
2. (a) O pacote da evidência bruta existe no destino aprovado pelo Rafael, e o `INDEX.md` registra nome, tamanho, quantidade de arquivos e SHA-256 que confere.
3. (a) Todos os `.md` de `docs/evidence/` e os arquivos apontados por `plan/tasks.json` continuam presentes.
4. (b) Cada PNG convertido tem um `.webp` correspondente e nenhum link `.png` quebrado nos documentos.
5. `docs/` fica com no máximo cerca de 28,5 MB só com (a), ou cerca de 15,5 MB com (a) + (b) sem perdas (medir com `git ls-tree -r -l HEAD docs`).
6. Nenhuma reescrita de histórico nem force-push sem o "sim" separado do Rafael.
7. O PR de implementação é revisado por outra pessoa e não é mesclado sem o ok do Rafael.

## 7. Plano de testes

1. `git ls-tree -r -l HEAD docs` antes e depois; comparar totais por pasta e extensão.
2. `git ls-files docs/evidence | grep -c 'logcat-.*\.txt$'` deve dar 0 depois de (a).
3. Criar um arquivo de teste `docs/evidence/artifacts/x/logcat-teste.txt` e conferir com `git check-ignore -v` que ele é ignorado; apagar o arquivo de teste.
4. `python3 scripts/check_plan.py` deve passar.
5. `sha256sum -c` no pacote de evidência contra o valor do `INDEX.md`.
6. `git grep -n -E 'docs/(design|screens|evidence)/[^ )]*\.png'` depois de (b) não deve achar links para PNG removidos.
7. Conferência visual lado a lado dos WebP (principalmente os 7 mockups de design).
8. Abrir o README no GitHub e conferir que as 6 telas aparecem.
9. `git count-objects -vH` para registrar o tamanho do `.git` (só muda com a opção c).

Testes: NOT_RUN (este PR só contém a spec)
