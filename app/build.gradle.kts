import com.diffplug.spotless.LineEnding
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.gitlab.arturbosch.detekt")
    id("com.diffplug.spotless")
}
val githubOAuthClientId = providers.gradleProperty("GITHUB_OAUTH_CLIENT_ID").orElse("").get()
val localSigningPropertiesFile = rootProject.file(".secrets/signing.properties")
val localSigningProperties =
    Properties().apply {
        if (localSigningPropertiesFile.isFile) {
            localSigningPropertiesFile.inputStream().use { inputStream -> load(inputStream) }
        }
    }

fun signingValue(name: String): String? =
    providers
        .gradleProperty(name)
        .orElse(providers.environmentVariable(name))
        .orNull
        ?: localSigningProperties.getProperty(name)

val releaseStoreFilePath = signingValue("RELEASE_STORE_FILE")?.takeIf { it.isNotBlank() }
val releaseStoreFile = releaseStoreFilePath?.let { rootProject.file(it) }
val releaseStorePassword = signingValue("RELEASE_STORE_PASSWORD")
val releaseKeyAlias = signingValue("RELEASE_KEY_ALIAS")
val releaseKeyPassword = signingValue("RELEASE_KEY_PASSWORD")
val hasProductionReleaseSigning =
    releaseStoreFile?.exists() == true &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()

gradle.taskGraph.whenReady {
    if (allTasks.any { it.name.contains("Release", ignoreCase = true) } && !hasProductionReleaseSigning) {
        throw org.gradle.api.GradleException(
            "Release exige RELEASE_STORE_FILE, RELEASE_STORE_PASSWORD, RELEASE_KEY_ALIAS e RELEASE_KEY_PASSWORD válidos.",
        )
    }
}

android {
    namespace = "com.playertwo.controlegithub"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.playertwo.controlegithub"
        minSdk = 26
        targetSdk = 36
        versionCode = 124
        versionName = "2.15.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GITHUB_OAUTH_CLIENT_ID", "\"$githubOAuthClientId\"")
    }
    signingConfigs {
        create("release") {
            if (hasProductionReleaseSigning) {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            } else {
                val debugConfig = getByName("debug")
                storeFile = debugConfig.storeFile
                storePassword = debugConfig.storePassword
                keyAlias = debugConfig.keyAlias
                keyPassword = debugConfig.keyPassword
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

android.sourceSets
    .getByName("test")
    .resources.directories
    .add(rootProject.file("test-fixtures/c35.1").path)

dependencies {
    implementation(project(":merge-core"))
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("org.commonmark:commonmark:0.30.1")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.30.1")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    testImplementation("junit:junit:4.13.2")
    // org.json do android.jar é stub na JVM; testes de parsing usam a implementação real
    testImplementation("org.json:json:20240303")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    baseline = rootProject.file("config/detekt/baseline.xml")
    parallel = true
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        allWarningsAsErrors.set(true)
        if (name.contains("AndroidTest")) {
            // Existing instrumented tests use Compose junit4.createComposeRule (deprecated in BOM 2026.06.01 in favor of v2).
            freeCompilerArgs.add("-Xwarning-level=DEPRECATION:disabled")
        }
    }
}

tasks.withType<Test> {
    jvmArgs("--add-opens=java.base/java.net=ALL-UNNAMED")
}

spotless {
    encoding("UTF-8")
    lineEndings = LineEnding.UNIX

    kotlin {
        target("src/**/*.kt")
        ktlint().setEditorConfigPath(rootProject.file(".editorconfig"))
        trimTrailingWhitespace()
        endWithNewline()
    }

    kotlinGradle {
        target("*.gradle.kts")
        ktlint().setEditorConfigPath(rootProject.file(".editorconfig"))
        trimTrailingWhitespace()
        endWithNewline()
    }
}
