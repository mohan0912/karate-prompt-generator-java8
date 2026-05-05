# KarateGatlingPromptBuilder2Copilot

`KarateGatlingPromptBuilder2Copilot` parses OpenAPI and generates one Markdown prompt per endpoint/webhook operation for Copilot to produce:

- Karate `.feature` tests
- feeder CSV files
- Gatling Scala simulation files

## Main Class

- `src/main/java/KarateGatlingPromptBuilder2Copilot.java`

## Parser Options

The generator uses:

- `setResolve(true)`
- `setResolveFully(true)`
- `setFlatten(true)`
- `setResolveCombinators(true)`

## Inputs (CLI Args)

1. OpenAPI path (optional, default `src/main/resources/openapi.yaml`)
2. Output folder (optional, default `generated-copilot-gatling-prompts`)
3. Include negative scenarios (`true` / `false`, optional, default `false`)

## Output Behavior

- Generates one `.md` prompt for each OpenAPI path operation.
- Generates `.md` prompts for webhook operations too (`openAPI.getWebhooks()`).
- Prints per-file `Saved: <path>` and final summary:
  - `Karate-Gatling prompt generation complete. Success=<n>, Failed=<n>`

Filename pattern:

- `<METHOD>_<PATH>_<OPERATIONID>.md`
- Uses sanitization to replace invalid Windows filename chars (`/`, `\\`, `:`, `*`, `?`, `"`, `<`, `>`, `|`, braces).

## Run

```powershell
Set-Location "C:\Users\hp\Downloads\karate-prompt-generator-java8"
mvn -q -DskipTests compile
mvn -q -DskipTests org.codehaus.mojo:exec-maven-plugin:3.1.0:java "-Dexec.mainClass=KarateGatlingPromptBuilder2Copilot"
```

Custom args example:

```powershell
Set-Location "C:\Users\hp\Downloads\karate-prompt-generator-java8"
mvn -q -DskipTests org.codehaus.mojo:exec-maven-plugin:3.1.0:java "-Dexec.mainClass=KarateGatlingPromptBuilder2Copilot" "-Dexec.args=src/main/resources/openapi.yaml generated-copilot-gatling-prompts true"
```

## What Each Generated Prompt Includes

Each `.md` file produced per endpoint contains these sections (in order):

1. **Endpoint header** — `method`, `path`, `operationId`, `summary`, `includeNegative` flag, `swagger source` path; webhook flag when applicable.
2. **`Copilot Instructions`** — safe append rule (do not delete existing scenarios), Swagger fallback path, endpoint under test; suppresses negative-scenario instruction when `includeNegative=false`.
3. **`Required Generated Artifacts`** — explicit target paths:
   - `src/test/java/features/<operationId>.feature`
   - `src/test/resources/data/<operationId>_feeder.csv`
   - `src/test/java/perf/<operationId>Simulation.scala`
4. **`Template: Karate Feature`** — `Background` with `baseUrl`, feeder row binding, Bearer auth header, cookie config; positive `@<operationId> @positive` scenario; optional `@negative` scenario when arg 3 is `true`. Path params interpolated from feeder row; query/header params mapped from feeder row; `request row.requestBody` added when operation has a request body.
5. **`Template: Feeder CSV`** — header inferred from: operation/path-level parameter names, `authToken` (always first), `requestBody` (when body exists), `invalidAuth`, `negativeRequestBody`. Sample row with deterministic placeholder values.
6. **`Template: Gatling Scala`** — positive scenario chain (`feed` + `karateFeature(@positive)`); optional negative scenario chain; `setUp` with `rampUsers(10).during(30)` + `constantUsersPerSec(5).during(60)` for positive, `rampUsers(5).during(20)` for negative; assertions: `failedRequests.percent < 1`, `percentile3 (p95) < 1500 ms`, `percentile4 (p99) < 2500 ms`.
7. **`Cookie and Feeder Guidance`** — 5 bullet guidance items; security-aware token note when security is detected; negative feeder row guidance when `includeNegative=true`.
8. **`Standard Performance Criteria for Scala Simulation`** — workload profiles: smoke, load, stress, spike, soak; standard Gatling assertion thresholds.
9. **`Security`** — operation or global security schemes with type, in, name.
10. **`Parameters`** — table: name, in, required, type (`MAX_SCHEMA_DEPTH = 8`).
11. **`Request Body`** — per media-type schema block with full composition support: `allOf`/`oneOf`/`anyOf`/`not`, discriminator, `[required]` field markers, leaf constraints (min/max/pattern/length/nullable/enum/format), array constraints, OAS 3.1 multi-type (`string|null`) via reflection.
12. **`Responses`** — per status code: description, content-type, schema block (same full rendering as request body).
13. **`Callbacks`** — listed when the operation defines callback entries.

## User Interaction Flow

1. Run generator from repo root.
2. Open one generated prompt from `generated-copilot-gatling-prompts/`.
3. In Copilot chat for your Karate/Gatling project, provide:
   - prompt markdown path,
   - feature folder path,
   - feeder data folder path,
   - Scala simulation folder path,
   - Swagger/OpenAPI path for contract fallback.
4. Ask Copilot to generate/update all three artifacts for that endpoint.
5. If arg 3 is `false`, keep generation positive-only unless you explicitly request negative scenarios.

