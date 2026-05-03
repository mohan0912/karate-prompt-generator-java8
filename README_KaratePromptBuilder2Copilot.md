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

