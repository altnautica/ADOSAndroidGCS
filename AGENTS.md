# AGENTS.md - ADOS Android GCS

Agent instructions for the native Android ground control station. Keep changes
idiomatic Kotlin, testable through ViewModels and repositories, and built for
operator workflows on phones, tablets and handheld controllers.

## Stack and Commands

- Gradle 9.6, Android Gradle Plugin 9.4 with built-in Kotlin, Kotlin 2.4, KSP,
  Hilt, Jetpack Compose (BOM), Material 3 + material3-adaptive, Navigation 3,
  Room, DataStore, OkHttp 5 + kotlinx.serialization, MapLibre Native, WebRTC
  Android SDK, usb-serial-for-android.
- Min SDK 29, target SDK 36, compile SDK 37.0 (`platforms;android-37.0`),
  JDK 17, NDK 26.3.11579264 for modules with native code.
- Versions live only in `gradle/libs.versions.toml`. SDK levels, toolchain and
  common dependencies come from the `build-logic/` convention plugins
  (`ados.android.application`, `ados.android.library`, `ados.android.compose`,
  `ados.android.hilt`, `ados.jvm.library`); module build files do not repeat them.

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug
# focused (replace the module path)
./gradlew :core:link:testDebugUnitTest
./gradlew :core:model:test
./gradlew :feature:cockpit:lintDebug
./gradlew :app:assembleDebug     # navigation, manifest, DI, resource and build-config changes
```

Run the focused module task first when it covers the touched surface.

## Architecture Map

Multi-module Gradle build; module `:a:b` uses package `com.altnautica.gcs.a.b`.
Sources live in `<module>/src/main/kotlin/`, unit tests in
`<module>/src/test/kotlin/`.

- `:app`: activity, application, navigation graph, DI root.
- `:core:model`: pure Kotlin contracts every other module compiles against
  (nodes and reaches, `MavlinkByteTransport`, per-topic `VehicleTelemetry`,
  `VehicleCommand`/`CommandResult`, skills, video, alerts). Change it only
  deliberately; every module depends on it.
- `:core:designsystem`: `AdosTheme`, tokens, fonts, base components.
- `:core:mavlink`, `:core:link`: codecs, framing, transports, vehicle,
  protocols. MAVLink parsing and command encoding stay here.
- `:core:data`: settings and the credential vault. `:core:database`: Room.
- `:core:agent`: ADOS agent client, discovery, pairing, Wi-Fi join.
- `:core:video`, `:core:map`, `:core:skills`, `:core:extensions`.
- `:radio:rx`, `:radio:usb`: phone radio receive path and USB radio service.
- `:feature:{connect,home,node,settings,cockpit,plan,configure,logs}`: screens.
- `:baselineprofile`: baseline profile generator.

Link families plug in through Hilt set multibindings of `NodeSource`,
`TransportProvider`, `VideoSourceFactory` and `SkillContributor`, wired in
`:app`. Screens render state, ViewModels coordinate, repositories and data
sources own protocol, persistence and network details.

## Coding Rules

- MVVM: feature modules hold screens and ViewModels; core modules hold data
  sources, protocols and repositories. Hardware, networking, video and protocol
  integrations sit behind testable interfaces.
- ViewModels are `@HiltViewModel` and expose `StateFlow`; composables collect
  with `collectAsStateWithLifecycle()`. Prefer stateless composables and hoist
  state. Repositories use constructor injection.
- Names end in `Screen`, `ViewModel`, `Repository`.
- Raw MAVLink types never reach UI components.
- Sealed classes or explicit result types for connection, command and telemetry
  states where failure handling matters.
- Coroutine scopes are lifecycle-aware; no long-running work in composables.

## UI Rules

- User-visible strings belong in resources, not inline Compose text.
- Landscape-first: design every surface for compact height and keep a working
  portrait fallback; use `isLandscape()` and `currentWindowAdaptiveInfo()` from
  the design system.
- Every control is reachable by touch, D-pad focus and a controller button;
  overlays use `AdosSheet`/`AdosDialog`/`AdosMenu`, never dialog or popup
  windows.
- Colours, radius, spacing and motion come from `AdosTheme` and the generated
  `AdosTokens.kt` (`core/designsystem/.../tokens/AdosTokens.kt`), generated
  from the shared ADOS design tokens: never edit it by hand. No dynamic colour.
  Icons are Material Symbols Outlined.
- Status is never colour-only: pair colour with an icon and a label.
- Explicit disconnected, loading, denied-permission and no-data states; command,
  telemetry, video and map surfaces stay stable under live updates;
  flight-affecting actions are guarded with disabled states or confirmations
  matching nearby UI.

## Verification

- ViewModel or domain behavior: unit tests in the owning module's
  `testDebugUnitTest` (`test` for `:core:model` and `:core:mavlink`).
- Compose UI, resources, manifest, navigation, Hilt or build config:
  `./gradlew :app:assembleDebug`, plus the module's `lintDebug` when lintable UI
  or Android API behavior changed.
- Data-layer protocol, network, video or hardware abstraction: test the
  interface behavior and fallback states. User-visible text: strings live in
  resources.
- Before finalizing, run `git diff --check` and report skipped checks.
- Cross-repo: Drone Agent API, telemetry, capability and command changes may
  need repository or data-source updates here; shared operator workflows stay
  conceptually aligned with Mission Control; setup and troubleshooting changes
  may need the public Documentation updated.

## Working in the Open

This is a public repository: every commit, diff and branch is visible once
pushed and stays in history. Review what a change contains before committing.

- No secrets (keys, tokens, passwords, certificates, `.env` files); generated
  secrets live only in gitignored files, and a committed secret is rotated.
- No real deployment detail (hostnames, IPs, tunnel names, device ids, account
  names); use `example-oem`, `cloud.example.com`, `192.168.1.50`,
  `mycompany-fleet`.
- No other people's data: personal names, emails, customer or employer names,
  real flight logs, GPS traces or raw log dumps. Fixtures, sample payloads and
  string resources are published too.
- Third-party source is vendored with its license intact, never pasted into our
  modules. Keep contributions technical: no commercial, pricing or roadmap
  commentary. Comments, log strings, commit messages and PR titles stay bland
  and factual.
