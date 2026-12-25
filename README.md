<p align="center">
  <img src="docs/images/readme-banner.svg" alt="ControleGitHub — seu GitHub no Android, com controle de repositórios, issues e pull requests" width="100%">
</p>

<p align="center">
  <a href="https://github.com/playertwo1/controlegithub/releases/latest"><img src="https://img.shields.io/github/v/release/playertwo1/controlegithub?label=vers%C3%A3o" alt="Última versão publicada"></a>
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?logo=android&logoColor=white" alt="Android 8.0 ou superior"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/licen%C3%A7a-MIT-blue.svg" alt="Licença MIT"></a>
</p>

O **ControleGitHub** é um cliente Android nativo para acompanhar seus repositórios, issues, pull requests, notificações e GitHub Actions em um só lugar. A interface em português é feita com Kotlin e Jetpack Compose; o aplicativo conversa diretamente com a API do GitHub, sem servidor intermediário próprio.

[Baixar a versão 2.14.0](https://github.com/playertwo1/controlegithub/releases/tag/v2.14.0) · [Manual do usuário](docs/MANUAL_DO_USUARIO.md) · [Política de privacidade](PRIVACY.md)

## Conteúdo

- [Funcionalidades](#funcionalidades)
- [Capturas de tela](#capturas-de-tela)
- [Privacidade e armazenamento](#privacidade-e-armazenamento)
- [Instalar o aplicativo](#instalar-o-aplicativo)
- [Compilar e desenvolver](#compilar-e-desenvolver)
- [Estrutura do projeto](#estrutura-do-projeto)
- [Documentação](#documentação)
- [Licença](#licença)

## Funcionalidades

- **Painel e resumo diário:** acompanhe repositórios, issues e notificações; copie o resumo de atividade em Markdown.
- **Repositórios:** organize seus repositórios em 1, 2 ou 3 por linha, filtre e ordene por saúde, veja resumo de PRs abertos (verdes para merge e que precisam de atenção), busque seus repositórios e explore repositórios públicos; veja destaques do dia, da semana ou do mês, consulte detalhes, código, releases, estrelas e Watch.
- **Issues e pull requests:** abre direto na aba **Pull requests** com lista cronológica e idade do PR; filtre e pagine itens, crie e edite issues com seletores pesquisáveis de labels e responsáveis, comente com edição, exclusão e reações com emoji, revise PRs com veredito de CI no topo, botão **Abrir no navegador** e inspeção de arquivos alterados.
- **Kanban pessoal:** organize issues em quatro colunas locais, com filtros ativos de busca, label e autor visíveis, sem alterar os dados do repositório no GitHub.
- **Notificações e GitHub Actions:** acompanhe avisos com resumo de filtros ativos e limpeza em um toque, execuções de workflows com cabeçalho rolável, reexecução/cancelamento, jobs e logs.
- **Markdown e código:** leia Markdown, tabelas e HTML comum em READMEs; toque em imagens para abrir a prévia dentro do app. Edite com prévia e rascunhos locais; navegue por pastas e arquivos de texto.
- **Trabalho offline:** consulte dados em cache quando disponíveis; ações que escrevem no GitHub exigem conexão.
- **Atalhos no launcher:** abra diretamente Resumo Diário, Repositórios, Demandas ou Avisos.

## Capturas de tela

As imagens abaixo mostram a interface em **modo de demonstração com dados fictícios**. Os números e itens visíveis não representam uma conta GitHub real.

| Entrada | Painel de demonstração | Repositórios |
|---|---|---|
| ![Tela de entrada do ControleGitHub](docs/screens/01-welcome.webp) | ![Painel com dados fictícios de demonstração](docs/screens/02-dashboard.webp) | ![Lista de repositórios em demonstração](docs/screens/03-repositories.webp) |

| Detalhe | Issues e pull requests | Notificações |
|---|---|---|
| ![Detalhe de repositório em demonstração](docs/screens/04-detail.webp) | ![Tela de trabalho e demandas em demonstração](docs/screens/05-work.webp) | ![Notificações em demonstração](docs/screens/06-notifications.webp) |

## Privacidade e armazenamento

- O login usa **OAuth Device Flow** do GitHub; o app não recebe sua senha.
- Requisições são feitas diretamente para `api.github.com`; não há backend próprio, telemetria ou analytics.
- Credenciais são protegidas com `AndroidKeyStore` e criptografia AES-256-GCM.
- O backup do Android fica desativado para os dados do app. Ao sair da conta, credenciais, cache e dados locais associados são apagados.
- O modo offline usa cache local isolado por conta. Dados em cache podem ficar desatualizados; operações de escrita precisam de internet.

Consulte a [Política de Privacidade](PRIVACY.md) para os detalhes sobre dados e armazenamento.

## Instalar o aplicativo

1. Baixe `ControleGitHub-v2.14.0.apk` na [release v2.14.0](https://github.com/playertwo1/controlegithub/releases/tag/v2.14.0).
2. (Opcional) Baixe também `SHA256SUMS.txt` e confira o SHA-256 do APK.
3. Abra o APK no Android e confirme a instalação. Se necessário, permita a instalação para a origem usada.

Requer **Android 8.0 (API 26) ou superior**. O SHA-256 da versão 2.14.0 está no `SHA256SUMS.txt` anexado à release.

Atualizações entre versões **2.x** preservam os dados locais. Para migrar diretamente de uma versão **1.x**, é necessário desinstalá-la; isso apaga os dados locais daquela instalação. Consulte [todas as releases](https://github.com/playertwo1/controlegithub/releases).

## Compilar e desenvolver

### Requisitos

- Android Studio com suporte ao Android Gradle Plugin usado pelo projeto.
- JDK 17 e Android SDK Platform 36.
- Um emulador ou dispositivo Android 8.0+ para executar o app.

Clone o projeto e abra-o no Android Studio, ou compile pelo terminal:

```bash
git clone https://github.com/playertwo1/controlegithub.git
cd controlegithub
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew lintDebug
```

No Windows PowerShell, use `.\gradlew.bat` no lugar de `./gradlew`.

O login exige um **OAuth App do GitHub** configurado. Passe seu client ID ao Gradle:

```bash
./gradlew assembleDebug -PGITHUB_OAUTH_CLIENT_ID=seu-client-id
```

Para compilar uma release assinada, configure a chave de produção local em `.secrets/signing.properties` ou pelas propriedades/variáveis Gradle descritas no [Guia de Release](docs/RELEASE.md). A chave e as credenciais não devem ser commitadas.

## Estrutura do projeto

```text
app/src/main/java/com/playertwo/controlegithub/  # app Compose, telas, clientes GitHub e armazenamento local
app/src/main/res/                                # recursos Android, incluindo o ícone adaptativo
app/src/test/                                    # testes unitários e validações da release
app/src/androidTest/                             # testes instrumentados no Android
docs/                                            # manual, políticas, evidências e notas de versão
plan/tasks.json                                  # backlog operacional do projeto
```

O fluxo de dados principal é local ao aplicativo e usa a API oficial do GitHub:

```mermaid
flowchart LR
    UI[Telas Jetpack Compose] --> APP[Lógica do app]
    APP --> API[API REST do GitHub]
    APP --> CACHE[Cache SQLite local]
    APP --> PREFS[Preferências DataStore]
    APP --> KEYSTORE[Credenciais protegidas pelo AndroidKeyStore]
    API --> APP
```

## Documentação

- [Manual do usuário](docs/MANUAL_DO_USUARIO.md)
- [Notas da versão 2.14.0](docs/RELEASE_NOTES_v2.14.0.md)
- [Notas da versão 2.13.0](docs/RELEASE_NOTES_v2.13.0.md)
- [Notas da versão 2.12.0](docs/RELEASE_NOTES_v2.12.0.md)
- [Notas da versão 2.11.0](docs/RELEASE_NOTES_v2.11.0.md)
- [Guia de release, assinatura e distribuição](docs/RELEASE.md)
- [Política de privacidade](PRIVACY.md)
- [Política de segurança](SECURITY.md)
- [Guia de operação e suporte](docs/OPERACAO_E_SUPORTE.md)
- [Roadmap](ROADMAP.md)
- [Estado do projeto e evidências](PROJECT_STATE.md)
- [Changelog](CHANGELOG.md)

## Licença

Distribuído sob a licença [MIT](LICENSE).
