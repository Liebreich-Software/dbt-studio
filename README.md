# dbt Studio (`com.liebreich.dbtstudio`)

[![JetBrains IDEs](https://img.shields.io/badge/JetBrains-2026.1%E2%80%932026.3%2B-000000?logo=jetbrains&logoColor=white)](https://plugins.jetbrains.com/plugin/37929-dbt-studio)
[![dbt](https://img.shields.io/badge/dbt-core%20%26%20fusion-FF694B?logo=dbt&logoColor=white)](https://www.getdbt.com/)
[![Privacy](https://img.shields.io/badge/Zero%20Login-Zero%20Telemetry-16A34A)](#privacy--architecture)
[![License](https://img.shields.io/badge/Apache--2.0-Attribution-2563EB)](LICENSE)
[![Docs](https://img.shields.io/badge/Docs-liebreichsoftware.com%2Fdbt--studio-0066CC)](https://liebreichsoftware.com/dbt-studio/)

> **Unofficial — not affiliated with or endorsed by dbt Labs or JetBrains s.r.o.**

Fast, 100% offline, manifest-driven dbt (`dbt-core` & `dbt-fusion`) workflow plugin for **PyCharm, DataGrip, IntelliJ IDEA (Community & Ultimate), WebStorm, GoLand, and Rider** on IntelliJ Platform **`2026.1` (`261`) through `2026.3+` (`263.*`)** — no EAP pin.

- **Documentation & Overview:** [https://liebreichsoftware.com/dbt-studio/](https://liebreichsoftware.com/dbt-studio/)
- **JetBrains Marketplace:** [https://plugins.jetbrains.com/plugin/37929-dbt-studio](https://plugins.jetbrains.com/plugin/37929-dbt-studio) (`#37929`)
- **Commercial Pro EULA:** [https://liebreichsoftware.com/jetbrains-eula.html](https://liebreichsoftware.com/jetbrains-eula.html)
- **Privacy Policy:** [https://liebreichsoftware.com/privacy.html](https://liebreichsoftware.com/privacy.html)

---

## Screenshots (`1280 × 800`, JetBrains New UI Dark)

### 1. Manifest State Impact View & Downstream Blast Radius (Pro)
![Manifest State Impact View and blast-radius table showing CRITICAL, HIGH, MEDIUM, and LOW downstream impact across models, snapshots, tests, metrics, and exposures](marketplace_assets/01_state_impact_blast_radius.png)

### 2. Slim-CI Command Builder (`dbt` / `dbtf`) (Pro)
![Slim-CI Command Builder generating POSIX, PowerShell, and GitHub Actions YAML commands with direct shell-injection-free IDE execution](marketplace_assets/02_slim_ci_builder.png)

### 3. Compiled-SQL Side-by-Side Diff & Opt-In Lineage (Pro Diff / Free Lineage)
![Native side-by-side Prod vs Local Compiled SQL diff paired with opt-in manifest lineage tool window](marketplace_assets/03_compiled_sql_diff_lineage.png)

---

## Why `dbt Studio`?

JetBrains officially deprecated and stopped publishing updates to its legacy `dbt Support` plugin (`28489`) after EAP build `263.6259.*`, leaving GA PyCharm Pro `2026.3` users without it. `dbt Studio` replaces the brittle WorkspaceModel/FUS stack with a clean, public-API, manifest-driven plugin:

- **100% Offline · Zero Login · Zero Telemetry:** Runs strictly inside your local JVM with zero outbound network calls, zero login walls, zero external servers, and zero third-party runtime dependencies (enforced by automated tests in `ZeroEgressSecurityTest`).
- **No `PY-83705` Auto-Popup Bug:** Lineage is strictly opt-in inside the **dbt Studio** tool window — never steals editor focus or pops up diagram tabs on startup or file switch.
- **No EAP Pin (`since-build="261"`, open `until-build`):** Built targeting Java 21 bytecode (`65.0`) across `2026.1`–`2026.3+` for PyCharm, DataGrip, and IntelliJ IDEA (optional YAML, JSON Schema, and Database Tools dependencies keep Community IDEs clean).
- **`dbt-core` & `dbt-fusion` Friendly:** Automatically discovers project virtualenvs (`.venv`, `venv`, `env`), parent venvs, `~/.local/bin`, and `PATH` for `dbt` / `dbtf` (including Windows `.exe` / `.cmd` / `.bat` shims).

---

## Free vs. Pro

All free features remain unlocked forever with zero startup popups. Pro features are licensed via JetBrains Marketplace (`PLIEBREICHDBT`, `optional="true"`). Check the [dbt Studio Marketplace listing (#37929)](https://plugins.jetbrains.com/plugin/37929-dbt-studio), [documentation page](https://liebreichsoftware.com/dbt-studio/#pricing), or your IDE's **Help → Manage Subscriptions…** dialog for live localized pricing, billing cycles, volume discounts, and trial availability.

| Capability | Free (Apache-2.0) | Pro (`PLIEBREICHDBT`) |
|---|:---:|:---:|
| Automatic `dbt_project.yml` discovery (single & monorepo) + project icons | Included | Included |
| Virtualenv / `PATH` `dbt` & `dbtf` executable lookup | Included | Included |
| Starter CLI Run Configurations (`dbt run`, `test`, `build`, `compile`) | Included | Included |
| `ref()` / `source()` jump-to-target navigation | Included | Included |
| Open local Compiled SQL (`target/compiled` or `manifest.json`) | Included | Included |
| Opt-in model/node-level Lineage Browser (`target/manifest.json` + `graph_summary.json` fallback) | Included | Included |
| Optional YAML & JSON Schema autocomplete (`dbt_project.yml`, `schema.yml`, `properties.yml`) | Included | Included |
| Optional DataGrip / Database Generic SQL dialect mapping (`models/`) | Included | Included |
| **Manifest State Impact View** (prod `state/manifest.json` vs local diff, hop distance, risk ranking across models, snapshots, tests, metrics & exposures, 1-click Markdown PR report) | — | **Included** |
| **Slim-CI Command Builder** (`state:modified+`, `--defer`, `--favor-state`, `--exclude`, `--indirect-selection` in POSIX, PowerShell & GitHub Actions YAML + direct IDE execution) | — | **Included** |
| **Compiled-SQL Side-by-Side Diff** (native IDE diff for *Source Jinja vs Local* and *Prod vs Local Compiled SQL*) | — | **Included** |

### Scope Notes (Honest Expectations)
- **Lineage granularity:** Manifest-driven **model/node-level** lineage (`parent_map`, `child_map`, `depends_on.nodes`) plus manifest column-metadata change detection. It does **not** perform SQL-AST column-level lineage yet.
- **SQL preview:** **Open Compiled SQL** and **Compiled-SQL Side-by-Side Diff** remove manual `target/compiled/` lookups; it does **not** execute live warehouse queries or render a `dbt show` result grid directly.
- **Local CLI execution:** Runs your own BYO `dbt` / `dbtf` binary — no warehouse credentials are stored or transmitted by this plugin.

---

## Privacy & Architecture

- **Zero egress:** No HTTP clients, no telemetry, no analytics, no FUS collectors.
- **Zero third-party runtime JARs:** Custom RFC-8259 parser (`MiniJson`), `ManifestImpactAnalyzer`, `SlimCiBuilder`, `CompiledSqlLocator`, and path-traversal / symlink-containment guards (`toRealPath()`, `128 MiB` manifest limit).
- **Offline license validation:** Uses JetBrains `LicensingFacade` with `<product-descriptor code="PLIEBREICHDBT" optional="true"/>` — zero external license servers.

---

## Installation

1. Open **Settings / Preferences → Plugins → Marketplace** in PyCharm, DataGrip, or IntelliJ IDEA (`2026.1`–`2026.3+`).
2. Search for **`dbt Studio`** (vendor: `Liebreich Software`) — or visit [JetBrains Marketplace #37929](https://plugins.jetbrains.com/plugin/37929-dbt-studio). *(Note: v2027.1.0 is currently in JetBrains Marketplace moderation review; full docs are live at [liebreichsoftware.com/dbt-studio/](https://liebreichsoftware.com/dbt-studio/).)*
3. Install and restart if prompted. Open the **dbt Studio** tool window (`View → Tool Windows → dbt Studio`).
4. *(Optional Pro)* Open **Help → Manage Subscriptions… → Plugins → dbt Studio** (or use the in-panel button) to activate a license or start an evaluation.

---

## Build & Verify From Source

Targets Java 21 bytecode (`65.0`), builds and verifies against IntelliJ Platform `2026.1`–`2026.3+`:

```bash
./gradlew test buildSearchableOptions buildPlugin verifyPlugin
```

---

## License & Apache-2.0 Attribution

Source code is licensed under the **Apache License, Version 2.0** — see [LICENSE](LICENSE) and [NOTICE](NOTICE). Commercial Pro subscriptions on JetBrains Marketplace are additionally governed by the [Liebreich Software JetBrains Developer EULA](https://liebreichsoftware.com/jetbrains-eula.html).

Includes unmodified YAML/JSON schemas and adapted inspiration derived under Apache License 2.0 from:
- **`JetBrains/intellij-obsolete-plugins` — `dbt/`** (`Copyright 2000-2026 JetBrains s.r.o. and contributors`, commit `a55924b`)
  - `src/main/resources/schemas/dbt_project_yml_schema.json` (unmodified)
  - `src/main/resources/schemas/dbt_model_yml_schema.json` (unmodified)
  - `DbtStudioYmlSchemaProviderFactory.kt` & `DbtStudioSqlDialectActivity.kt` (adapted / rewritten on public APIs)

All JetBrains FUS telemetry collectors (`com.intellij.dbt.fus.*`), broken WorkspaceModel entity codegen, and the `PY-83705` auto-popup lineage listener were removed.

> **Unofficial — not affiliated with or endorsed by dbt Labs or JetBrains s.r.o.**
