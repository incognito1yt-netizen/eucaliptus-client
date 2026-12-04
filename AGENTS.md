# Repository Guidelines

## Project Structure & Module Organization

This is a Fabric-based Minecraft client for Minecraft 1.21.4, built with Gradle and Java 21. Production code is in `src/main/java/com/eucaliptus/client`; group new code by responsibility, such as `module`, `hud`, `gui`, `config`, or `util`. The client entry point is `EucaliptusClient.java` (`com.eucaliptus.client.EucaliptusClient`, registered as the `client` entrypoint in `fabric.mod.json`).

Registration is manual, not annotation-scan based. Adding a new module requires a class under `module/modules/<category>` AND a `new` instance in `ModuleManager.init()`; likewise, new HUD elements require registration in `HudManager.init()`. Without that they never appear. Settings come from `module/setting/Setting` subclasses.

Resources belong in `src/main/resources`: Fabric metadata (`fabric.mod.json`), mixin/access-widener definitions, and assets under `assets/eucaliptus/`. Every mixin class under `.../mixin/` must be listed in `eucaliptus.client.mixins.json` (which uses `defaultRequire: 1`); note `MixinPlayerEntity` currently exists in that package but is NOT listed there. New access-widener entries must be added to `eucaliptus.accesswidener`.

Do not touch these non-build directories: `src_veltra/` is a reference implementation of another client (do not import from it into `src/main`), `gui_backup/` is stale HUD/GUI copies, and the root jars (`Veltragossa.jar`, `donetsk-testing.jar`, `cfr-0.152.jar`), `src.zip`, and decompiled `net/` classes are scratch tooling, not sources.

## Build and Development Commands

Use the Gradle wrapper from the repository root on Windows. No formatter or linter is configured; preserve nearby formatting and organize imports with the IDE.

```powershell
.\gradlew.bat build       # Compile, process resources, and assemble the mod JAR.
.\gradlew.bat runClient   # Start a local Fabric development client (default verify for this repo).
.\gradlew.bat clean build # Rebuild from a clean output directory.
```

Artifacts are written to `build/libs/`. Use Java 21; versions and Fabric dependencies are in `gradle.properties` and `build.gradle` (Fabric Loom 1.9-SNAPSHOT, Yarn mappings, Fabric API 0.112.2).

## Code Conventions

Use four-space indentation and the existing brace style. Classes, enums, and interfaces use `PascalCase`; methods, fields, variables, and packages use `camelCase`; constants use `UPPER_SNAKE_CASE`. Existing runtime config persists to `<run>/config/eucaliptus/default.json` (`ConfigManager`); new `Setting` types must be handled in both `ConfigManager.load` and `save` or they won't round-trip. Keep Fabric/Minecraft interactions on the client thread where required.

## Testing Guidelines

There is no working test harness: `build.gradle` wires neither JUnit nor the Kotlin plugin, so the inherited Kotlin tests and fixtures under `src/test` (from `net.ccbluex.liquidbounce`) are not compiled or run — `.\gradlew.bat test` passes but runs nothing. Treat Kotlin test sources as read-only reference material. Verify logic by building, and validate gameplay, GUI, rendering, mixin, or resource changes via `.\gradlew.bat runClient`.

## Commit & Pull Request Guidelines

Git history is not available in this checkout. Use concise, imperative commit subjects such as `Add HUD position persistence` or `Fix config profile loading`. Keep each commit focused. Pull requests should explain the player-visible and technical change, list validation performed, link related issues when applicable, and include screenshots or short clips for GUI/HUD/rendering changes. Call out changes to `fabric.mod.json`, mixins, access wideners, or bundled native libraries explicitly.

## graphify

This project has a knowledge graph at graphify-out/ with god nodes, community structure, and cross-file relationships.

When the user types `/graphify`, use the installed graphify skill or instructions before doing anything else.

Rules:
- When graphify-out/graph.json exists, run `graphify query "<question>"` before your first grep, search or source-file read for a codebase question, and put this rule in every subagent prompt that explores code. Read raw files only for lines the graph or an earlier read already located. Use `graphify path "<A>" "<B>"` for relationships and `graphify explain "<concept>"` for focused concepts. These return a scoped subgraph, usually much smaller than GRAPH_REPORT.md or raw grep output.
- Dirty graphify-out/ files are expected after hooks or incremental updates; dirty graph files are not a reason to skip graphify. Only skip graphify if the task is about stale or incorrect graph output, or the user explicitly says not to use it.
- If graphify-out/wiki/index.md exists, use it for broad navigation instead of raw source browsing.
- Read graphify-out/GRAPH_REPORT.md only for broad architecture review or when query/path/explain do not surface enough context.
- Do **not** run `graphify update` (or `python -m graphify update .`) after changing code. Rebuilding the graph on every change is slow and noisy and is deliberately disabled. Only rebuild the graph when the user explicitly asks (`/graphify`, "odśwież/zaktualizuj graf"). For questions about code, prefer `graphify query`, and just read/write files normally for edits.
- A committed graphify-out/graph.json is rewritten whole on every build, so a large diff to it in a pull request is expected. Do not flag it as churn or suggest skipping the graph rebuild or its hooks.
