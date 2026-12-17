# Outlook Mobile Bridge — UI/UX Redesign & First-Sync Deduplication

Objective: Fix duplicate emails during first sync (`S1`), redesign navigation to enter on a useful mail & meetings operational dashboard with Setup as a secondary destination (`S2`), and rebuild the Compose UI with an `Rp-app`-inspired visual system with its own Outlook Relay personality (`S3`) while preserving all existing business logic, handlers, and contracts (`S4`).
Branch: `feat/ui-redesign-first-sync-dedupe` (base: `main`) | Delivery strategy: `ask-on-risk` | Forecast: ~1,100 authored changed lines across 3 work-unit slices (`T1`–`T3`) | Test runner: `./gradlew :app:testDebugUnitTest` (closure: `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`)

## Specs

- **S1 — Deduplicación idempotente en primera sincronización (única corrección funcional):**
  - Requisito del usuario: "En la primera sincronización (`first sync`), algunos correos se están duplicando. Debe investigarse la causa raíz (ej. falta de deduplicación por `Message-ID` / UID / hash estable, condiciones de carrera, reintentos o persistencia de cursor/checkpoint antes de confirmar) e implementar la corrección definitiva para garantizar idempotencia."
  - Síntoma confirmado por el usuario: `"Mismo correo 2 veces en Bandeja"`.
  - Causas estructurales identificadas en el cliente: `mail_messages` solo indexa/consulta por `mailKey` exacto sin índice ni consolidación por `entryId` normalizado; `mail.received` / `mail.upsert` sin `mailKey` hacen fallback a `entryId` (`RelayDtoMappers.kt:72,84`, `RoomLocalEventStore.kt:88,111`) y `MIGRATION_1_2` también usó `entryId`, mientras `/v1/mobile/mails` snapshot usa el `mailKey` del servidor (p. ej. `"entry:<entryId>"`, `RelayNetworkClientsTest.kt:227,236`), creando dos filas en `mail_messages` para el mismo correo en la primera sincronización.
  - Solución: consolidar de forma transaccional y determinista en `RoomLocalEventStore` (y migración de limpieza en `OutlookBridgeDatabase` si se agrega índice/limpieza) por `mailKey` normalizado y `entryId` normalizado no vacío (plus equivalencia `"entry:<entryId>"`), migrando referencias en `pending_mark_read` y `notification_outbox` y eliminando filas duplicadas supersedidas sin violar guardas de `updatedSeq` ni tombstones `deleted`.
  - Criterios de verificación:
    - 1 test RED que reproduzca la primera sincronización generando correos duplicados en bandeja antes del fix.
    - 1+ tests GREEN que validen 0 duplicados en bandeja tras primera sincronización, reintentos, páginas/lotes solapados o colisiones WS/REST/snapshot.
    - Cero regresiones en la suite existente.

- **S2 — Flujo de inicio y Dashboard operativo de correos y reuniones:**
  - Requisito del usuario: "La aplicación actualmente abre directamente en la pantalla de configuración. Esto debe rediseñarse para que el punto de entrada sea una pantalla principal útil (dashboard/estado de sincronización, actividad reciente o vista de correos/relay) y Configuración sea un destino secundario accesible desde la navegación."
  - Decisiones confirmadas por el usuario:
    - Pantalla inicial: `"dashboard pero de correos y reuniones, bien UX/UI algo útil que no sea feo de ver"`.
    - Estado sin configurar: `"Inicio con estado vacío (Recomendado)"` ("Muestra la pantalla principal con tarjeta CTA para ir a Configuración y conectar el relay").
  - Comportamiento:
    - Salvo intención explícita de notificación (`EXTRA_MAIL_KEY`, `EXTRA_MAIL_EVENT_ID`, `EXTRA_INITIAL_TAB`), el arranque abre en el Dashboard principal (`AppTab.HOME`), nunca en `AppTab.SETUP`.
    - Con configuración válida, el Dashboard presenta estado de conexión/relay, botón de sincronización rápida, resumen y actividad reciente de correos (contadores + tarjetas clicables que abren el detalle en Bandeja) y resumen de próximas reuniones sincronizadas (con acceso directo a Reuniones).
    - Sin URL o token configurados, el Dashboard abre igual en Inicio y muestra una tarjeta de onboarding/estado vacío clara con CTA directo hacia Configuración (`AppTab.SETUP`).
    - Configuración (`AppTab.SETUP`) y Diagnóstico (`AppTab.DIAGNOSTICS`) permanecen accesibles como destinos secundarios desde la navegación.

- **S3 — Fundación visual inspirada en `Rp-app` con identidad propia:**
  - Requisito del usuario: "Referencia visual (solo lectura e inspiración): `/Users/drift/Projects/J3pf/Rp-app`. Analiza únicamente su sistema visual (paleta, tipografía, espaciados, elevación, jerarquía de layouts, estilo de botones/inputs, estados vacíos y navegación), dándole un giro propio y distinto para que la app de Outlook Relay tenga personalidad propia y no sea un clon literal."
  - Principios aplicados (identidad Outlook Mobile Bridge propia):
    - Paleta propia en claro/oscuro (papel neutro limpio + azul cobalto editorial + cian de relay + ámbar cálido para nuevos/pendientes), con superficies derivadas por `lerp` (`elevatedDeck`, `insetBlock`, `hairline`), nunca copiando los esquemas literales de `Rp-app`.
    - Tipografía contrastada (títulos Bold con tracking ajustado, overlines en mayúsculas con tracking amplio, cifras tabulares `tnum` en contadores/fechas y `FontFamily.Monospace` para metadatos técnicos).
    - Geometría basada en bordes finos (`1dp` `hairline`) y radios generosos (`14–24dp` en tarjetas, `999dp` en pills/acciones, `6–8dp` en chips de estado) con elevación mínima, tarjetas con `pressScale` suave, chips de estado con punto indicador, banners tipo cápsula y estados vacíos centrados.
    - Prohibido modificar `/Users/drift/Projects/J3pf/Rp-app` o copiar lógica/dependencias de ese repo.

- **S4 — Refactor estético total sin regresiones funcionales:**
  - Requisito del usuario: "Todas las funcionalidades existentes (autenticación, conexión al relay de Outlook, reglas de sincronización, configuración, logs/estado, etc.) deben permanecer idénticas en comportamiento."
  - Requisito del usuario: "Rediseñar todas las pantallas y componentes manteniendo intactos los handlers, estados y contratos de negocio."
  - Preservar íntegramente `OutlookBridgeViewModel`, `MainUiState` (campos existentes), intent extras de `MainActivity`, permisos, localización `es`/`en` (español por defecto), y todos los `testTag` / textos verificados por `OutlookBridgeScreensTest` y `OutlookBridgeViewModelTest`.

## Tasks

- `T1` | Specs: `S1` | Route: `inline` + `gentle-ai-verify` | Status: `done` | Reproducir duplicados en primera sincronización (RED en `SyncCoordinatorTest` sobre `7854d4a`), corregir deduplicación transaccional por `mailKey`/`entryId` en `RoomLocalEventStore` y migración `MIGRATION_2_3` en `OutlookBridgeDatabase` (GREEN `124/124` en 14 suites; `gentle-ai-verify` PASS en B1 + suite completa `mxqx27k2-5-j8tr`; native `gentle_review_run` `declined_this_candidate`) | Commit: `6ddf822` (`7854d4a..6ddf822`, 1033 lines incl. `3.json`; slice boundary recorded) | Risk: `item 1`
- `T2` | Specs: `S2, S3` | Route: `gentle-ai-worker` (context backstop) | Status: `done` | Fundación visual (`DesignTokens`, `Theme`, `BridgeComponents` inspirados en `Rp-app` con paleta propia Outlook Relay) y navegación inicial en `AppTab.HOME` (`HomeDashboardScreen`) con `Setup` al final (`24/24` UI tests, `127/127` suite completa; `assess`: `medium`, `reviewDue=false` `under_budget`, límite pendiente en `6ddf822`) | Commit: `4ddc666` (`6ddf822..4ddc666`, 1159 lines; slice boundary recorded)
- `T3` | Specs: `S2, S3, S4` | Route: `gentle-ai-worker` + `gentle-ai-verify` | Status: `done` | Rediseñar todas las pantallas (`MailInboxScreen`, `MeetingsScreen`, `DiagnosticsScreen`, `SetupScreen`) reutilizando `DesignTokens`/`BridgeComponents` y preservando contratos/handlers/strings, añadir tests del nuevo inicio/dashboard/navegación y validar suite completa + lint + assembleDebug (`135/135` tests en 14 suites, `lintDebug` 0 errores, `assembleDebug` OK; `gentle-ai-verify` `mxqz0nth-8-cg3l` PASS sin bloqueadores; native `gentle_review_run` `declined_this_candidate`) | Commit: `5835278` (`6ddf822..5835278`, 1434 lines; slice boundary recorded; total acumulado rama: 3600 lines) | Risk: `item 3`

## Log

- **L1 (2026-12-16):** Original request verbatim:
  "Ejecutar un cambio autorizado bajo ODD para realizar un refactor estético y de UX total en la interfaz de mi aplicación de sincronización con relay de Outlook, inspirando el lenguaje visual en `/Users/drift/Projects/J3pf/Rp-app` (sin copiar su lógica ni identidad exacta), y corregir como única excepción funcional el bug de correos duplicados que ocurre en la primera sincronización."
  User clarifications verbatim (2026-12-16):
  1. Pantalla inicial: `"dashboard pero de correos y reuniones, bien UX/UI algo útil que no sea feo de ver"`
  2. Sin configurar: `"Inicio con estado vacío (Recomendado)"`
  3. Duplicados sync: `"Mismo correo 2 veces en Bandeja"`
- **L2 (2026-12-16):** `T1` completed in `6ddf822` (past ~400-line slice boundary due to generated `3.json` schema; 1033 lines total, 493 lines Kotlin/tests). RED reproduced duplicate rows when `mail.received` fallback (`entryId`) collided with snapshot (`entry:<entryId>`). Fixed `RoomLocalEventStore` (`findMatchingMails`, `chooseCanonicalMailKey`, `pending_mark_read` & `notification_outbox` consolidation, `entryId` index lookup) and added `MIGRATION_2_3`. Independent `gentle-ai-verify` caught B1 (`findMatchingMails` dropping exact `mailKey` on changed `entryId`), fixed and re-verified (`mxqx27k2-5-j8tr`: B1 PASS, 14 suites / 124 tests PASS). Native review `gentle_review_run` on `7854d4a..6ddf822` declined for candidate (`consent-declined-this-candidate`). Context backstop reached (151k tokens); delegating `T2` and `T3` sequentially to `gentle-ai-worker`.
- **L3 (2026-12-16):** `T2` completed in `4ddc666` (`6ddf822..4ddc666`, 1159 lines; slice boundary recorded). Added `DesignTokens`, updated `Theme.kt` and `themes.xml`, built `BridgeComponents.kt`, set `AppTab.HOME` as default entry in `MainUiState` & `OutlookBridgeScaffold`, and created `HomeDashboardScreen.kt` with configured mail/meetings dashboard and unconfigured onboarding CTA. `24/24` UI tests (`14` in `OutlookBridgeScreensTest` + `10` in `OutlookBridgeViewModelTest`) and `127/127` unit tests passed. `gentle_review` `assess` over `6ddf822..4ddc666` returned `risk: medium`, `reviewDue: false` (`under_budget`), keeping pending boundary at `6ddf822`. Delegating `T3` to `gentle-ai-worker`.
- **L4 (2026-12-16):** `T3` completed in `5835278` (`6ddf822..5835278`). Redesigned `MailInboxScreen`, `MeetingsScreen`, `DiagnosticsScreen`, and `SetupScreen` using `OutlookTheme`, `DesignTokens`, and `BridgeComponents`, preserving all handlers, `formatRelayTimestamp`, toggle order, `es`/`en` string parity, and `testTag`s. Independent `gentle-ai-verify` (`mxqz0nth-8-cg3l`) returned PASS for `S2`, `S3`, and `S4` (0 blockers; confirmed `/Users/drift/Projects/J3pf/Rp-app` untouched). Added the 2 recommended navigation regression tests in `OutlookBridgeScreensTest.kt` and ran final `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon`: 135/135 unit tests across 14 suites (0 failures, 0 skipped), `lintDebug` 0 errors, `assembleDebug` OK in 48s. Native `gentle_review_run` on `6ddf8221e294b4ba281d74209fc05f01aaf1c9ba..5835278` declined for candidate (`consent-declined-this-candidate`).
