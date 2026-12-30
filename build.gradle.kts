import java.util.Properties
import org.jetbrains.changelog.Changelog
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
    id("org.jetbrains.changelog") version "2.5.0"
}

group = "io.github.uniquejava"
val pluginVersion = file("gradle.properties").inputStream().use { Properties().apply { load(it) } }
    .getProperty("version")
check(!pluginVersion.isNullOrBlank() && version.toString() == pluginVersion) {
    "Set version in the project's gradle.properties. Version overrides are unsupported."
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        val localIde = providers.gradleProperty("localIde").orNull
        if (localIde != null) local(file(localIde)) else intellijIdea("2025.3.6.4")
        testFramework(TestFrameworkType.Platform)
        pluginVerifier()
        zipSigner()
    }
    testImplementation("junit:junit:4.13.2")
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // Stay within the Kotlin stdlib bundled with the oldest supported IDE (2025.3).
        apiVersion = KotlinVersion.KOTLIN_2_2
        languageVersion = KotlinVersion.KOTLIN_2_2
    }
}

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        // This version's section of CHANGELOG.md.
        changeNotes = version.map {
            val notes = changelog.getOrNull(it) ?: changelog.getUnreleased()
            changelog.renderItem(notes.withHeader(false).withEmptySections(false), Changelog.OutputType.HTML)
        }
        ideaVersion {
            sinceBuild = "253"
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        ides {
            // The oldest supported IDE and the newest release.
            create(IntelliJPlatformType.IntellijIdea, "2025.3.6.4")
            create(IntelliJPlatformType.IntellijIdea, "2026.3.2")
            // -PverifyIde="/path/to/IntelliJ IDEA.app" adds an installed one, such as an EAP.
            providers.gradleProperty("verifyIde").orNull?.let { local(file(it)) }
        }
    }
    // Without these variables `signPlugin` is skipped. See "Releasing" in CONTRIBUTING.md.
    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }
    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
    }
}

changelog {
    repositoryUrl = "https://github.com/uniquejava/Bloodwing"
    groups.empty()
}

tasks.processResources {
    from("LICENSE") { into("META-INF") }
}

// The inherited release workflow expects this filename for its signed artifact.
tasks.signPlugin {
    signedArchiveFile.set(layout.buildDirectory.file("distributions/idea-blood-${project.version}-signed.zip"))
}

tasks.runIde {
    // Open the sample package instead of the welcome screen.
    args(layout.projectDirectory.dir("test-project").asFile.path)
    // Skip the trust prompt in this sandbox IDE; `blood lsp` only starts in trusted projects.
    systemProperty("idea.trust.all.projects", "true")
}

// Re-scan on configuration cache hits. BloodLexerTest.corpus also reads files
// under directories that Gradle's fileTree excludes by default.
abstract class BloodCorpusFiles : ValueSource<List<File>, BloodCorpusFiles.Parameters> {
    interface Parameters : ValueSourceParameters {
        val root: DirectoryProperty
    }

    override fun obtain() = parameters.root.get().asFile.walk()
        .filter { it.isFile && it.extension == "blood" }.toList()
}

tasks.test {
    // Optional: point at a checkout of anomalyco/blood to lex every .blood file in it.
    val corpus = providers.environmentVariable("BLOOD_CORPUS").getOrElse("")
    environment("BLOOD_CORPUS", corpus)
    inputs.property("bloodCorpus", corpus)
    if (corpus.isNotEmpty()) {
        val corpusFiles = providers.of(BloodCorpusFiles::class) {
            parameters.root.set(file(corpus))
        }
        inputs.files(corpusFiles)
            .withPropertyName("bloodCorpusFiles")
            .withPathSensitivity(PathSensitivity.ABSOLUTE)
    }
}
