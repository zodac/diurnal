# Code Quality Config Overrides

## Overview

Mostly this project's own linting configuration: the files that override or extend the shared rules in the
[code-quality-config](../code-quality-config) submodule, rather than replacing them. They live here, in one tracked
directory named for the submodule they layer over, instead of as dotfiles at the repo root. One exception —
[crowdin.yml](../crowdin.yml) — is unrelated to that submodule and lives here anyway, for the same "no tool
dotfiles at the repo root" reason rather than because it overrides anything code-quality-config ships.

It also holds what diurnal adds to the shared gate and version updater of the submodule, which its
[guide](../code-quality-config/scripts/README.md) explains:

- `gate.conf` and `update.conf`: settings.
- `gate.d/`: the project's own steps. `java.sh` replaces the shared step of that name.
- `update.d/`: the project's own version updates.
- `flyway-postgres.sh`: which PostgreSQL versions Flyway supports. The gate fails on a newer one, and the updater reports it as blocked.

None of the tools' files is found by convention. The steps in `gate.d/` point each tool at its file: Grype with `--config`, Qodana with
`--config`, and SonarQube by having its properties read out and passed as `-D`s. `pom.xml` names Checkstyle's, in
`<checkstyle-project-suppression-file>`. CrowdIn needs `--config` on a hand-run `crowdin` CLI invocation (it isn't part of the gate). A scan or
sync run by hand must do the same.

Relative paths *inside* these files are mostly repo-root-relative, with one exception worth knowing before editing
`qodana.yaml`: its `imports:` resolves against **this directory** (hence the `../` in front of the submodule profile),
while its `exclude:` paths and per-inspection `ignore:` globs resolve against the **repo root**. A broken import fails
the scan outright rather than quietly falling back. `../crowdin.yml` hits the same class of problem (its own tool
defaults to resolving paths against the file's own directory, not the repo root) and solves it the way that tool
actually supports: an explicit `base_path: ..`, rather than a `qodana.yaml`-style split between two resolution
rules.

## Tools

### Docker

#### [Grype](https://github.com/anchore/grype)

- [.grype.yaml](./.grype.yaml) — the CVEs this project accepts, appended to the submodule's shared ignore list. Passed
  first of the two `--config` files, so its scalars win.

### Java

#### [Checkstyle](https://checkstyle.org/)

- [checkstyle-suppression.xml](./checkstyle-suppression.xml) — the files/rules this project exempts, **on top of**
  the submodule's shared suppressions rather than instead of them: the shared `checkstyle.xml` declares a second,
  optional `SuppressionFilter` for a project-supplied file, both filters apply, and the shared entries (generated
  `gen/` sources, `AbbreviationAsWordInName` on `*IT`) are therefore deliberately not repeated here. All the project
  does is name the file, in one `<checkstyle-project-suppression-file>` property in `pom.xml` (parent-pom ≥ 1.0.20
  declares that property and passes it to Checkstyle as `checkstyle.project.suppression.file`). Two things to know
  before editing the shared side: a suppressions file cannot include another (Checkstyle's XML loader also refuses
  external entities), which is why the hook is a second *filter* rather than an import; and the filter's
  `optional="true"` is what makes an unset property harmless, so a project that names a file which does not exist
  gets **silently zero** project suppressions rather than an error.

#### [Qodana](https://www.jetbrains.com/qodana/)

- [qodana.yaml](./qodana.yaml) — the linter image pin, the `imports:` of the submodule's inspection profile, this
  project's inspection overrides, and the excluded paths.

#### [SonarQube](https://www.sonarsource.com/products/sonarqube/)

- [sonar.properties](./sonar.properties) — this project's analysis properties, today the `java:S3252` rule exclusion
  (a false positive on every Panache active-record call site, whose suggested fix breaks the app at runtime). Read
  line-by-line and appended as `-Dkey=value` to the analysis build, because the SonarScanner **for Maven** — which is
  how this project analyses — reads only Maven properties and ignores a `sonar-project.properties` entirely.

### Translation

Not a `code-quality-config` override — see the Overview above for why it lives here anyway.

#### [CrowdIn](https://crowdin.com/)

- [crowdin.yml](../crowdin.yml) — maps `translations/msg_en-GB.properties` (the generated source-language export,
  see `scripts/generate-source-messages.sh`) to a `msg_<locale>.properties` per offered language. Starter config,
  not yet wired to a live project — see the file's own header and [`I18N.md`](../.claude/I18N.md)'s "Translation
  tooling" section.
