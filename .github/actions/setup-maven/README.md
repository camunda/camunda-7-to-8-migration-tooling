# Setup Maven Action

## Intro

A Maven setup wrapper that configures a specific Maven and Java version, GitHub Cache, and
Camunda-Nexus cache. It reuses Maven on the runner when its version matches `maven-version`.
If it does not, the action skips the Maven Central availability check when the requested version
is already in the runner's tool cache; the installer still activates that cached version. On a
cache miss, it verifies that the requested Maven Central distribution is available before
installing it. A matching PATH version skips both the availability check and installer.

See [setup-java](https://github.com/actions/setup-java) for possible distribution keywords or how to define java versions.

## Usage

### Inputs

| Input | Description | Required | Default |
|-------|-------------|----------|---------|
| java-version | Allows setting a version version to overwrite the default | false | 21      |
| distribution | Allows changing the java distribution | false | temurin |
| maven-version | Allows overwriting the maven version installed by default | false | 3.9.16  |
| secrets | JSON wrapped secrets for easier secret passing | true |         |
| cache | `maven` restores the dependency cache (Maven repository and npm cache); an empty string skips it | false | maven |
| cache-save | Whether the job may save the dependency cache. Set `false` for jobs that resolve only part of the dependencies | false | true |
| gradle-cache | Also cache the Gradle wrapper distribution and module cache used by the Gradle Tooling API tests | false | false |

### Dependency cache

The cache is an explicit `actions/cache` entry keyed on `**/pom.xml` and `**/package-lock.json`,
with a `restore-keys` prefix fallback: when a pom changes, the job restores the most recent earlier
cache and downloads only the difference. Only runs that are not `pull_request` events (the nightly
schedule and `workflow_dispatch`) save the cache, so runs on the default branch seed what pull
requests restore, and pull requests neither write nor evict it. The `maven-cache-hit` output is
`true` only for an exact key match; a restore through `restore-keys` reports `false`. Each cache segment download is
limited to 3 minutes (`SEGMENT_DOWNLOAD_TIMEOUT_MINS`, default 10), so a degraded cache backend makes a
segment give up and the job continues with a cold build. The limit applies per segment; it does not bound
the whole restore or the extraction.

## Example of using the action

```yaml
steps:
- uses: actions/checkout@v3
- name: Setup Maven
    uses: ./.github/actions/setup-maven
    with:
        secrets: ${{ toJSON(secrets) }}
        java-version: 21
        distribution: zulu
```
