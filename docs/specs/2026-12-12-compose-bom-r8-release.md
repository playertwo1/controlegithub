# Spec: atualizar o Compose BOM e ativar o R8 na release

**Repositório:** `playertwo1/controlegithub`  
**Prioridade:** M (melhoria de manutenção e tamanho do APK)  
**Estado:** READY (só especificação; a implementação fica para outro agente)  
**Origem:** auditoria do Revisor de PR em 12/12/2026, achado 3 (controlegithub). Aprovado pelo Rafael com as palavras exatas: «Sim, abrir PR com spec no controlegithub para atualizar o Compose BOM e ativar o R8 na release».  
**Conferido no `main` em `ebe3ea879ed653b4f7fc8c097e1c41e52cea7bbe`.**  
**Este PR não contém implementação.** Abre apenas este documento para outro agente executar o trabalho.

## Contexto e evidência

Todas as linhas abaixo foram conferidas no `main` `ebe3ea87`.

### Versões atuais

- `app/build.gradle.kts:81` — `implementation(platform("androidx.compose:compose-bom:2024.12.01"))`.
- `app/build.gradle.kts:94` — `androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))`. A mesma versão aparece duas vezes; as duas precisam mudar juntas.
- `app/build.gradle.kts:82-85` — `activity-compose:1.10.1`, `material3`, `material-icons-extended` e `ui-tooling-preview` (as três últimas sem versão, controladas pelo BOM).
- `app/build.gradle.kts:86-89` — `commonmark:0.30.1`, `commonmark-ext-gfm-tables:0.30.1`, `datastore-preferences:1.2.1`, `work-runtime-ktx:2.12.0`.
- `build.gradle.kts:2` — Android Gradle Plugin (AGP) `9.1.1`.
- `build.gradle.kts:3` — plugin `org.jetbrains.kotlin.plugin.compose` versão `2.2.10`. Não há plugin `kotlin-android` declarado; com AGP 9 o suporte a Kotlin é embutido.
- `app/build.gradle.kts:5` — o módulo aplica `org.jetbrains.kotlin.plugin.compose`.
- `app/build.gradle.kts:39` — `compileSdk = 36`; linha 43 `targetSdk = 36`; linha 42 `minSdk = 26`.
- `app/build.gradle.kts:44-45` — `versionCode = 114`, `versionName = "2.9.0"`.
- `app/build.gradle.kts:75-78` — `sourceCompatibility`/`targetCompatibility` Java 17.
- `gradle/wrapper/gradle-wrapper.properties:3` — Gradle `9.3.1`.
- Não existe `gradle/libs.versions.toml`; as versões ficam direto nos arquivos `.gradle.kts`.

### Release sem R8

- `app/build.gradle.kts:65-70` — o `buildTypes.release` tem só `isMinifyEnabled = false` (linha 67) e `signingConfig` (linha 68). Não há `isShrinkResources` nem `proguardFiles`.
- Não existe `app/proguard-rules.pro` nem nenhum arquivo `.pro` no repositório.
- `app/build.gradle.kts:29-35` — qualquer tarefa de release falha se `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` e `RELEASE_KEY_PASSWORD` não estiverem disponíveis. Isso vale também para `assembleRelease`.
- O APK `ControleGitHub-v2.9.0.apk` publicado na release v2.9.0 tem 12.866.779 bytes (cerca de 12,3 MiB).
- `docs/RELEASE.md:97` — o comando de release documentado é `.\gradlew.bat clean assembleRelease --no-configuration-cache --console=plain`; a linha 107 usa `apksigner verify` para conferir a assinatura.

### CI

- `.github/workflows/android.yml:24` — o CI roda `./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain`. **Não compila a variante release nem roda o R8**, então hoje o CI não detectaria uma quebra causada pelo R8.
- `.github/workflows/android.yml:16` — Java 17 (Temurin); linha 21 instala `platforms;android-36` e `build-tools;36.0.0`.
- `.github/workflows/android.yml:3-4` — dispara em `push` e `pull_request` sem filtro.
- As execuções do "Android checks" no controlegithub em 12/12/2026 terminaram com sucesso (por exemplo, 48990817943 às 12:20, horário de Brasília). Mesmo assim, o bloqueio de faturamento do GitHub Actions na conta desde 06/12 pode voltar a impedir execuções; nesse caso, a validação precisa ser feita localmente.
- O PR #9 (aberto) altera `.github/workflows/android.yml` para compilar também `assembleDebugAndroidTest`. Qualquer mudança de CI proposta aqui precisa ser conciliada com ele.

### Bibliotecas e reflexão (importante para o R8)

- Não há Gson, Moshi, Retrofit, kotlinx.serialization, Hilt/Dagger nem Room. O JSON é lido com `org.json` (por exemplo, `GitHubRepositories.kt:3-4`), e a rede usa `java.net.HttpURLConnection`.
- `GitHubHttpClient.kt:270-279` — `setRequestMethod` usa reflexão: `HttpURLConnection::class.java.getDeclaredField("method")` (linha 275), dentro de `runCatching`. É o único uso de reflexão encontrado em `app/src/main`. Ele serve para enviar `PATCH` (`GitHubHttpClient.kt:112`), que o `HttpURLConnection` recusa diretamente. Como o campo pertence à plataforma Android, o R8 não o renomeia; o risco é baixo, mas deve ser testado.
- `KanbanStore.kt:67` — `KanbanColumn.valueOf(rawCol)`, com `catch` para `IllegalArgumentException`. O `valueOf` é chamado diretamente pelo código, então o R8 enxerga o uso; risco baixo.
- `BackgroundSync.kt:134` — `BackgroundSyncJobService : JobService()`, declarado no manifest (`AndroidManifest.xml:19`). Componentes declarados no manifest são mantidos pelo R8.
- `GitHubReleaseDownloadWorker.kt:18` — `CoroutineWorker` do WorkManager. O WorkManager cria workers por reflexão, mas `work-runtime:2.12.0` traz regras próprias (`-keepnames class * extends androidx.work.ListenableWorker` e os construtores).
- `AppTheme.kt:26` e `RecentRepositories.kt:131-132` — DataStore Preferences, que também traz regras próprias para o protobuf (`-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite`).
- `SecureSessionStore.kt:19-20` — AndroidKeyStore e `Cipher`, APIs da plataforma, sem reflexão.
- As bibliotecas do Compose trazem as próprias regras de consumo (por exemplo, `ui-android` mantém `ModifierNodeElement` e membros de acessibilidade).
- `material-icons-extended`: o app usa só 13 ícones diferentes (`Icons.*`), mas sem R8 a biblioteca entra quase inteira no APK. É a principal fonte de redução esperada com o R8.

## Achado importante: o BOM 2026.12.00 exige compileSdk 37.1

O BOM mais novo no repositório Maven do Google é `2026.12.00` (conferido em `androidx/compose/compose-bom/maven-metadata.xml`). Porém, os metadados dos AAR (`META-INF/com/android/build/gradle/aar-metadata.properties`) mostram que ele **não compila com o `compileSdk = 36` atual**:

| BOM | Compose UI / foundation | Material3 | compileSdk mínimo exigido | AGP mínimo |
| --- | --- | --- | --- | --- |
| 2024.12.01 (atual) | 1.7.6 | 1.3.1 | 34 | 1.0.0 |
| 2026.06.01 | 1.11.4 | 1.4.0 | 35 | 8.6.0 |
| 2026.08.00 | 1.12.0 | 1.4.0 | 37 | 9.1.0 |
| 2026.09.00 | 1.12.1 | 1.4.0 | 37 | 9.1.0 |
| 2026.11.01 | 1.13.0 | 1.5.0 | 37.1 | 9.1.0 |
| 2026.12.00 (mais novo) | 1.13.1 | 1.5.0 | 37.1 (UI/foundation); 37 (Material3) | 9.1.0 |

Consequências:

- Subir direto para `2026.12.00` obriga a mudar `compileSdk` de 36 para 37 (com minor 1), instalar `platforms;android-37.x` no CI (`.github/workflows/android.yml:21`) e nas máquinas locais, e provavelmente usar build-tools compatíveis. Isso amplia o escopo e mexe em `.github/workflows`, que o `gh` da conta não consegue enviar (sem escopo `workflow`).
- `2026.06.01` é o BOM estável mais novo compatível com `compileSdk = 36` e AGP 9.1.1. Ele leva o Compose de 1.7.6 para 1.11.4 e o Material3 de 1.3.1 para 1.4.0.
- O AGP 9.1.1 atende ao mínimo 9.1.0 pedido pelas versões novas.
- Compatibilidade do plugin do compilador Compose (Kotlin 2.2.10) com Compose 1.11.4 ou 1.13.1: **não verificada**. Confirmar na compilação.

## Objetivo

1. Atualizar o Compose BOM para a versão estável mais nova possível sem ampliar o escopo, e deixar claro o caminho para chegar ao `2026.12.00`.
2. Ativar o R8 (redução de código) e a redução de recursos na variante release, com as regras necessárias, sem mudar o comportamento do app.

## Escopo

- `app/build.gradle.kts`: versão do BOM nas linhas 81 e 94; bloco `release` nas linhas 65-70.
- Novo arquivo `app/proguard-rules.pro`, se forem necessárias regras próprias (pode ficar só com comentários se as regras das bibliotecas bastarem).
- Opcional: `.github/workflows/android.yml` para compilar também a release (depende de aprovação separada e de quem tenha permissão de workflow).
- Atualizar `CHANGELOG.md` e `PROJECT_STATE.md` com o resultado, conforme `AGENTS.md:13`.

## Fora de escopo

- Subir `compileSdk`/`targetSdk`, AGP, Gradle ou Kotlin sem decisão do Rafael (ver etapa 2).
- Atualizar `activity-compose`, `datastore`, `work-runtime-ktx` ou `commonmark`.
- Trocar `material-icons-extended` por ícones próprios, migrar APIs depreciadas que continuem funcionando, ou redesenhar telas.
- Mudar assinatura, `versionCode`/`versionName` ou publicar release.
- O peso de `docs/` (outra spec, aprovada separadamente).

## Mudanças propostas

### Etapa 1 — Compose BOM (recomendada agora)

1. Em `app/build.gradle.kts:81` e `:94`, trocar `compose-bom:2024.12.01` por `compose-bom:2026.06.01` (último compatível com `compileSdk = 36`).
2. Compilar e corrigir erros e avisos de API. Pontos a observar:
   - `material-icons-extended` está congelado em 1.7.8 nos BOMs novos; os imports `androidx.compose.material.icons.*` continuam válidos.
   - Depreciações do Material3 1.4 (por exemplo, sobrecargas de campos de texto e sliders). Avisos de depreciação não bloqueiam; registrar quais apareceram.
3. Rodar o plano de testes da etapa 1 antes de seguir para o R8, para separar a causa de qualquer falha.

### Etapa 2 — BOM 2026.12.00 (só com decisão do Rafael)

1. Só depois de o Rafael aprovar subir o `compileSdk` para 37.1: trocar o BOM para `2026.12.00` nas linhas 81 e 94, ajustar `compileSdk` em `app/build.gradle.kts:39` e o SDK instalado no CI (`.github/workflows/android.yml:21`).
2. Material3 passa de 1.4.0 para 1.5.0. Pelas notas de versão do Material3 1.5.0, há mudanças de comportamento e depreciações (sobrecargas de `Slider`/`RangeSlider`, âncora parcialmente expandida de `ModalBottomSheet`/`BottomSheetScaffold`, tamanho do `Checkbox`, comportamentos de `TopAppBarDefaults`). Revisar se o app usa algum desses componentes.
3. Se o Rafael não aprovar, a etapa 1 já entrega a atualização possível dentro do `compileSdk` atual.

### Etapa 3 — R8 na release

1. Em `app/build.gradle.kts`, no bloco `release` (linhas 65-70):

   ```kotlin
   release {
       isMinifyEnabled = true
       isShrinkResources = true
       proguardFiles(
           getDefaultProguardFile("proguard-android-optimize.txt"),
           "proguard-rules.pro",
       )
       signingConfig = signingConfigs.getByName("release")
   }
   ```

   Usar `proguard-android-optimize.txt` (e não `proguard-android.txt`), porque ele permite as otimizações do R8.
2. Criar `app/proguard-rules.pro`. Começar vazio ou só com comentários, porque WorkManager, DataStore e Compose já trazem regras. Acrescentar regras só se o teste mostrar falta de classe ou membro, por exemplo:
   - se o caminho reflexivo de `PATCH` falhar por outro motivo, investigar antes de adicionar `-keep`;
   - manter `SourceFile` e `LineNumberTable` (`-keepattributes SourceFile,LineNumberTable` e `-renamesourcefileattribute SourceFile`) para que pilhas de erro da release continuem legíveis com o `mapping.txt`.
3. Guardar `app/build/outputs/mapping/release/mapping.txt` de cada release publicada (por exemplo, anexado à release do GitHub), para conseguir ler pilhas ofuscadas. Publicar esse anexo é decisão do Rafael.
4. Opcional, recomendado: fazer o CI compilar também a release, para o R8 ser verificado a cada PR. Como a release exige a chave de assinatura (`app/build.gradle.kts:29-35`), isso pede ou os segredos de assinatura no CI, ou uma variante de teste sem assinatura. Mudança em `.github/workflows` precisa de aprovação separada do Rafael e de alguém com permissão de workflow; conciliar com o PR #9.

## Riscos

- **compileSdk:** subir para `2026.12.00` sem mudar o `compileSdk` falha na checagem de metadados dos AAR ("requires ... compileSdk version 37"). Por isso a divisão em etapas.
- **Mudanças de API e comportamento do Compose/Material3:** o salto de 1.7.6 para 1.11.4 (ou 1.13.1) pode mudar aparência ou comportamento de componentes. Os testes de UI instrumentados e a revisão visual cobrem isso.
- **R8 removendo ou renomeando algo usado por reflexão:** risco baixo pelo levantamento acima, mas o `PATCH` via reflexão (`GitHubHttpClient.kt:275`), os workers do WorkManager e o DataStore precisam ser exercitados no APK release.
- **Redução de recursos removendo recursos usados só por nome:** conferir ícones, atalhos (`res/xml/shortcuts.xml`) e temas depois do build.
- **Pilhas de erro ilegíveis** sem guardar o `mapping.txt`.
- **Tempo de build:** o R8 aumenta o tempo do `assembleRelease`.
- **Testes instrumentados:** rodam contra a variante debug por padrão, então não testam o código reduzido. O smoke test manual do APK release é obrigatório.

## Critérios de aceite

1. `app/build.gradle.kts:81` e `:94` usam a mesma versão do BOM: `2026.06.01` (etapa 1) ou `2026.12.00` se a etapa 2 for aprovada.
2. O `buildTypes.release` tem `isMinifyEnabled = true`, `isShrinkResources = true` e `proguardFiles` com `proguard-android-optimize.txt`.
3. `./gradlew assembleDebug testDebugUnitTest lintDebug` passa, sem novos erros de lint causados pela mudança.
4. `./gradlew assembleRelease` passa com a chave de produção e gera `mapping.txt`.
5. O APK release instala e funciona: login, listas, detalhe, edição que use `PATCH`, sincronização em segundo plano, download de release, sessão salva após reiniciar e tema.
6. O tamanho do APK release antes e depois é registrado; espera-se redução, principalmente por causa de `material-icons-extended`. Se o APK crescer ou algo quebrar, não seguir.
7. `compileSdk`, `targetSdk`, AGP, Gradle e Kotlin continuam iguais, a menos que a etapa 2 tenha sido aprovada.

## Plano de testes

Todos os testes abaixo estão **NOT_RUN** nesta spec. Quem implementar deve registrar comando, resultado e evidência.

1. **Linha de base (antes da mudança):** com o `main` atual, gerar o APK release (`assembleRelease` com a chave de produção) e anotar o tamanho em bytes. Referência publicada: `ControleGitHub-v2.9.0.apk` com 12.866.779 bytes.
2. **Etapa 1 (BOM):** `./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain`; registrar avisos de depreciação.
3. **Etapa 3 (R8):** `./gradlew assembleRelease lintRelease --console=plain`; conferir `app/build/outputs/mapping/release/mapping.txt` e os avisos do R8.
4. **Testes unitários:** 44 arquivos em `app/src/test`, via `testDebugUnitTest`.
5. **Testes instrumentados:** 45 arquivos em `app/src/androidTest`, via `./gradlew connectedDebugAndroidTest` com emulador (`AGENTS.md:12`). Se possível, repetir contra a release com `testBuildType = "release"` numa configuração temporária, sem enviar essa mudança.
6. **Smoke test do APK release** em aparelho ou emulador: instalar por cima da versão anterior (atualização, para checar sessão e preferências salvas), entrar com GitHub, abrir repositórios, issues, PRs, Actions e notificações, editar uma issue ou comentário (usa `PATCH`), baixar um APK de release, esperar ou disparar a sincronização em segundo plano, alternar tema, abrir atalhos do ícone e reiniciar o app. Conferir `adb logcat` sem `ClassNotFoundException`, `NoSuchFieldException` ou falhas.
7. **Assinatura:** `apksigner verify --verbose --print-certs` no APK release (`docs/RELEASE.md:107`).
8. **Comparação de tamanho:** tabela com APK release antes, depois da etapa 1 e depois do R8, em bytes e porcentagem.
9. **CI:** conferir o "Android checks" do PR de implementação. Se o GitHub Actions estiver bloqueado por faturamento, registrar CI como NOT_RUN e anexar a validação local.

## Decisões pendentes do Rafael

- Aceitar a etapa 1 (`2026.06.01`, sem mudar `compileSdk`) como entrega, ou aprovar também a etapa 2 (`2026.12.00` com `compileSdk 37.1`).
- Se o CI deve passar a compilar a release com R8 (mexe em `.github/workflows`).

Testes: NOT_RUN (este PR só contém a spec).
