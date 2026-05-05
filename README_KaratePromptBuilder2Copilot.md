# KaratePromptBuilder2Copilot

Generates one markdown instruction file per OpenAPI endpoint for Copilot/Claude Sonnet to create Karate API test cases.

## What It Does

- Parses OpenAPI using `OpenAPIV3Parser` (no `SwaggerValidator` usage).
- Uses parser options:
  - `setResolve(true)`
  - `setResolveFully(true)`
  - `setFlatten(true)`
  - `setResolveCombinators(true)`
- Generates separate endpoint markdown files under `generated-copilot-prompts/` (or custom output path).
- Handles simple to complex schemas including `$ref`, `allOf`, `oneOf`, `anyOf`, `not`, discriminator metadata, and object/array constraints.
- Renders parameter serialization hints (`style`, `explode`, `allowReserved`) and supports parameter schemas defined via `content`.
- Includes response headers, response links, media examples, callbacks, and OpenAPI webhooks in generated prompts.
- Adds operation/global security requirement details from `components/securitySchemes`.
- Surfaces OAS 3.1-style keywords from schema extensions (e.g., `const`, `if/then/else`, `dependentRequired`, `unevaluated*`).
- Includes instructions to:
  - inspect existing Karate framework/tests first,
  - add new test cases into current project structure,
  - consume user-provided paths for feature/config/runner/data folders,
  - incorporate manual business-rule scenarios,
  - re-check Swagger when details are missing.

## What Each Generated Prompt Includes

Each `.md` file produced per endpoint contains these sections (in order):

1. **`Feature Parity Snapshot`** — checklist of parsed capabilities (security, parameters, schema composition, etc.).
2. **`Operation Metadata`** — tags, deprecated flag, external docs, `x-` extensions (omitted when none present).
3. **`Swagger Source`** — embedded OpenAPI path for Copilot to fall back to when prompt details are insufficient.
4. **`Instructions for Copilot Agent (Claude Sonnet)`** — user-provided paths block, example chat bundle, 6 generation rules, target endpoint context.
5. **`API Information`** — title, version, description, terms of service, contact (name/email/url), license (name/url), external docs URL from the OpenAPI `info` object.
6. **`Server Details`** — operation-level → path-level → global servers with variable names.
7. **`Components PathItems`** — listed only when the spec defines `components/pathItems` (OAS 3.1).
8. **`Component Schema Summary`** — schemas referenced by this operation (parameters, body, responses).
9. **`Security`** — operation or global security schemes with type, in, name, bearerFormat, OAuth flows flag.
10. **`Parameters`** — table with name, in, required, type, serialization hints (`style`, `explode`, `allowReserved`), and inline schema block.
11. **`Request Body`** — per media-type schema block, encoding details, named examples.
12. **`Responses`** — per status code: description, content-type schema, headers (with schema), links (with operationId/operationRef/parameter mapping), named examples.
13. **`Top-Level Header Summary`** — present when any response code defines response headers.
14. **`Top-Level Link Summary`** — present when any response code defines response links.
15. **`Callbacks`** — listed when the operation defines callback entries.
16. **`Webhook Notes`** — appended only for webhook operations; instructs inbound receiver + payload validation scenarios.
17. **`Example Data Hints`** — up to 12 key field names collected from referenced schemas.
18. **`Test Design Intelligence`** — 6 scenario groups: happy path, negative, security, edge, advanced HTTP, SLA/performance; plus model-aware hints and cross-operation hint.
19. **`Manual Business Rule Scenarios (User Editable)`** — editable markdown table (BR-01 example row), auto-injected external file content when arg 3 is provided, 4-point merge reminder.
20. **`Copilot Output Checklist`** — final generation constraints (deterministic data-driven scenarios, reuse auth/util flows, schema assertions).

**Schema rendering** (used inside parameters, request body, responses, callbacks):
- `MAX_SCHEMA_DEPTH = 10` (recursive guard).
- Resolves `$ref` (cycle-safe via `seenRefs` set).
- Renders `allOf`/`oneOf`/`anyOf`/`not` composition with indexed variants.
- Shows `discriminator.propertyName` and `discriminator.mapping`.
- Renders object properties with `[required]` markers, leaf constraints (min, max, pattern, length, multipleOf, exclusiveMin/Max, nullable), array constraints (minItems, maxItems, uniqueItems), object constraints (minProperties, maxProperties), `additionalProperties`, and OAS 3.1 extension keywords (`const`, `if/then/else`, `dependentRequired`, `unevaluatedProperties`, etc.).
- **OAS 3.1 multi-type arrays** (`type: ["string","null"]`) detected via reflection on `getTypes()` — rendered as `string|null`.
- **Named examples** — `$ref` entries resolved from `components/examples` before rendering value.

## Run

```powershell
mvn -q -DskipTests compile
mvn -q -DskipTests exec:java "-Dexec.mainClass=KaratePromptBuilder2Copilot"
```

## Optional Arguments

```powershell
mvn -q -DskipTests exec:java "-Dexec.mainClass=KaratePromptBuilder2Copilot" "-Dexec.args=src/main/resources/openapi.yaml generated-copilot-prompts-custom"
```

- Arg 1: OpenAPI yaml path
- Arg 2: Output directory

Optional with external business rules file:

```powershell
mvn -q -DskipTests exec:java "-Dexec.mainClass=KaratePromptBuilder2Copilot" "-Dexec.args=src/main/resources/openapi.yaml generated-copilot-prompts-custom docs/business-rules.txt"
```

- Arg 3 (optional): Business rules text file path to auto-inject into generated prompts

## User Interaction Steps (`KaratePromptBuilder2Copilot.java`)

Use `src/main/java/KaratePromptBuilder2Copilot.java` as the generator entry point.

1. Go to project root in PowerShell.
2. Run compile + generator.
3. Open one generated prompt from `generated-copilot-prompts/`.
4. In Copilot chat for your Karate repo, provide:
   - generated prompt file path,
   - feature folder path,
   - `karate-config.js` path,
   - JUnit runner path,
   - test data folder path,
   - Swagger/OpenAPI spec path used for contract fallback (example: `src/main/resources/openapi.yaml`).

   Example chat bundle:

   ```text
   Prompt file path: generated-copilot-prompts/POST_users_createUser.md
   Feature folder path: C:/work/karate-project/src/test/java/features
   karate-config.js path: C:/work/karate-project/src/test/java/karate-config.js
   JUnit runner path: C:/work/karate-project/src/test/java/runner/KarateRunner.java
   Test data folder path: C:/work/karate-project/src/test/resources/data
   Swagger/OpenAPI spec path: src/main/resources/openapi.yaml
   ```
5. Provide business rules using any (or all) of these options:
   - update `Manual Business Rule Scenarios` table in generated markdown,
   - type additional business rules directly in Copilot chat,
   - pass a business-rules text file path as optional arg 3 so rules are auto-injected.
6. Ask Copilot to generate/update the endpoint `.feature` using that prompt and your project paths.
7. Run your Karate/JUnit suite and iterate.

```powershell
Set-Location "C:\Users\hp\Downloads\karate-prompt-generator-java8"
mvn -q -DskipTests compile
mvn -q -DskipTests exec:java "-Dexec.mainClass=KaratePromptBuilder2Copilot"
```

