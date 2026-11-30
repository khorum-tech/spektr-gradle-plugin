plugins {
	kotlin("jvm") version "2.3.0"
	id("dev.detekt") version "2.0.0-alpha.2"
	id("org.jetbrains.kotlinx.kover") version "0.7.6"
	id("org.sonarqube") version "7.0.0.6105"
	`kotlin-dsl`
	id("com.gradle.plugin-publish") version "2.2.1"
	signing
}

group = "org.khorum.oss.plugins.open.spektr"
version = file("VERSION").readText().trim()


buildscript {
	repositories {
		mavenCentral()
	}
	dependencies {
		classpath(kotlin("gradle-plugin", version = "2.0.20"))
	}
}

repositories {
	mavenCentral()
}

dependencies {
	implementation("io.github.microutils:kotlin-logging:4.0.0-beta-2")

	implementation("com.gradleup.shadow:shadow-gradle-plugin:9.3.1")

	testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
	testImplementation("io.mockk:mockk:1.13.8") // For mocking in Kotlin
	testImplementation(gradleTestKit())
}

// Disable Kover instrumentation globally to avoid race condition
// with kover-agent.args file during parallel builds (Kover 0.7.x bug)
extensions.configure<kotlinx.kover.gradle.plugin.dsl.KoverProjectExtension> {
	disable()
}

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

gradlePlugin {
	website = "https://github.com/khorum-tech/spektr-gradle-plugin"
	vcsUrl = "https://github.com/khorum-tech/spektr-gradle-plugin.git"

	plugins {
		create("spektrPlugin") {
			id = "org.khorum.oss.plugins.open.spektr"
			implementationClass = "org.khorum.oss.plugins.open.spektr.SpektrPlugin"
			displayName = "Spektr Plugin"
			description = "Configures Spektr endpoint modules in Gradle projects."
			tags = listOf("spektr", "mock-server", "testing", "kotlin")
		}
	}
}

// Releases go to the Gradle Plugin Portal (`publishPlugins`), which reads the
// gradle.publish.key / gradle.publish.secret properties or the GRADLE_PUBLISH_KEY /
// GRADLE_PUBLISH_SECRET environment variables. Signing is optional on the Portal; artifacts
// are signed only when a key is supplied (CI passes ORG_GRADLE_PROJECT_signingInMemoryKey).
signing {
	val signingKey = providers.gradleProperty("signingInMemoryKey").orNull
	val signingPassword = providers.gradleProperty("signingInMemoryKeyPassword").orNull

	isRequired = false

	if (!signingKey.isNullOrBlank()) {
		useInMemoryPgpKeys(signingKey, signingPassword ?: "")
	}
}

tasks.withType<Sign>().configureEach {
	onlyIf { !providers.gradleProperty("signingInMemoryKey").orNull.isNullOrBlank() }
}

publishing {
	publications.withType<MavenPublication>().configureEach {
		pom {
			name.set("Spektr Plugin")
			description.set("Configures Spektr endpoint modules in Gradle projects.")
			url.set("https://github.com/khorum-tech/spektr-gradle-plugin")
			licenses {
				license {
					name.set("MIT License")
					url.set("https://opensource.org/license/mit")
				}
			}
			developers {
				developer {
					id.set("khorum-oss")
					name.set("Khorum OSS Team")
					email.set("khorum.oss@gmail.com")
					organization.set("Khorum OSS")
				}
			}
			scm {
				url.set("https://github.com/khorum-tech/spektr-gradle-plugin")
				connection.set("scm:git:https://github.com/khorum-tech/spektr-gradle-plugin.git")
				developerConnection.set("scm:git:ssh://git@github.com/khorum-tech/spektr-gradle-plugin.git")
			}
		}
	}
}

detekt {
	buildUponDefaultConfig = true
	allRules = false
	config.setFrom(files("$rootDir/detekt.yml"))
	source.setFrom("src/main/kotlin")
	parallel = true
}

sonar {
	properties {
		property("sonar.projectKey", "khorum-oss_spektr-gradle-plugin")
		property("sonar.organization", "khorum-oss")
		property("sonar.host.url", "https://sonarcloud.io")
		property("sonar.coverage.jacoco.xmlReportPaths",
			"${layout.buildDirectory.get()}/reports/kover/report.xml")
	}
}
