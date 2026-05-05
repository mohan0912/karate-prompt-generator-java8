# KaratePromptBuilder2Copilot Utility

`KaratePromptBuilder2Copilot` parses an OpenAPI spec and generates one endpoint-level Markdown prompt per operation for Copilot/Claude Sonnet to produce Karate API tests.

Primary class:
- `src/main/java/KaratePromptBuilder2Copilot.java`

## What This Tool Does

- Parses OpenAPI using `OpenAPIV3Parser` (no `SwaggerValidator` dependency).
- Uses parser options:
  - `setResolve(true)`
  - `setResolveFully(true)`
  - `setFlatten(true)`
  - `setResolveCombinators(true)`
- Generates separate `.md` files for each path operation and webhook operation.
- Embeds an explicit `Swagger Source` section in each generated `.md` with the source OpenAPI path for fallback contract checks.
- Adds Copilot instructions to:
  - inspect existing Karate framework/tests,
  - add new tests without breaking existing files,
  - use user-provided project paths,
  - consult Swagger if details are missing.

## Supported Extraction Scope

- Operation basics: method, path, operationId, summary, description.
- API/server/components orchestration:
  - API information and server resolution,
  - components path-items summary,
  - component schema summary and example-data hints.
- Operation metadata: deprecated, tags, externalDocs, `x-*` operation extensions.
- Security requirements and security scheme details.
- Parameters:
  - path/query/header/cookie,
  - schema from `schema` or `content`,
  - serialization details (`style`, `explode`, `allowReserved`).
- Request body:
  - media types, schema, named examples,
  - encoding details (`multipart` / `form-urlencoded`),
  - media `x-*` extensions.
- Responses:
  - media schema + examples,
  - headers,
  - links (`operationId`, `operationRef`, parameter mapping).
- Callbacks and webhooks.
- Schema depth:
  - `$ref`, `allOf`, `oneOf`, `anyOf`, `not`, discriminator,
  - required fields, enum, formats,
  - array/object/leaf constraints,
  - `additionalProperties`, schema `x-*` extensions,
  - selected OAS 3.1-style keywords via extensions (`const`, `if/then/else`, etc.).
- Test-design intelligence guidance:
  - happy path, negative, security, edge, advanced HTTP, and basic performance scenario groups.

## Output

Default output directory:
- `generated-copilot-prompts/`

Filename format:
- `<METHOD>_<PATH>_<OPERATIONID>.md`
- sanitized for Windows-invalid file characters.

## How To Run

From workspace root:

```powershell
Set-Location "C:\Users\hp\Downloads\karate-prompt-generator-java8"
mvn -q -DskipTests compile
mvn -q -DskipTests org.codehaus.mojo:exec-maven-plugin:3.1.0:java "-Dexec.mainClass=KaratePromptBuilder2Copilot"
```

Run with custom input and output paths:

```powershell
Set-Location "C:\Users\hp\Downloads\karate-prompt-generator-java8"
mvn -q -DskipTests org.codehaus.mojo:exec-maven-plugin:3.1.0:java "-Dexec.mainClass=KaratePromptBuilder2Copilot" "-Dexec.args=src/main/resources/openapi.yaml generated-copilot-prompts-custom"
```

Args:
1. OpenAPI file path
2. Output folder path

Optional arg:
3. Business rules text file path (auto-injected into generated prompts)

Example with optional arg 3:

```powershell
Set-Location "C:\Users\hp\Downloads\karate-prompt-generator-java8"
mvn -q -DskipTests org.codehaus.mojo:exec-maven-plugin:3.1.0:java "-Dexec.mainClass=KaratePromptBuilder2Copilot" "-Dexec.args=src/main/resources/openapi.yaml generated-copilot-prompts-custom docs/business-rules.txt"
```

## End-User Workflow

1. Run generator to create endpoint markdown prompts.
2. Open your Karate project.
3. In Copilot chat, provide:
   - generated prompt file path,
   - feature folder path,
   - `karate-config.js` path,
   - JUnit runner file path,
   - test data folder path,
   - Swagger/OpenAPI spec path used for contract fallback (example: `src/main/resources/openapi.yaml`).
4. Example chat bundle:

   ```text
   Prompt file path: generated-copilot-prompts/POST_users_createUser.md
   Feature folder path: C:/work/karate-project/src/test/java/features
   karate-config.js path: C:/work/karate-project/src/test/java/karate-config.js
   JUnit runner file path: C:/work/karate-project/src/test/java/runner/KarateRunner.java
   Test data folder path: C:/work/karate-project/src/test/resources/data
   Swagger/OpenAPI spec path: src/main/resources/openapi.yaml
   ```
5. Provide business rules using any (or all) channels:
   - update `Manual Business Rule Scenarios` table in generated markdown,
   - add business-rule details directly in chat,
   - pass optional arg 3 with a business-rules text file path for auto-injection.
6. Ask Copilot to generate/update Karate `.feature` tests for that endpoint.
7. Execute your Karate/JUnit suite and refine scenarios if needed.

## Feature Parity Snapshot

Quick checklist vs `src/main/java/KaratePromptBuilder2.java`:

- [x] Operation-level parsing and per-endpoint markdown output
- [x] Security / parameters / request-body / responses / callbacks / webhooks
- [x] Complex schema composition (`allOf` / `oneOf` / `anyOf` / `not` / discriminator)
- [x] API/server/components summaries and example-data hints
- [x] Swagger source path embedded in prompt for fallback contract checks
- [~] Enterprise test-intelligence depth (present, but still lighter than full builder)
- [ ] Full enterprise snippet catalog parity from `KaratePromptBuilder2.java` (intentionally not 1:1)

When strict enterprise coverage is required, use `KaratePromptBuilder2.java` prompts as baseline and `KaratePromptBuilder2Copilot.java` for focused Copilot workflows.

## Notes

- This utility is optimized for prompt generation (not direct `.feature` generation).
- `KaratePromptBuilder2.java` remains the more exhaustive enterprise-style prompt generator; `KaratePromptBuilder2Copilot.java` is the focused Copilot-oriented variant.

## Karate-Gatling Variant

For Karate + Gatling artifact prompts, use:

- `src/main/java/KarateGatlingPromptBuilder2Copilot.java`

It generates per-endpoint markdown prompts that ask Copilot to produce:

- Karate feature file
- feeder CSV data file
- Gatling Scala simulation file

Run:

```powershell
Set-Location "C:\Users\hp\Downloads\karate-prompt-generator-java8"
mvn -q -DskipTests "-Dfile.encoding=UTF-8" org.codehaus.mojo:exec-maven-plugin:3.1.0:java "-Dexec.mainClass=KarateGatlingPromptBuilder2Copilot"
```

Optional args:

```powershell
Set-Location "C:\Users\hp\Downloads\karate-prompt-generator-java8"
mvn -q -DskipTests "-Dfile.encoding=UTF-8" org.codehaus.mojo:exec-maven-plugin:3.1.0:java "-Dexec.mainClass=KarateGatlingPromptBuilder2Copilot" "-Dexec.args=src/main/resources/openapi.yaml generated-copilot-gatling-prompts true"
```

