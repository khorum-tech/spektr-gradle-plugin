# Spektr Gradle Plugin

A Gradle plugin for building and versioning [Spektr](https://github.com/khorum-oss/spektr) endpoint JARs. It wraps the Shadow plugin to produce fat JARs with DSL classes excluded, and provides automatic version bumping and caching for Docker-based workflows.


## Requirements

- Gradle 9.0+ (the bundled [Shadow](https://github.com/GradleUp/shadow) 9.3.1 needs it)
- Java 21+

## Features

- **Shadow JAR packaging** - Produces a fat JAR with all dependencies, excluding Spektr DSL classes (which are provided by the server at runtime)
- **Automatic version management** - Reads the version from a file and auto-increments the patch version when JAR contents change
- **Docker JAR caching** - Copies versioned JARs to a configurable directory (e.g. `docker/jars`) and skips unchanged builds by comparing SHA-256 hashes with the JAR already there
- **Service file merging** - Merges `META-INF/services` files so `EndpointModule` implementations are discovered correctly

## Installation

Add the Khorum OSS repository to your `settings.gradle.kts`:

```kotlin
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        maven {
            url = uri("https://open-reliquary.nyc3.cdn.digitaloceanspaces.com")
        }
    }
}
```

Apply the plugin in your module's `build.gradle.kts`:

```kotlin
plugins {
    id("org.khorum.oss.plugins.open.spektr") version "<latest>"
}
```

The Spektr DSL dependency should be added as `compileOnly` since the server provides it at runtime:

```kotlin
dependencies {
    compileOnly("org.khorum.oss:spektr-dsl:<version>")
}
```

## Configuration

The plugin adds a `spektr` extension with an `apiProvider` block for configuring how the endpoint JAR is built and versioned:

```kotlin
spektr {
    apiProvider {
        jarBaseName = "my-endpoints"    // Base name for the output JAR (required)
        versionFile = "version.txt"     // File containing the current version (default: "version.txt")
        dockerJarsDir = "docker/jars"   // Output directory for cached JARs (default: "docker/jars")
    }
}
```

Create a version file (default `version.txt`) in your module directory containing a semver string:

```
1.0.0
```

> **Note:** `dockerJarsDir` is resolved relative to the **root project** directory, not the subproject. This allows multiple modules in a multi-module build to output JARs to the same shared directory.

## Tasks

| Task | Description |
|------|-------------|
| `shadowJar` | Builds the fat JAR with Spektr DSL classes excluded. Configured by the plugin, provided by [Shadow](https://github.com/GradleUp/shadow). |
| `cacheAndVersionJar` | Copies the JAR to the Docker jars directory, bumping the patch version if contents changed. Registered by this plugin. |

### Usage

```shell
# Build the fat JAR
./gradlew shadowJar

# Build, version, and cache the JAR for Docker
./gradlew cacheAndVersionJar
```

## How Versioning Works

The `cacheAndVersionJar` task compares the SHA-256 hash of the built JAR with the JAR it last put
in the output directory:

1. **No JAR yet** - Copies the built JAR to the output directory under the current version.
2. **Contents changed** - Increments the patch version in the version file, copies the new JAR and
   then removes the old one.
3. **No changes** - Skips the copy.
4. **The copy in the output directory was changed or damaged** - Copies the build output back
   under the same version, without a version bump.

Each module records the JAR it owns in `<jarBaseName>.spektr-state` in the output directory, so
modules that share a directory only ever touch their own JAR, even when one `jarBaseName` starts
with another (`claims` and `claims-life`). Two modules with the same `jarBaseName` in one directory
fail the build with a message naming the module that owns it. Directories written by plugin 1.1.x
(a `<jarBaseName>.sha256` file) are taken over on the first run.

The version file must hold `MAJOR.MINOR.PATCH`, optionally with a suffix such as `-SNAPSHOT`,
which is kept when the version is bumped (`1.2.3-SNAPSHOT` becomes `1.2.4-SNAPSHOT`). The version
is checked before anything is changed. The new JAR is written and checked first, and the old JAR
and the old version file stay in place until the update has succeeded, so a failed run leaves the
last working JAR behind.

## Publishing

Releases go to the [Gradle Plugin Portal](https://plugins.gradle.org) with the
`com.gradle.plugin-publish` plugin.

**Cut a release:** `VERSION` on `main` holds the next version. Run Actions → **Create Release**
→ Run workflow. It tags `main` as `v` + `VERSION` (a trailing `-SNAPSHOT` is dropped), creates the
GitHub release and starts `release.yml` on that tag. Publishing a release from the GitHub Releases
page, with a tag matching `VERSION` on `main`, starts it too.

`release.yml` checks the tag matches `VERSION` and is on `main`, runs the build, tests and detekt,
publishes to the Plugin Portal, creates the GitHub release, and bumps `VERSION` on `main` to the
next patch. The release fails if the Plugin Portal keys are missing, and the GitHub release and the
version bump only run after the Portal took the release.

Publishing runs in the `gradle-plugin-portal` GitHub environment, so its protection rules decide
who can release. Allow `v*` tags (for `release.yml`) and `main` (for a manual `validate`) in its
deployment rules.

The workflows call the shared reusable workflows in
[khorum-tech/public-cicd](https://github.com/khorum-tech/public-cicd), pinned to a reviewed commit.
Each job gets only the secrets it needs.

**Test the setup by hand:** Actions → **Publish** → Run workflow.

- `dry-run` builds the plugin jar, sources, javadoc, POM and plugin marker into a throwaway local
  repo and attaches them to the run (signed when `GPG_SIGNING_KEY` is set). Needs no account.
- `validate` runs `publishPlugins --validate-only` in the `gradle-plugin-portal` environment, which
  checks the keys and plugin metadata without publishing.

Secrets (repo or `khorum-tech` org level): `GRADLE_PUBLISH_KEY` and `GRADLE_PUBLISH_SECRET`
(a Plugin Portal API key); optionally `GPG_SIGNING_KEY` and `GPG_SIGNING_PASSWORD`. A release
also uses `VERSION_BOT_PRIVATE_KEY` to show the new version on khorum.org, and the pull request
checks use `CODECOV_TOKEN` and `SONAR_TOKEN`.

## License

MIT
