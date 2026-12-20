# Notas de lançamento — ControleGitHub v2.12.0

Canal oficial: https://github.com/playertwo1/controlegithub/releases/tag/v2.12.0

## O que mudou

- **Repositórios:** cartões exibem resumo de PRs abertos, quantos estão verdes para merge e quantos precisam ser vistos (consulta GraphQL em lote de 20 repositórios; sem dados se falhar).
- **Pull requests:** a tela Issues e PRs abre direto na aba **Pull requests**, em ordem cronológica (mais novos primeiro) com a idade do PR ("Criado há X"). No detalhe do PR, veredito de CI no topo ("Tudo verde", "com falha", "em andamento") e botão **Abrir no navegador**.
- **Issues e comentários:** seletores pesquisáveis de labels e responsáveis ao criar/editar issues (#56); edição, exclusão e barra de reações com emoji em comentários de issues e PRs (#67).
- **Kanban e notificações:** filtros ativos (busca, label e autor) visíveis no Kanban (#63); resumo de filtros ativos, limpeza em um toque e dica de paginação nas notificações (#68).
- **GitHub Actions e tema:** cabeçalho de execução rola junto com os jobs, estado salvo do diálogo e estilo do botão de confirmação de cancelamento (#62); persistência do estado de instalação de releases e tokens `primaryContainer` azuis (#66).

## Artefato

- **Arquivo:** ControleGitHub-v2.12.0.apk (2.346.530 bytes)
- **Pacote:** com.playertwo.controlegithub
- **Versão:** 2.12.0 (versionCode = 117)
- **Requisitos:** Android 8.0 (API 26) ou superior
- **SHA-256:** 7F0EE1D66FE630B078EAF7F64AEF225E3E7E9BE8B77E23F5CF1C0DCC1ECDD9DD
- **Certificado de assinatura:** c622fc491da08aee1b9e196db0cc7ba92784eefc02c047c387049042ad0aa2ec (APK Signature Scheme v2), o mesmo da v2.11.0, então instala como atualização.

## Validação

- Gates locais: `clean assembleRelease --no-configuration-cache` (**PASS**), `apksigner verify` (**PASS**), `testDebugUnitTest`, `lintDebug`, `spotlessCheck`, `detekt` (ver relatório da release).
- Não testado em hardware: `NOT_RUN`.
