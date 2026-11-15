# TransformationJournal integration

Scope: finish task 3 of `2026-11-15-runtime-p1.md` after 611241b in the
current repository/branch. The user authorizes inline execution and a commit;
no subagents, Fabric lifecycle redesign or early-flow redesign.

1. Compile the unchanged tree first. Result: Gradle 8.7 / JDK 21.0.10,
   `compileJava compileTestJava --console=plain`: SUCCESS, 31s, 16 tasks.
   There are no baseline compile errors to fix.
2. Add focused regressions for actual owned transformer operations, callback
   failures swallowed by Instrumentation, failed JVM operations, provider-less
   submissions, definitions, external changes, rollback chains and both command
   entries. Run RED, implement the shared pipeline, run GREEN.
3. Route all agent-owned ASM/Mixin/HUD registrations and JVM operations through
   that pipeline. Read authoritative before/after bytes when available; never
   treat callback inputs or callback completion as committed current bytes.
   Keep unconfirmed submissions visible but ineligible for rollback.
4. Observe FullRuntime target definitions at the JVM boundary after game-loader
   Mixin processing. The game owns its transformer: originals and final installed
   bytes are unavailable from this observation, so report partial coverage and
   never offer those observations as reversible changes. Preserve registration
   and lifecycle behavior. Do not replace the game's cached transformer.
5. Expose snapshot/rollback/rollbackAll API and commands, using only
   InstrumentationManager.rollbackBackend for restore. Suspend owned callbacks
   during restore; retain suppression after confirmed rollback so later owned
   retransforms cannot silently reapply. Report per-entry partial results,
   structural restrictions and actionable provider/restart instructions.
6. Verify all-project compile, focused tests and the existing suite; use the
   existing direct JUnit launcher if Gradle's worker fails. Add real JVM smoke
   coverage, self-review, record exact outcomes, then commit.

Design decision: shared registration/operation helpers rather than replacing
Instrumentation with a proxy; this preserves identity and makes the owned
boundary explicit. An authoritative provider and all external mutations must
share the pipeline coordination lock. Standard Instrumentation cannot supply
such a provider; default rollback therefore fails closed. Loader observations
remain unconfirmed even if class loading later appears in getAllLoadedClasses.
