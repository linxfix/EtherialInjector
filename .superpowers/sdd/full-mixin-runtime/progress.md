# SDD ledger — plan: docs/superpowers/plans/2026-11-14-full-mixin-runtime.md

Ruling: Work in current checkout — repository was supplied without Git metadata, and user explicitly approved local Git initialization.
Pre-flight: Task 2 produces game-loader Mixin bootstrap consumed by Task 3 — MixinCompatibilityRuntime delegates only through MixinRuntimeBootstrap; direct ASM injection is excluded.
Task 3: Ruling: Split tests between mixin-bridge and injector-agent — injector-agent already depends on mixin-bridge, so the plan's bridge test location cannot exercise the new agent runtime without a cyclic dependency; cost if wrong: test source is in two modules instead of the one named by the plan.
