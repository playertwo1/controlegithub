import com.diffplug.spotless.LineEnding

plugins {
    id("com.android.application") version "9.1.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
    id("org.jetbrains.kotlin.jvm") version "2.2.10" apply false
    id("io.gitlab.arturbosch.detekt") version "1.23.8" apply false
    id("com.diffplug.spotless") version "8.12.0"
}

spotless {
    encoding("UTF-8")
    lineEndings = LineEnding.UNIX

    kotlinGradle {
        target("*.gradle.kts", "merge-core/build.gradle.kts", "worker/build.gradle.kts")
        ktlint().setEditorConfigPath(rootProject.file(".editorconfig"))
        trimTrailingWhitespace()
        endWithNewline()
    }

    format("misc") {
        target(
            "*.md",
            ".editorconfig",
            ".gitattributes",
            ".gitignore",
            ".gitleaks.toml",
            ".pre-commit-config.yaml",
            ".github/**/*.yml",
            "gradle.properties",
            "app/proguard-rules.pro",
            "scripts/**/*.py",
        )
        targetExclude(
            "docs/evidence/artifacts/C22.1/**",
            "**/*.bat",
            "**/build/**",
            ".gradle/**",
        )
        trimTrailingWhitespace()
        endWithNewline()
    }
}
