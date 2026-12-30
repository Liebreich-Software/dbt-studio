# Slim-CI & Blast Radius Starter (`dbt Studio #37929`)

Synthetic, zero-credential companion dbt project demonstrating **dbt Studio** offline workflows in PyCharm, DataGrip, or IntelliJ IDEA (`2024.2–2026.3+`, Build `242+`).

## 30-Second Walkthrough

1. Open this directory (`examples/slim-ci-starter/`) in your JetBrains IDE with [dbt Studio (#37929)](https://plugins.jetbrains.com/plugin/37929-dbt-studio) installed.
2. Open **View → Tool Windows → dbt Studio** to inspect the manifest lineage (`raw.orders` → `stg_orders` → `fct_orders` → `not_null_fct_orders_order_id` & `exec_revenue_dashboard`).
3. *(Pro / 14-day trial)* In **Settings → Tools → dbt Studio**, set **Prod state manifest** to `state/manifest.json` (local manifest is `target/manifest.json`).
4. Open **Manifest State Impact View**: notice how the single SQL change in `models/staging/stg_orders.sql` (adding `net_amount_eur`) flags downstream models, tests, and the executive BI exposure with exact hop distance and exports a 1-click Markdown PR report.
5. Open `models/marts/fct_orders.sql` and run **Diff Prod vs Local Compiled SQL** to compare `state/compiled/` vs `target/compiled/` side by side.
6. Open **Slim-CI Command Builder** to copy properly quoted `dbt` / `dbtf` `state:modified+ --defer --favor-state` commands for bash/zsh, PowerShell, or GitHub Actions YAML.

> All records and identifiers are synthetic — zero warehouse credentials or PII.
