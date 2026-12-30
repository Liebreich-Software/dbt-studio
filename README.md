# dbt Studio (`com.liebreich.dbtstudio`)

[![JetBrains IDEs](https://img.shields.io/badge/JetBrains-2024.2%E2%80%932026.3%2B%20(Build%20242%2B)-000000?logo=jetbrains&logoColor=white)](https://plugins.jetbrains.com/plugin/37929-dbt-studio)
[![Version](https://img.shields.io/badge/Marketplace-v2027.1.1%20LIVE-16A34A)](https://plugins.jetbrains.com/plugin/37929-dbt-studio)
[![dbt](https://img.shields.io/badge/dbt-core%20%26%20fusion-FF694B?logo=dbt&logoColor=white)](https://www.getdbt.com/)
[![Privacy](https://img.shields.io/badge/Zero%20Login-Zero%20Telemetry-16A34A)](#privacy--architecture)
[![License](https://img.shields.io/badge/Apache--2.0-Attribution-2563EB)](LICENSE)
[![Guide](https://img.shields.io/badge/Comparison-dbt%20Plugins%202027-0066CC)](https://liebreichsoftware.com/guides/jetbrains-dbt-intellij-pycharm-2027/)

> **Unofficial — not affiliated with or endorsed by dbt Labs or JetBrains s.r.o.**

Fast, 100% offline, manifest-driven dbt (`dbt-core` & `dbt-fusion`) workflow plugin for **PyCharm, DataGrip, IntelliJ IDEA (Community & Ultimate), WebStorm, GoLand, and Rider** on IntelliJ Platform **`2024.2` (`242`) through `2026.3+` (`263.*`)** — no EAP pin.

- **Install Free Core (`v2027.1.1` LIVE):** [JetBrains Marketplace #37929](https://plugins.jetbrains.com/plugin/37929-dbt-studio)
- **Buy Pro / Start 14-Day Trial (`PLIEBREICHDBT`):** [Yearly `$49.00/yr`](https://www.jetbrains.com/shop/buy?item=P%3AN%3APLIEBREICHDBT%3AY) · [Monthly `$4.90/mo`](https://www.jetbrains.com/shop/buy?item=P%3AN%3APLIEBREICHDBT%3AM) · [Org Quote & Pricing](https://plugins.jetbrains.com/plugin/37929-dbt-studio/pricing) *(perpetual fallback license included; JetBrains s.r.o. Merchant of Record)*
- **2027 Comparison & Migration Guide (vs `#28489`, `#24666`, `#31663`, `#33588`):** [liebreichsoftware.com/guides/jetbrains-dbt-intellij-pycharm-2027/](https://liebreichsoftware.com/guides/jetbrains-dbt-intellij-pycharm-2027/)
- **Documentation & 60s Quickstart:** [liebreichsoftware.com/dbt-studio/](https://liebreichsoftware.com/dbt-studio/) · [Quickstart Docs](https://liebreichsoftware.com/docs/jetbrains/dbt-studio/)
- **Commercial Pro EULA:** [liebreichsoftware.com/jetbrains-eula.html](https://liebreichsoftware.com/jetbrains-eula.html) · **Privacy:** [liebreichsoftware.com/privacy.html](https://liebreichsoftware.com/privacy.html)

---

## Try It in 30 Seconds (Zero Warehouse Credentials)

This repository includes an Apache-2.0 companion starter project at [`examples/slim-ci-starter/`](examples/slim-ci-starter/) with a pre-built production `state/manifest.json` vs local `target/manifest.json` pair (plus compiled SQL artifacts):

```bash
git clone https://github.com/Liebreich-Software/dbt-studio.git
# Open dbt-studio/examples/slim-ci-starter in PyCharm, DataGrip, or IntelliJ IDEA (2024.2–2026.3+)
# In Settings -> Tools -> dbt Studio: set Prod state manifest to state/manifest.json
```

Immediately inspect:
- **Free Opt-In Lineage Browser:** `raw.orders` -> `stg_orders` -> `fct_orders` -> `not_null_fct_orders_order_id` & `exec_revenue_dashboard` (exposure)
- **Pro State Impact Blast Radius:** SQL change in `stg_orders` propagates downstream across `fct_orders`, `not_null_fct_orders_order_id`, and `exec_revenue_dashboard`
- **Pro Compiled-SQL Side-by-Side Diff:** Prod vs Local compiled SQL on `models/marts/fct_orders.sql`
- **Pro Slim-CI Command Builder:** Properly quoted `state:modified+ --defer --favor-state` in POSIX, PowerShell & GitHub Actions YAML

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

JetBrains moved its legacy `dbt Support` plugin (`28489`) to `JetBrains/intellij-obsolete-plugins` (`add45439`, `2026-10-01`), leaving its latest upload (`263.6259.32`) pinned strictly to `263.6259.*` with open YouTrack issue `PY-83705` (auto-popup lineage panel). `dbt Studio` replaces the brittle WorkspaceModel/FUS stack with a clean, public-API, manifest-driven plugin:

- **100% Offline · Zero Login · Zero Telemetry:** Runs strictly inside your local JVM with zero outbound network calls, zero login walls, zero external servers, and zero third-party runtime dependencies (enforced by automated tests in `ZeroEgressSecurityTest`).
- **No `PY-83705` Auto-Popup Bug & Zero Startup Balloons:** Lineage is strictly opt-in inside the **dbt Studio** tool window, and `v2027.1.1` registers starter run configurations silently with zero popups.
- **Wide Compatibility (`since-build="242"`, open `until-build`):** Java 21 bytecode (`65.0`) verified with zero violations across 8 PyCharm releases (`PY-242` through `PY-263`, covering `2024.2`–`2026.3+`).
- **`dbt-core` & `dbt-fusion` Friendly:** Automatically discovers project virtualenvs (`.venv`, `venv`, `env`), parent venvs, `~/.local/bin`, and `PATH` for `dbt` / `dbtf` (including Windows `.exe` / `.cmd` / `.bat` shims).

---

## Free vs. Pro

All free features remain unlocked forever with zero nag popups. Pro features are licensed via JetBrains Marketplace (`PLIEBREICHDBT`, `optional="true"`): **$4.90/month** or **$49.00/year** Individual (14-day free trial, perpetual fallback ON; volume org discounts via JetBrains s.r.o. MoR).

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

1. Open **Settings / Preferences → Plugins → Marketplace** in PyCharm, DataGrip, or IntelliJ IDEA (`2024.2`–`2026.3+`).
2. Search for **`dbt Studio`** (vendor: `Liebreich Software`) — or install directly from [JetBrains Marketplace #37929 (`v2027.1.1` LIVE)](https://plugins.jetbrains.com/plugin/37929-dbt-studio).
3. Restart if prompted, then open **View → Tool Windows → dbt Studio**.
4. *(Optional Pro)* Open **Help → Manage Subscriptions… → Plugins → dbt Studio**, or start a 14-day evaluation at [Marketplace Pricing](https://plugins.jetbrains.com/plugin/37929-dbt-studio/pricing).

---

## Build & Verify From Source

Targets Java 21 bytecode (`65.0`), builds and verifies across IntelliJ Platform `2024.2`–`2026.3+` (`47/47` unit tests, `8/8` PY verifier builds):

```bash
./gradlew test buildSearchableOptions buildPlugin verifyPlugin
```

---

## Related Liebreich Zero-Egress JetBrains Plugins

- [XRechnung 3.0 & ZUGFeRD EN 16931 Live Validator (#37131, `$29/yr`)](https://plugins.jetbrains.com/plugin/37131-xrechnung-3-0--zugferd-en-16931-live-validator) · [IDE Guide 2027](https://liebreichsoftware.com/guides/jetbrains-xrechnung-en16931-ide-2027/)
- [ZeroLeak Secret & PII Guard (#37129, `$29/yr`)](https://plugins.jetbrains.com/plugin/37129-zeroleak-secret--pii-guard) · [OSS Lite Repo](https://github.com/Liebreich-Software/zeroleak-jetbrains-lite)
- [BFSG & WCAG 2.2 AA Live Guard (#37130, `$29/yr`)](https://plugins.jetbrains.com/plugin/37130-bfsg--wcag-2-2-aa-live-guard) · [OSS Lite Repo](https://github.com/Liebreich-Software/bfsg-jetbrains-lite)
- [NIS2 & DORA Live Compliance Guard (#37721, `$29/yr`)](https://plugins.jetbrains.com/plugin/37721-nis2--dora-live-compliance-guard) · [OSS Lite Repo](https://github.com/Liebreich-Software/nis2-dora-jetbrains-lite)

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

---

## Install & Documentation

- **JetBrains Marketplace (`#37929`, Freemium — bridges open DataGrip `DBE-19795`):** [plugins.jetbrains.com/plugin/37929-dbt-studio](https://plugins.jetbrains.com/plugin/37929-dbt-studio)
- **Documentation & All 8 JetBrains Plugins:** [liebreichsoftware.com/apps/jetbrains/](https://liebreichsoftware.com/apps/jetbrains/) · [liebreichsoftware.com/pricing/](https://liebreichsoftware.com/pricing/)
