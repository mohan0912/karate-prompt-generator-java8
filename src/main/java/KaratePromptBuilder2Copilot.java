import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.callbacks.Callback;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.links.Link;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lightweight per-endpoint prompt generator for Copilot/Claude Sonnet.
 * This class parses OpenAPI directly via OpenAPIV3Parser and writes one markdown
 * prompt per endpoint to help generate Karate API test automation.
 */
public class KaratePromptBuilder2Copilot {

    private static final String DEFAULT_INPUT_YAML_PATH = "src/main/resources/openapi.yaml";
    private static final String DEFAULT_OUTPUT_DIR = "generated-copilot-prompts";
    private static final int MAX_SCHEMA_DEPTH = 20;

    public static void main(String[] args) {
        String inputYamlPath = args != null && args.length > 0 && args[0] != null && !args[0].trim().isEmpty()
                ? args[0].trim()
                : DEFAULT_INPUT_YAML_PATH;
        String outputDir = args != null && args.length > 1 && args[1] != null && !args[1].trim().isEmpty()
                ? args[1].trim()
                : DEFAULT_OUTPUT_DIR;
        String businessRulesFilePath = args != null && args.length > 2 && args[2] != null && !args[2].trim().isEmpty()
                ? args[2].trim()
                : null;
        String businessRulesFromFile = loadBusinessRulesFromFile(businessRulesFilePath);

        ParseOptions options = new ParseOptions();
        options.setResolve(true);
        options.setResolveFully(true);
        options.setFlatten(true);
        options.setResolveCombinators(true); // important for allOf/oneOf/anyOf

        SwaggerParseResult result =
                new OpenAPIV3Parser().readLocation(inputYamlPath, null, options);

        if (result.getMessages() != null) {
            result.getMessages().forEach(System.out::println);
        }

        OpenAPI openAPI = result.getOpenAPI();

        if (openAPI == null || openAPI.getPaths() == null) {
            throw new RuntimeException("Invalid OpenAPI spec");
        }

        Map<String, Schema<?>> schemaMap = getSchemaMap(openAPI);

        int success = 0;
        int failed = 0;

        for (Map.Entry<String, PathItem> pathEntry : openAPI.getPaths().entrySet()) {
            String endpointPath = pathEntry.getKey();
            PathItem pathItem = pathEntry.getValue();

            for (Map.Entry<PathItem.HttpMethod, Operation> operationEntry : pathItem.readOperationsMap().entrySet()) {
                PathItem.HttpMethod method = operationEntry.getKey();
                Operation operation = operationEntry.getValue();

                try {
                    String markdown = buildPrompt(openAPI, schemaMap, endpointPath, method.name(), pathItem,
                            operation, inputYamlPath, false, businessRulesFilePath, businessRulesFromFile);
                    savePromptFile(outputDir, endpointPath, method.name(), operation, markdown);
                    success++;
                } catch (Exception ex) {
                    failed++;
                    System.err.println("Failed to generate prompt for " + method + " " + endpointPath + ": " + ex.getMessage());
                }
            }
        }

        if (openAPI.getWebhooks() != null) {
            for (Map.Entry<String, PathItem> webhookEntry : openAPI.getWebhooks().entrySet()) {
                String webhookName = webhookEntry.getKey();
                PathItem webhookPathItem = webhookEntry.getValue();
                for (Map.Entry<PathItem.HttpMethod, Operation> opEntry : webhookPathItem.readOperationsMap().entrySet()) {
                    PathItem.HttpMethod method = opEntry.getKey();
                    Operation operation = opEntry.getValue();
                    try {
                        String pseudoPath = "webhook:" + webhookName;
                        String markdown = buildPrompt(openAPI, schemaMap, pseudoPath, method.name(), webhookPathItem,
                                operation, inputYamlPath, true, businessRulesFilePath, businessRulesFromFile);
                        savePromptFile(outputDir, pseudoPath, method.name(), operation, markdown);
                        success++;
                    } catch (Exception ex) {
                        failed++;
                        System.err.println("Failed to generate webhook prompt for " + method + " " + webhookName
                                + ": " + ex.getMessage());
                    }
                }
            }
        }

        System.out.println("Prompt generation complete. Success=" + success + ", Failed=" + failed);
    }

    private static String buildPrompt(OpenAPI openAPI,
                                      Map<String, Schema<?>> schemaMap,
                                      String endpointPath,
                                      String method,
                                      PathItem pathItem,
                                      Operation operation,
                                      String inputYamlPath,
                                      boolean isWebhook,
                                      String businessRulesFilePath,
                                      String businessRulesFromFile) {
        StringBuilder md = new StringBuilder();
        String operationId = safeOperationId(operation, method, endpointPath);

        md.append("# Copilot Prompt for Karate Test Generation\n\n");
        md.append("## Endpoint\n\n");
        md.append("- **Method:** `").append(method).append("`\n");
        md.append("- **Path:** `").append(endpointPath).append("`\n");
        md.append("- **OperationId:** `").append(operationId).append("`\n");
        md.append("- **Summary:** ").append(valueOrFallback(operation.getSummary(), "(not provided)")).append("\n");
        md.append("- **Description:** ").append(valueOrFallback(operation.getDescription(), "(not provided)")).append("\n\n");
        if (isWebhook) {
            md.append("- **Webhook Operation:** `true`\n\n");
        }
        appendParitySnapshot(md);
        appendOperationMetadata(md, operation);
        appendSwaggerSource(md, inputYamlPath);

        appendCopilotExecutionInstructions(md, inputYamlPath, operationId, method, endpointPath, businessRulesFilePath);
        appendApiInfo(md, openAPI);
        appendServerDetails(md, openAPI, pathItem, operation);
        appendComponentsPathItems(md, openAPI);
        appendComponentSchemaSummary(md, openAPI, schemaMap, operation);
        appendEndpointDetails(md, openAPI, schemaMap, pathItem, operation, isWebhook);
        appendExampleDataHints(md, openAPI, schemaMap, operation);
        appendTestInstructions(md, openAPI, schemaMap, endpointPath, method, operation, isWebhook, pathItem, inputYamlPath);
        appendManualBusinessRulesTemplate(md, businessRulesFilePath, businessRulesFromFile);
        appendGenerationChecklist(md, operationId, method, endpointPath);

        return md.toString();
    }

    private static void appendParitySnapshot(StringBuilder md) {
        md.append("## Feature Parity Snapshot\n\n");
        md.append("- [x] Operation-level parsing and per-endpoint markdown output\n");
        md.append("- [x] Security / parameters / request-body / responses / callbacks / webhooks\n");
        md.append("- [x] Complex schema composition (`allOf` / `oneOf` / `anyOf` / `not` / discriminator)\n");
        md.append("- [x] API/server/components summaries and example-data hints\n");
        md.append("- [x] Swagger source path embedded for fallback contract checks\n");
        md.append("- [~] Enterprise test-intelligence depth (present, but lighter than full builder)\n");
        md.append("- [ ] Full enterprise snippet catalog parity from `KaratePromptBuilder2.java` (intentionally not 1:1)\n\n");
    }

    private static void appendCopilotExecutionInstructions(StringBuilder md,
                                                           String inputYamlPath,
                                                           String operationId,
                                                           String method,
                                                           String endpointPath,
                                                           String businessRulesFilePath) {
        md.append("## Instructions for Copilot Agent (Claude Sonnet)\n\n");
        md.append("Use this file as the source prompt and generate or update Karate test cases for this endpoint.\n\n");
        md.append("### User-Provided Paths (fill in chat before generation)\n\n");
        md.append("- Prompt file path: `").append("<path-to-this-md-file>").append("`\n");
        md.append("- Feature folder path: `").append("<karate-project>/src/test/java/features").append("`\n");
        md.append("- `karate-config.js` path: `").append("<karate-project>/src/test/java/karate-config.js").append("`\n");
        md.append("- JUnit runner file path: `").append("<karate-project>/src/test/java/.../KarateRunner.java").append("`\n");
        md.append("- Data folder path: `").append("<karate-project>/src/test/resources/data").append("`\n\n");
        md.append("- Swagger/OpenAPI path: `").append(inputYamlPath).append("`\n");
        md.append("- Business rules text file path (optional): `")
                .append(businessRulesFilePath == null ? "<optional-path-to-business-rules.txt>" : businessRulesFilePath)
                .append("`\n\n");

        md.append("### Example Chat Input Bundle\n\n");
        md.append("```text\n");
        md.append("Prompt file path: generated-copilot-prompts/POST_users_createUser.md\n");
        md.append("Feature folder path: C:/work/karate-project/src/test/java/features\n");
        md.append("karate-config.js path: C:/work/karate-project/src/test/java/karate-config.js\n");
        md.append("JUnit runner file path: C:/work/karate-project/src/test/java/runner/KarateRunner.java\n");
        md.append("Data folder path: C:/work/karate-project/src/test/resources/data\n");
        md.append("Swagger/OpenAPI path: ").append(inputYamlPath).append("\n");
        md.append("Business rules text file path (optional): C:/work/karate-project/docs/business-rules.txt\n");
        md.append("```\n\n");

        md.append("### Generation Rules\n\n");
        md.append("1. Inspect the existing Karate framework and current test files first; then add new scenarios without breaking existing tests.\n");
        md.append("2. Reuse existing `Background`, common auth utilities, shared headers, and helper features when available.\n");
        md.append("3. Create or update a feature for this endpoint with tags including `@").append(operationId).append("` and method tag `@").append(method.toLowerCase()).append("`.\n");
        md.append("4. Include positive, negative, validation, and business-rule scenarios using all available user inputs: markdown table, chat-window notes, and optional external business-rules text file.\n");
        md.append("5. If details are missing or ambiguous, inspect Swagger/OpenAPI source path provided by user (default: `").append(inputYamlPath).append("`) and derive the correct contract from there.\n");
        md.append("6. If contract and existing tests conflict, keep existing project conventions and document assumptions in comments.\n\n");

        md.append("### Target Endpoint Context\n\n");
        md.append("- Endpoint: `").append(method).append(" ").append(endpointPath).append("`\n");
        md.append("- Expected feature file name (suggestion): `").append(operationId).append(".feature`\n\n");
    }

    private static void appendEndpointDetails(StringBuilder md,
                                              OpenAPI openAPI,
                                              Map<String, Schema<?>> schemaMap,
                                              PathItem pathItem,
                                              Operation operation,
                                              boolean isWebhook) {
        appendSecurityRequirements(md, openAPI, operation);
        appendParameters(md, openAPI, pathItem, operation);
        appendRequestBody(md, openAPI, schemaMap, operation);
        appendResponses(md, openAPI, schemaMap, operation);
        appendHeadersSummary(md, openAPI, operation);
        appendLinksSummary(md, openAPI, operation);
        appendCallbacks(md, openAPI, schemaMap, operation);
        if (isWebhook) {
            md.append("## Webhook Notes\n\n");
            md.append("- This operation is defined under OpenAPI `webhooks`.\n");
            md.append("- Generate inbound webhook receiver tests and payload validation scenarios.\n\n");
        }
    }

    private static void appendSwaggerSource(StringBuilder md, String inputYamlPath) {
        md.append("## Swagger Source\n\n");
        md.append("- Source OpenAPI path: `").append(inputYamlPath).append("`\n");
        md.append("- If any endpoint detail is missing/ambiguous in this prompt, re-open this file and derive the contract from source Swagger before generating tests.\n\n");
    }

    private static void appendApiInfo(StringBuilder md, OpenAPI openAPI) {
        if (openAPI == null || openAPI.getInfo() == null) {
            return;
        }
        io.swagger.v3.oas.models.info.Info info = openAPI.getInfo();
        md.append("## API Information\n\n");
        md.append("- Title: ").append(valueOrFallback(info.getTitle(), "(not provided)")).append("\n");
        md.append("- Version: ").append(valueOrFallback(info.getVersion(), "(not provided)")).append("\n");
        if (info.getDescription() != null) {
            md.append("- Description: ").append(sanitizeInline(info.getDescription())).append("\n");
        }
        if (info.getTermsOfService() != null) {
            md.append("- Terms of Service: `").append(info.getTermsOfService()).append("`\n");
        }
        if (info.getContact() != null) {
            io.swagger.v3.oas.models.info.Contact contact = info.getContact();
            List<String> contactParts = new ArrayList<>();
            if (contact.getName() != null) contactParts.add(contact.getName());
            if (contact.getEmail() != null) contactParts.add("<" + contact.getEmail() + ">");
            if (contact.getUrl() != null) contactParts.add(contact.getUrl());
            if (!contactParts.isEmpty()) {
                md.append("- Contact: ").append(String.join(" ", contactParts)).append("\n");
            }
        }
        if (info.getLicense() != null) {
            io.swagger.v3.oas.models.info.License license = info.getLicense();
            md.append("- License: ").append(valueOrFallback(license.getName(), "(not provided)"));
            if (license.getUrl() != null) {
                md.append(" (").append(license.getUrl()).append(")");
            }
            md.append("\n");
        }
        if (openAPI.getExternalDocs() != null && openAPI.getExternalDocs().getUrl() != null) {
            md.append("- API External Docs: `").append(openAPI.getExternalDocs().getUrl()).append("`\n");
        }
        md.append("\n");
    }

    private static void appendServerDetails(StringBuilder md,
                                            OpenAPI openAPI,
                                            PathItem pathItem,
                                            Operation operation) {
        List<io.swagger.v3.oas.models.servers.Server> servers = new ArrayList<>();
        if (operation != null && operation.getServers() != null && !operation.getServers().isEmpty()) {
            servers.addAll(operation.getServers());
        } else if (pathItem != null && pathItem.getServers() != null && !pathItem.getServers().isEmpty()) {
            servers.addAll(pathItem.getServers());
        } else if (openAPI != null && openAPI.getServers() != null && !openAPI.getServers().isEmpty()) {
            servers.addAll(openAPI.getServers());
        }
        if (servers.isEmpty()) {
            return;
        }
        md.append("## Server Details\n\n");
        for (io.swagger.v3.oas.models.servers.Server server : servers) {
            md.append("- `").append(valueOrFallback(server.getUrl(), "/")).append("`\n");
            if (server.getVariables() != null && !server.getVariables().isEmpty()) {
                md.append("  - variables: ").append(server.getVariables().keySet()).append("\n");
            }
        }
        md.append("\n");
    }

    private static void appendComponentsPathItems(StringBuilder md, OpenAPI openAPI) {
        if (openAPI == null || openAPI.getComponents() == null) {
            return;
        }
        try {
            Object pathItemsObj = openAPI.getComponents().getClass().getMethod("getPathItems")
                    .invoke(openAPI.getComponents());
            if (!(pathItemsObj instanceof Map) || ((Map<?, ?>) pathItemsObj).isEmpty()) {
                return;
            }
            md.append("## Components PathItems\n\n");
            Map<?, ?> pathItems = (Map<?, ?>) pathItemsObj;
            for (Map.Entry<?, ?> e : pathItems.entrySet()) {
                md.append("- `").append(String.valueOf(e.getKey())).append("`\n");
            }
            md.append("\n");
        } catch (Exception ignored) {
            // components/pathItems not available in this parser/runtime
        }
    }

    private static void appendComponentSchemaSummary(StringBuilder md,
                                                     OpenAPI openAPI,
                                                     Map<String, Schema<?>> schemaMap,
                                                     Operation operation) {
        if (schemaMap == null || schemaMap.isEmpty()) {
            return;
        }
        Set<String> touched = new LinkedHashSet<>();
        collectSchemaRefsFromOperation(openAPI, operation, touched);
        if (touched.isEmpty()) {
            return;
        }
        md.append("## Component Schema Summary\n\n");
        for (String name : touched) {
            Schema<?> s = schemaMap.get(name);
            md.append("- `").append(name).append("` : `")
                    .append(s == null ? "unresolved" : schemaType(s))
                    .append("`\n");
        }
        md.append("\n");
    }

    private static void appendExampleDataHints(StringBuilder md,
                                               OpenAPI openAPI,
                                               Map<String, Schema<?>> schemaMap,
                                               Operation operation) {
        Set<String> fields = new LinkedHashSet<>();
        collectLikelyDataFields(openAPI, schemaMap, operation, fields);
        if (fields.isEmpty()) {
            return;
        }
        md.append("## Example Data Hints\n\n");
        md.append("Use realistic test data for fields: `").append(fields).append("`\n");
        md.append("Prefer stable deterministic values for CI execution and include boundary negatives where applicable.\n\n");
    }

    private static void appendTestInstructions(StringBuilder md,
                                               OpenAPI openAPI,
                                               Map<String, Schema<?>> schemaMap,
                                               String endpointPath,
                                               String method,
                                               Operation operation,
                                               boolean isWebhook,
                                               PathItem pathItem,
                                               String inputYamlPath) {
        md.append("## Test Design Intelligence\n\n");
        md.append("Generate an enterprise-grade Karate suite for `").append(method).append(" ")
                .append(endpointPath).append("` with these scenario groups:\n\n");
        md.append("1. Happy path: minimal valid payload + full payload + expected 2xx variants.\n");
        md.append("2. Negative path: 400/401/403/404/405/409/415/422/429/500/503 as applicable.\n");
        md.append("3. Security path: auth failures, missing scopes, invalid token format, forbidden access.\n");
        md.append("4. Edge path: nulls, type mismatch, boundary lengths/ranges, enum violations, missing required fields.\n");
        md.append("5. Advanced HTTP: idempotency, retries, conditional headers, pagination, content negotiation.\n");
        md.append("6. Performance/basic SLA: assert response time threshold and deterministic retries.\n\n");

        if (isWebhook) {
            md.append("Webhook-specific: stand up receiver/mock, wait for callback, validate payload and status handling.\n\n");
        }

        if (operation != null && Boolean.TRUE.equals(operation.getDeprecated())) {
            md.append("Deprecated operation handling: include compatibility checks and deprecation-header assertions if present.\n\n");
        }

        md.append("Always re-check source Swagger at `").append(inputYamlPath)
                .append("` for any missing details before finalizing generated tests.\n\n");

        Set<String> modelHints = new LinkedHashSet<>();
        collectLikelyDataFields(openAPI, schemaMap, operation, modelHints);
        if (!modelHints.isEmpty()) {
            md.append("Model-aware hints: include assertions for key fields `").append(modelHints).append("`.\n\n");
        }

        if (pathItem != null && pathItem.readOperationsMap() != null && pathItem.readOperationsMap().size() > 1) {
            md.append("Cross-operation hint: this path has multiple HTTP methods; add consistency and state-transition checks where relevant.\n\n");
        }
    }

    private static void appendHeadersSummary(StringBuilder md, OpenAPI openAPI, Operation operation) {
        boolean hasHeaders = false;
        if (operation != null && operation.getResponses() != null) {
            for (ApiResponse r : operation.getResponses().values()) {
                ApiResponse resolved = resolveResponse(openAPI, r);
                if (resolved.getHeaders() != null && !resolved.getHeaders().isEmpty()) {
                    hasHeaders = true;
                    break;
                }
            }
        }
        if (!hasHeaders) return;
        md.append("## Top-Level Header Summary\n\n");
        md.append("Response headers are defined for one or more status codes; generate explicit header assertions in Karate scenarios.\n\n");
    }

    private static void appendLinksSummary(StringBuilder md, OpenAPI openAPI, Operation operation) {
        boolean hasLinks = false;
        if (operation != null && operation.getResponses() != null) {
            for (ApiResponse r : operation.getResponses().values()) {
                ApiResponse resolved = resolveResponse(openAPI, r);
                if (resolved.getLinks() != null && !resolved.getLinks().isEmpty()) {
                    hasLinks = true;
                    break;
                }
            }
        }
        if (!hasLinks) return;
        md.append("## Top-Level Link Summary\n\n");
        md.append("Response links exist; add chained API validations using returned IDs/locations and linked operations.\n\n");
    }

    private static void collectSchemaRefsFromOperation(OpenAPI openAPI,
                                                       Operation operation,
                                                       Set<String> refs) {
        if (operation == null) return;
        if (operation.getParameters() != null) {
            for (Parameter p : operation.getParameters()) {
                Parameter rp = resolveParameter(openAPI, p);
                collectSchemaRefs(extractParameterSchema(rp), refs, new LinkedHashSet<String>());
            }
        }
        RequestBody rb = resolveRequestBody(openAPI, operation.getRequestBody());
        if (rb != null && rb.getContent() != null) {
            for (MediaType m : rb.getContent().values()) {
                if (m != null) collectSchemaRefs(m.getSchema(), refs, new LinkedHashSet<String>());
            }
        }
        if (operation.getResponses() != null) {
            for (ApiResponse r : operation.getResponses().values()) {
                ApiResponse rr = resolveResponse(openAPI, r);
                if (rr.getContent() != null) {
                    for (MediaType m : rr.getContent().values()) {
                        if (m != null) collectSchemaRefs(m.getSchema(), refs, new LinkedHashSet<String>());
                    }
                }
            }
        }
    }

    private static void collectSchemaRefs(Schema<?> schema,
                                          Set<String> refs,
                                          Set<String> visited) {
        if (schema == null) return;
        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (visited.contains(ref)) return;
            visited.add(ref);
            refs.add(ref);
        }
        for (Schema<?> p : getSchemaProperties(schema).values()) {
            collectSchemaRefs(p, refs, visited);
        }
        if (schema.getItems() != null) collectSchemaRefs(schema.getItems(), refs, visited);
        if (schema.getAllOf() != null) for (Schema<?> s : schema.getAllOf()) collectSchemaRefs(s, refs, visited);
        if (schema.getOneOf() != null) for (Schema<?> s : schema.getOneOf()) collectSchemaRefs(s, refs, visited);
        if (schema.getAnyOf() != null) for (Schema<?> s : schema.getAnyOf()) collectSchemaRefs(s, refs, visited);
        if (schema.getNot() != null) collectSchemaRefs(schema.getNot(), refs, visited);
    }

    private static void collectLikelyDataFields(OpenAPI openAPI,
                                                Map<String, Schema<?>> schemaMap,
                                                Operation operation,
                                                Set<String> fields) {
        Set<String> refs = new LinkedHashSet<>();
        collectSchemaRefsFromOperation(openAPI, operation, refs);
        for (String ref : refs) {
            Schema<?> s = schemaMap.get(ref);
            if (s == null) continue;
            for (String k : getSchemaProperties(s).keySet()) {
                if (fields.size() >= 12) return;
                fields.add(k);
            }
        }
    }

    private static void appendParameters(StringBuilder md,
                                         OpenAPI openAPI,
                                         PathItem pathItem,
                                         Operation operation) {
        List<Parameter> allParams = new ArrayList<>();
        if (pathItem != null && pathItem.getParameters() != null) {
            for (Parameter p : pathItem.getParameters()) {
                Parameter resolved = resolveParameter(openAPI, p);
                if (resolved != null) {
                    allParams.add(resolved);
                }
            }
        }
        if (operation.getParameters() != null) {
            for (Parameter p : operation.getParameters()) {
                Parameter resolved = resolveParameter(openAPI, p);
                if (resolved != null) {
                    allParams.add(resolved);
                }
            }
        }

        md.append("## Parameters\n\n");
        if (allParams.isEmpty()) {
            md.append("No path/query/header/cookie parameters defined.\n\n");
            return;
        }

        md.append("| Name | In | Required | Type | Notes |\n");
        md.append("|---|---|---|---|---|\n");
        for (Parameter p : dedupeParameters(allParams)) {
            Schema<?> schema = extractParameterSchema(p);
            String type = schemaType(schema);
            md.append("| `").append(valueOrFallback(p.getName(), "-")).append("` | `")
                    .append(valueOrFallback(p.getIn(), "-")).append("` | ")
                    .append(Boolean.TRUE.equals(p.getRequired()) ? "Yes" : "No").append(" | `")
                    .append(type).append("` | ")
                    .append(valueOrFallback(sanitizeInline(p.getDescription()), "-")).append(" |\n");

            if (schema != null) {
                md.append("\n```text\n");
                renderSchema(md, schema, getSchemaMap(openAPI), 0, new LinkedHashSet<>());
                md.append("```\n\n");
            }

            if (p.getStyle() != null || p.getExplode() != null || p.getAllowReserved() != null) {
                md.append("- Serialization: style=`")
                        .append(p.getStyle() == null ? "default" : p.getStyle())
                        .append("`, explode=`")
                        .append(p.getExplode() == null ? "default" : p.getExplode())
                        .append("`, allowReserved=`")
                        .append(p.getAllowReserved() == null ? "false" : p.getAllowReserved())
                        .append("`\n\n");
            }
        }
        md.append("\n");
    }

    private static void appendRequestBody(StringBuilder md,
                                          OpenAPI openAPI,
                                          Map<String, Schema<?>> schemaMap,
                                          Operation operation) {
        md.append("## Request Body\n\n");
        RequestBody requestBody = resolveRequestBody(openAPI, operation.getRequestBody());
        if (requestBody == null) {
            md.append("No request body defined for this operation.\n\n");
            return;
        }

        md.append("- Required: ").append(Boolean.TRUE.equals(requestBody.getRequired()) ? "Yes" : "No").append("\n\n");

        Content content = requestBody.getContent();
        if (content == null || content.isEmpty()) {
            md.append("Request body exists but no media type schema is defined.\n\n");
            return;
        }

        for (Map.Entry<String, MediaType> entry : content.entrySet()) {
            String mediaType = entry.getKey();
            MediaType media = entry.getValue();
            md.append("### Media Type: `").append(mediaType).append("`\n\n");

            if (media == null || media.getSchema() == null) {
                md.append("No schema provided for this media type.\n\n");
                continue;
            }

            md.append("```text\n");
            Set<String> seenRefs = new LinkedHashSet<>();
            renderSchema(md, media.getSchema(), schemaMap, 0, seenRefs);
            md.append("```\n\n");

            appendRequestBodyEncodingDetails(md, media);
            appendExtensions(md, media.getExtensions(), "- media extension");
            appendMediaExamples(md, openAPI, media);
        }
    }

    private static void appendResponses(StringBuilder md,
                                        OpenAPI openAPI,
                                          Map<String, Schema<?>> schemaMap,
                                        Operation operation) {
        md.append("## Responses\n\n");

        ApiResponses responses = operation.getResponses();
        if (responses == null || responses.isEmpty()) {
            md.append("No response schemas defined.\n\n");
            return;
        }

        for (Map.Entry<String, ApiResponse> responseEntry : responses.entrySet()) {
            String code = responseEntry.getKey();
            ApiResponse response = resolveResponse(openAPI, responseEntry.getValue());

            md.append("### HTTP `").append(code).append("`\n\n");
            md.append("- Description: ").append(valueOrFallback(sanitizeInline(response.getDescription()), "(not provided)")).append("\n\n");

            Content content = response.getContent();
            if (content == null || content.isEmpty()) {
                md.append("No response body schema for this status code.\n\n");
            } else {
                for (Map.Entry<String, MediaType> mediaEntry : content.entrySet()) {
                    String mediaType = mediaEntry.getKey();
                    MediaType media = mediaEntry.getValue();
                    md.append("- Content-Type: `").append(mediaType).append("`\n");
                    if (media != null && media.getSchema() != null) {
                        md.append("\n```text\n");
                        Set<String> seenRefs = new LinkedHashSet<>();
                        renderSchema(md, media.getSchema(), schemaMap, 0, seenRefs);
                        md.append("```\n\n");
                        appendMediaExamples(md, openAPI, media);
                    } else {
                        md.append("  - No schema provided\n\n");
                    }
                }
            }

            if (response.getHeaders() != null && !response.getHeaders().isEmpty()) {
                md.append("- Headers:\n");
                for (Map.Entry<String, Header> headerEntry : response.getHeaders().entrySet()) {
                    Header header = resolveHeader(openAPI, headerEntry.getValue());
                    md.append("  - `").append(headerEntry.getKey()).append("` : ")
                            .append(valueOrFallback(sanitizeInline(header.getDescription()), "(no description)")).append("\n");
                    if (header.getSchema() != null) {
                        md.append("\n```text\n");
                        renderSchema(md, header.getSchema(), schemaMap, 0, new LinkedHashSet<>());
                        md.append("```\n\n");
                    }
                }
                md.append("\n");
            }

            if (response.getLinks() != null && !response.getLinks().isEmpty()) {
                md.append("- Links:\n");
                for (Map.Entry<String, Link> linkEntry : response.getLinks().entrySet()) {
                    Link link = resolveLink(openAPI, linkEntry.getValue());
                    md.append("  - `").append(linkEntry.getKey()).append("` -> operationId=`")
                            .append(valueOrFallback(link.getOperationId(), "(not set)")).append("`, operationRef=`")
                            .append(valueOrFallback(link.getOperationRef(), "(not set)")).append("`\n");
                    if (link.getDescription() != null) {
                        md.append("    - description: ").append(sanitizeInline(link.getDescription())).append("\n");
                    }
                    if (link.getParameters() != null && !link.getParameters().isEmpty()) {
                        md.append("    - parameter mapping: ").append(link.getParameters()).append("\n");
                    }
                }
                md.append("\n");
            }
        }
    }

    private static void appendSecurityRequirements(StringBuilder md, OpenAPI openAPI, Operation operation) {
        List<SecurityRequirement> requirements = operation.getSecurity();
        if (requirements == null || requirements.isEmpty()) {
            requirements = openAPI.getSecurity();
        }

        md.append("## Security\n\n");
        if (requirements == null || requirements.isEmpty()) {
            md.append("No explicit security requirement declared for this operation.\n\n");
            return;
        }

        Map<String, SecurityScheme> schemeMap = openAPI.getComponents() != null
                ? openAPI.getComponents().getSecuritySchemes()
                : null;

        for (SecurityRequirement req : requirements) {
            for (Map.Entry<String, List<String>> reqEntry : req.entrySet()) {
                String schemeName = reqEntry.getKey();
                List<String> scopes = reqEntry.getValue();
                md.append("- Scheme: `").append(schemeName).append("`\n");
                if (scopes != null && !scopes.isEmpty()) {
                    md.append("  - required scopes: `").append(scopes).append("`\n");
                }
                if (schemeMap != null && schemeMap.containsKey(schemeName)) {
                    appendSecuritySchemeDetails(md, schemeMap.get(schemeName));
                } else {
                    md.append("  - scheme details not found under components/securitySchemes\n");
                }
            }
        }
        md.append("\n");
    }

    private static void appendSecuritySchemeDetails(StringBuilder md, SecurityScheme scheme) {
        if (scheme == null) {
            return;
        }
        md.append("  - type: `").append(scheme.getType()).append("`\n");
        if (scheme.getIn() != null) {
            md.append("  - in: `").append(scheme.getIn()).append("`\n");
        }
        if (scheme.getName() != null) {
            md.append("  - name: `").append(scheme.getName()).append("`\n");
        }
        if (scheme.getScheme() != null) {
            md.append("  - http scheme: `").append(scheme.getScheme()).append("`\n");
        }
        if (scheme.getBearerFormat() != null) {
            md.append("  - bearerFormat: `").append(scheme.getBearerFormat()).append("`\n");
        }
        if (scheme.getOpenIdConnectUrl() != null) {
            md.append("  - openIdConnectUrl: `").append(scheme.getOpenIdConnectUrl()).append("`\n");
        }
        if (scheme.getFlows() != null) {
            md.append("  - oauth flows detected; generate token acquisition and scope validation tests\n");
        }
    }

    private static void appendCallbacks(StringBuilder md,
                                        OpenAPI openAPI,
                                        Map<String, Schema<?>> schemaMap,
                                        Operation operation) {
        if (operation.getCallbacks() == null || operation.getCallbacks().isEmpty()) {
            return;
        }

        md.append("## Callbacks\n\n");
        for (Map.Entry<String, Callback> callbackEntry : operation.getCallbacks().entrySet()) {
            String callbackName = callbackEntry.getKey();
            Callback callback = callbackEntry.getValue();
            if (callback != null && callback.get$ref() != null) {
                callback = resolveCallback(openAPI, callback);
            }

            md.append("### Callback: `").append(callbackName).append("`\n\n");
            if (callback == null || callback.isEmpty()) {
                md.append("No callback path details found.\n\n");
                continue;
            }

            for (Map.Entry<String, PathItem> pathEntry : callback.entrySet()) {
                md.append("- Expression/Path: `").append(pathEntry.getKey()).append("`\n");
                PathItem pi = pathEntry.getValue();
                if (pi == null || pi.readOperationsMap() == null) {
                    continue;
                }
                for (Map.Entry<PathItem.HttpMethod, Operation> opEntry : pi.readOperationsMap().entrySet()) {
                    md.append("  - Method: `").append(opEntry.getKey().name()).append("`\n");
                    Operation cbOp = opEntry.getValue();
                    if (cbOp != null && cbOp.getRequestBody() != null) {
                        RequestBody rb = resolveRequestBody(openAPI, cbOp.getRequestBody());
                        if (rb != null && rb.getContent() != null) {
                            for (Map.Entry<String, MediaType> media : rb.getContent().entrySet()) {
                                md.append("    - Request content-type: `").append(media.getKey()).append("`\n");
                                if (media.getValue() != null && media.getValue().getSchema() != null) {
                                    md.append("\n```text\n");
                                    renderSchema(md, media.getValue().getSchema(), schemaMap, 0, new LinkedHashSet<>());
                                    md.append("```\n\n");
                                }
                            }
                        }
                    }
                }
            }
            md.append("\n");
        }
    }

    private static void appendManualBusinessRulesTemplate(StringBuilder md,
                                                         String businessRulesFilePath,
                                                         String businessRulesFromFile) {
        md.append("## Manual Business Rule Scenarios (User Editable)\n\n");
        md.append("Provide custom business validations using any of these channels: markdown table, chat-window notes, or external text file. Copilot must merge all provided inputs into optimized Karate scenarios.\n\n");
        md.append("| Scenario ID | Business Rule / Validation | Request Input / Data Setup | Expected Status Code | Expected Response Assertions |\n");
        md.append("|---|---|---|---|---|\n");
        md.append("| BR-01 | Example: reject duplicate email | email already exists | 409 | message contains 'already exists' |\n");
        md.append("| BR-02 | <add rule> | <input> | <status> | <expected response/body/header checks> |\n\n");

        if (businessRulesFromFile != null && !businessRulesFromFile.trim().isEmpty()) {
            md.append("### Business Rules from External File (Auto-Injected)\n\n");
            md.append("- Source file: `").append(businessRulesFilePath).append("`\n\n");
            md.append("```text\n");
            md.append(businessRulesFromFile.replace("```", "'''")).append("\n");
            md.append("```\n\n");
        }

        md.append("Also provide additional scenarios in chat (if any). Copilot should combine:\n\n");
        md.append("1. OpenAPI contract scenarios from this prompt\n");
        md.append("2. Manual business-rule table entries\n");
        md.append("3. Scenario descriptions provided in chat\n");
        md.append("4. External business-rules text file content (if provided)\n\n");
    }

    private static String loadBusinessRulesFromFile(String businessRulesFilePath) {
        if (businessRulesFilePath == null || businessRulesFilePath.trim().isEmpty()) {
            return null;
        }
        try {
            Path path = Paths.get(businessRulesFilePath.trim());
            if (!Files.exists(path)) {
                System.err.println("Business rules file not found: " + businessRulesFilePath);
                return null;
            }
            byte[] bytes = Files.readAllBytes(path);
            String text = new String(bytes, StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                System.err.println("Business rules file is empty: " + businessRulesFilePath);
                return null;
            }
            System.out.println("Loaded business rules file: " + path);
            return text;
        } catch (Exception ex) {
            System.err.println("Unable to read business rules file '" + businessRulesFilePath + "': " + ex.getMessage());
            return null;
        }
    }

    private static void appendGenerationChecklist(StringBuilder md,
                                                  String operationId,
                                                  String method,
                                                  String endpointPath) {
        md.append("## Copilot Output Checklist\n\n");
        md.append("- Generate/update `").append(operationId).append(".feature` for endpoint `").append(method).append(" ").append(endpointPath).append("`.\n");
        md.append("- Keep scenarios deterministic and data-driven where possible (Scenario Outline + Examples).\n");
        md.append("- Add assertions for status, response schema, and key business fields.\n");
        md.append("- Reuse existing project auth/util flows instead of duplicating boilerplate.\n");
        md.append("- If unsure, consult Swagger spec again and align strictly to contract.\n");
    }

    private static Parameter resolveParameter(OpenAPI openAPI, Parameter p) {
        if (p == null) {
            return null;
        }
        if (p.get$ref() == null) {
            return p;
        }

        String refName = extractRefName(p.get$ref());
        if (openAPI.getComponents() == null || openAPI.getComponents().getParameters() == null) {
            return p;
        }
        Parameter resolved = openAPI.getComponents().getParameters().get(refName);
        return resolved != null ? resolved : p;
    }

    private static Schema<?> extractParameterSchema(Parameter parameter) {
        if (parameter == null) {
            return null;
        }
        if (parameter.getSchema() != null) {
            return parameter.getSchema();
        }
        if (parameter.getContent() != null && !parameter.getContent().isEmpty()) {
            MediaType first = parameter.getContent().values().iterator().next();
            if (first != null) {
                return first.getSchema();
            }
        }
        return null;
    }

    private static RequestBody resolveRequestBody(OpenAPI openAPI, RequestBody requestBody) {
        if (requestBody == null || requestBody.get$ref() == null) {
            return requestBody;
        }
        String refName = extractRefName(requestBody.get$ref());
        if (openAPI.getComponents() == null || openAPI.getComponents().getRequestBodies() == null) {
            return requestBody;
        }
        RequestBody resolved = openAPI.getComponents().getRequestBodies().get(refName);
        return resolved != null ? resolved : requestBody;
    }

    private static ApiResponse resolveResponse(OpenAPI openAPI, ApiResponse response) {
        if (response == null) {
            return new ApiResponse();
        }
        if (response.get$ref() == null) {
            return response;
        }
        String refName = extractRefName(response.get$ref());
        if (openAPI.getComponents() == null || openAPI.getComponents().getResponses() == null) {
            return response;
        }
        ApiResponse resolved = openAPI.getComponents().getResponses().get(refName);
        return resolved != null ? resolved : response;
    }

    private static Link resolveLink(OpenAPI openAPI, Link link) {
        if (link == null || link.get$ref() == null) {
            return link != null ? link : new Link();
        }
        String refName = extractRefName(link.get$ref());
        if (openAPI.getComponents() == null || openAPI.getComponents().getLinks() == null) {
            return link;
        }
        Link resolved = openAPI.getComponents().getLinks().get(refName);
        return resolved != null ? resolved : link;
    }

    private static Header resolveHeader(OpenAPI openAPI, Header header) {
        if (header == null || header.get$ref() == null) {
            return header != null ? header : new Header();
        }
        String refName = extractRefName(header.get$ref());
        if (openAPI.getComponents() == null || openAPI.getComponents().getHeaders() == null) {
            return header;
        }
        Header resolved = openAPI.getComponents().getHeaders().get(refName);
        return resolved != null ? resolved : header;
    }

    @SuppressWarnings("unchecked")
    private static Callback resolveCallback(OpenAPI openAPI, Callback callback) {
        if (callback == null || callback.get$ref() == null || openAPI.getComponents() == null) {
            return callback;
        }
        String refName = extractRefName(callback.get$ref());
        try {
            Object callbacksObj = openAPI.getComponents().getClass().getMethod("getCallbacks")
                    .invoke(openAPI.getComponents());
            if (!(callbacksObj instanceof Map)) {
                return callback;
            }
            Map<String, Callback> callbackMap = (Map<String, Callback>) callbacksObj;
            Callback resolved = callbackMap.get(refName);
            return resolved != null ? resolved : callback;
        } catch (Exception ignored) {
            return callback;
        }
    }

    private static void appendMediaExamples(StringBuilder md, OpenAPI openAPI, MediaType media) {
        if (media == null) {
            return;
        }
        if (media.getExample() != null) {
            md.append("- Example: `").append(sanitizeInline(String.valueOf(media.getExample()))).append("`\n\n");
        }
        if (media.getExamples() != null && !media.getExamples().isEmpty()) {
            md.append("- Named examples:\n");
            for (Map.Entry<String, Example> exampleEntry : media.getExamples().entrySet()) {
                Example ex = exampleEntry.getValue();
                // resolve $ref to components/examples
                if (ex != null && ex.get$ref() != null && openAPI != null && openAPI.getComponents() != null
                        && openAPI.getComponents().getExamples() != null) {
                    String refName = extractRefName(ex.get$ref());
                    Example resolved = openAPI.getComponents().getExamples().get(refName);
                    if (resolved != null) {
                        ex = resolved;
                    }
                }
                String exValue = ex != null && ex.getValue() != null ? String.valueOf(ex.getValue()) : "(no value)";
                md.append("  - `").append(exampleEntry.getKey()).append("`: `")
                        .append(sanitizeInline(exValue)).append("`\n");
            }
            md.append("\n");
        }
    }

    @SuppressWarnings("rawtypes")
    private static Map<String, Schema<?>> getSchemaMap(OpenAPI openAPI) {
        Map<String, Schema<?>> typed = new LinkedHashMap<>();
        if (openAPI == null || openAPI.getComponents() == null || openAPI.getComponents().getSchemas() == null) {
            return typed;
        }
        Map<String, Schema> raw = openAPI.getComponents().getSchemas();
        for (Map.Entry<String, Schema> e : raw.entrySet()) {
            typed.put(e.getKey(), e.getValue());
        }
        return typed;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Schema<?>> getSchemaProperties(Schema<?> schema) {
        if (schema == null || schema.getProperties() == null || schema.getProperties().isEmpty()) {
            return Collections.emptyMap();
        }
        return (Map<String, Schema<?>>) (Map<?, ?>) schema.getProperties();
    }

    private static List<Parameter> dedupeParameters(List<Parameter> parameters) {
        Map<String, Parameter> map = new LinkedHashMap<>();
        for (Parameter p : parameters) {
            String key = valueOrFallback(p.getIn(), "") + "::" + valueOrFallback(p.getName(), "");
            map.put(key, p);
        }
        return new ArrayList<>(map.values());
    }

    private static void renderSchema(StringBuilder out,
                                     Schema<?> schema,
                                     Map<String, Schema<?>> schemaMap,
                                     int depth,
                                     Set<String> seenRefs) {
        if (schema == null) {
            out.append(indent(depth)).append("(no schema)\n");
            return;
        }
        if (depth > MAX_SCHEMA_DEPTH) {
            out.append(indent(depth)).append("... depth limit reached ...\n");
            return;
        }

        if (schema.get$ref() != null) {
            String refName = extractRefName(schema.get$ref());
            out.append(indent(depth)).append("$ref -> ").append(refName).append("\n");
            if (seenRefs.contains(refName)) {
                out.append(indent(depth + 1)).append("(already expanded)\n");
                return;
            }
            seenRefs.add(refName);
            Schema<?> resolved = schemaMap.get(refName);
            if (resolved == null) {
                out.append(indent(depth + 1)).append("(unresolved ref)\n");
                return;
            }
            renderSchema(out, resolved, schemaMap, depth + 1, new LinkedHashSet<>(seenRefs));
            return;
        }

        appendSchemaSummaryLine(out, schema, depth);
        appendOas31ExtensionKeywords(out, schema, depth);
        appendSchemaExamplesArray(out, schema, depth);
        appendExtensionsInline(out, schema.getExtensions(), depth);

        if (schema.getDiscriminator() != null) {
            out.append(indent(depth)).append("discriminator.propertyName: ")
                    .append(valueOrFallback(schema.getDiscriminator().getPropertyName(), "(missing)"))
                    .append("\n");
            if (schema.getDiscriminator().getMapping() != null && !schema.getDiscriminator().getMapping().isEmpty()) {
                out.append(indent(depth)).append("discriminator.mapping:\n");
                for (Map.Entry<String, String> m : schema.getDiscriminator().getMapping().entrySet()) {
                    out.append(indent(depth + 1)).append("- ").append(m.getKey())
                            .append(" -> ").append(m.getValue()).append("\n");
                }
            }
        }

        if (schema.getAllOf() != null && !schema.getAllOf().isEmpty()) {
            out.append(indent(depth)).append("allOf (merge all):\n");
            appendComposedVariants(out, schema.getAllOf(), schemaMap, depth, seenRefs, "allOf");
        }

        if (schema.getOneOf() != null && !schema.getOneOf().isEmpty()) {
            out.append(indent(depth)).append("oneOf (exactly one):\n");
            appendComposedVariants(out, schema.getOneOf(), schemaMap, depth, seenRefs, "oneOf");
        }

        if (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()) {
            out.append(indent(depth)).append("anyOf (one or more):\n");
            appendComposedVariants(out, schema.getAnyOf(), schemaMap, depth, seenRefs, "anyOf");
        }

        if (schema.getNot() != null) {
            out.append(indent(depth)).append("not:\n");
            renderSchema(out, schema.getNot(), schemaMap, depth + 1, new LinkedHashSet<>(seenRefs));
        }

        if (schema instanceof ArraySchema || "array".equals(schema.getType())) {
            out.append(indent(depth)).append("type: array\n");
            appendArrayConstraints(out, schema, depth);
            if (schema.getItems() != null) {
                out.append(indent(depth)).append("items:\n");
                renderSchema(out, schema.getItems(), schemaMap, depth + 1, seenRefs);
            }
            return;
        }

        if (schema.getProperties() != null && !schema.getProperties().isEmpty()) {
            Set<String> required = schema.getRequired() != null
                    ? new LinkedHashSet<>(schema.getRequired())
                    : Collections.emptySet();
            out.append(indent(depth)).append("type: object\n");
            if (!required.isEmpty()) {
                out.append(indent(depth)).append("required: ").append(required).append("\n");
            }
            for (Map.Entry<String, Schema<?>> entry : getSchemaProperties(schema).entrySet()) {
                String field = entry.getKey();
                Schema<?> fieldSchema = entry.getValue();
                out.append(indent(depth + 1))
                        .append("- ")
                        .append(field)
                        .append(required.contains(field) ? " [required]" : "")
                        .append(" : ")
                        .append(schemaType(fieldSchema));
                if (fieldSchema != null && fieldSchema.getFormat() != null) {
                    out.append(" (format=").append(fieldSchema.getFormat()).append(")");
                }
                out.append("\n");
                // Fully recurse into each field schema so nested objects/arrays/compositions
                // and ALL their constraints (minLength, maxLength, pattern, etc.) are surfaced
                if (fieldSchema != null) {
                    renderSchema(out, fieldSchema, schemaMap, depth + 2, new LinkedHashSet<>(seenRefs));
                }
            }

            appendObjectConstraints(out, schema, depth);
            appendAdditionalProperties(out, schema, schemaMap, depth, seenRefs);
            return;
        }

        appendAdditionalProperties(out, schema, schemaMap, depth, seenRefs);

        if (isComposedOnlySchema(schema)) {
            return;
        }

        out.append(indent(depth)).append("type: ").append(schemaType(schema));
        if (schema.getEnum() != null && !schema.getEnum().isEmpty()) {
            out.append(" enum=").append(schema.getEnum());
        }
        if (schema.getFormat() != null) {
            out.append(" format=").append(schema.getFormat());
        }
        out.append("\n");
        renderLeafConstraints(out, schema, depth + 1);
    }

    @SuppressWarnings("rawtypes")
    private static void appendComposedVariants(StringBuilder out,
                                               List<Schema> variants,
                                               Map<String, Schema<?>> schemaMap,
                                               int depth,
                                               Set<String> seenRefs,
                                               String keyword) {
        int idx = 1;
        for (Schema<?> variant : variants) {
            out.append(indent(depth + 1)).append("- ").append(keyword).append("[").append(idx).append("]\n");
            renderSchema(out, variant, schemaMap, depth + 2, new LinkedHashSet<>(seenRefs));
            idx++;
        }
    }

    private static void appendSchemaSummaryLine(StringBuilder out, Schema<?> schema, int depth) {
        List<String> bits = new ArrayList<>();
        if (schema.getTitle() != null) bits.add("title=" + schema.getTitle());
        if (schema.getDescription() != null) bits.add("description=" + sanitizeInline(schema.getDescription()));
        if (schema.getFormat() != null) bits.add("format=" + schema.getFormat());
        if (schema.getNullable() != null) bits.add("nullable=" + schema.getNullable());
        if (schema.getReadOnly() != null) bits.add("readOnly=" + schema.getReadOnly());
        if (schema.getWriteOnly() != null) bits.add("writeOnly=" + schema.getWriteOnly());
        if (schema.getDeprecated() != null) bits.add("deprecated=" + schema.getDeprecated());
        if (schema.getDefault() != null) bits.add("default=" + schema.getDefault());
        if (schema.getExample() != null) bits.add("example=" + schema.getExample());
        if (schema.getXml() != null) bits.add("xml=true");
        if (schema.getEnum() != null && !schema.getEnum().isEmpty()) bits.add("enum=" + schema.getEnum());
        if (!bits.isEmpty()) {
            out.append(indent(depth)).append("meta: ").append(String.join(", ", bits)).append("\n");
        }
    }

    private static void appendOperationMetadata(StringBuilder md, Operation operation) {
        if (operation == null) {
            return;
        }
        boolean hasMeta = Boolean.TRUE.equals(operation.getDeprecated())
                || (operation.getTags() != null && !operation.getTags().isEmpty())
                || operation.getExternalDocs() != null
                || (operation.getExtensions() != null && !operation.getExtensions().isEmpty());
        if (!hasMeta) {
            return;
        }

        md.append("## Operation Metadata\n\n");
        if (Boolean.TRUE.equals(operation.getDeprecated())) {
            md.append("- Deprecated operation: `true` (include backward-compatibility and sunset tests).\n");
        }
        if (operation.getTags() != null && !operation.getTags().isEmpty()) {
            md.append("- Tags: `").append(operation.getTags()).append("`\n");
        }
        if (operation.getExternalDocs() != null) {
            md.append("- External docs: `")
                    .append(valueOrFallback(operation.getExternalDocs().getUrl(), "(not provided)"))
                    .append("`\n");
        }
        appendExtensions(md, operation.getExtensions(), "- operation extension");
        md.append("\n");
    }

    private static void appendRequestBodyEncodingDetails(StringBuilder md, MediaType media) {
        if (media == null || media.getEncoding() == null || media.getEncoding().isEmpty()) {
            return;
        }
        md.append("- Encoding details:\n");
        media.getEncoding().forEach((field, encoding) -> {
            md.append("  - Field `").append(field).append("`\n");
            if (encoding == null) {
                return;
            }
            if (encoding.getContentType() != null) {
                md.append("    - contentType: `").append(encoding.getContentType()).append("`\n");
            }
            if (encoding.getStyle() != null) {
                md.append("    - style: `").append(encoding.getStyle()).append("`\n");
            }
            if (encoding.getExplode() != null) {
                md.append("    - explode: `").append(encoding.getExplode()).append("`\n");
            }
            if (encoding.getAllowReserved() != null) {
                md.append("    - allowReserved: `").append(encoding.getAllowReserved()).append("`\n");
            }
            if (encoding.getHeaders() != null && !encoding.getHeaders().isEmpty()) {
                md.append("    - headers: ").append(encoding.getHeaders().keySet()).append("\n");
            }
            appendExtensions(md, encoding.getExtensions(), "    - encoding extension");
        });
        md.append("\n");
    }

    private static void appendSchemaExamplesArray(StringBuilder out, Schema<?> schema, int depth) {
        try {
            Object examplesObj = schema.getClass().getMethod("getExamples").invoke(schema);
            if (!(examplesObj instanceof List)) {
                return;
            }
            List<?> examples = (List<?>) examplesObj;
            if (examples.isEmpty()) {
                return;
            }
            out.append(indent(depth)).append("examples[]: ").append(examples.size()).append(" item(s)");
            out.append(" first=").append(sanitizeInline(String.valueOf(examples.get(0)))).append("\n");
        } catch (Exception ignored) {
            // OAS 3.0 schema may not expose examples[]
        }
    }

    private static void appendExtensions(StringBuilder md, Map<String, Object> extensions, String labelPrefix) {
        if (extensions == null || extensions.isEmpty()) {
            return;
        }
        for (Map.Entry<String, Object> ext : extensions.entrySet()) {
            if (!ext.getKey().startsWith("x-")) {
                continue;
            }
            md.append(labelPrefix).append(" `")
                    .append(ext.getKey()).append("` = `")
                    .append(sanitizeInline(String.valueOf(ext.getValue())))
                    .append("`\n");
        }
    }

    private static void appendExtensionsInline(StringBuilder out,
                                               Map<String, Object> extensions,
                                               int depth) {
        if (extensions == null || extensions.isEmpty()) {
            return;
        }
        for (Map.Entry<String, Object> ext : extensions.entrySet()) {
            if (!ext.getKey().startsWith("x-")) {
                continue;
            }
            out.append(indent(depth)).append("schema extension ")
                    .append(ext.getKey()).append(": ")
                    .append(sanitizeInline(String.valueOf(ext.getValue())))
                    .append("\n");
        }
    }

    private static void appendOas31ExtensionKeywords(StringBuilder out, Schema<?> schema, int depth) {
        Map<String, Object> extensions = schema.getExtensions();
        if (extensions == null || extensions.isEmpty()) {
            return;
        }
        String[] keys = {
                "const",
                "prefixItems",
                "contains",
                "minContains",
                "maxContains",
                "dependentRequired",
                "dependentSchemas",
                "unevaluatedProperties",
                "unevaluatedItems",
                "if",
                "then",
                "else"
        };
        for (String key : keys) {
            Object value = extensions.get(key);
            if (value == null) {
                value = extensions.get("x-" + key);
            }
            if (value != null) {
                out.append(indent(depth)).append("oas31 ").append(key).append(": ")
                        .append(sanitizeInline(String.valueOf(value))).append("\n");
            }
        }
    }

    private static void appendArrayConstraints(StringBuilder out, Schema<?> schema, int depth) {
        List<String> bits = new ArrayList<>();
        if (schema.getMinItems() != null) bits.add("minItems=" + schema.getMinItems());
        if (schema.getMaxItems() != null) bits.add("maxItems=" + schema.getMaxItems());
        if (schema.getUniqueItems() != null) bits.add("uniqueItems=" + schema.getUniqueItems());
        if (!bits.isEmpty()) {
            out.append(indent(depth)).append("constraints: ").append(String.join(", ", bits)).append("\n");
        }
    }

    private static void appendObjectConstraints(StringBuilder out, Schema<?> schema, int depth) {
        List<String> bits = new ArrayList<>();
        if (schema.getMinProperties() != null) bits.add("minProperties=" + schema.getMinProperties());
        if (schema.getMaxProperties() != null) bits.add("maxProperties=" + schema.getMaxProperties());
        if (!bits.isEmpty()) {
            out.append(indent(depth)).append("constraints: ").append(String.join(", ", bits)).append("\n");
        }
    }

    private static void appendAdditionalProperties(StringBuilder out,
                                                   Schema<?> schema,
                                                   Map<String, Schema<?>> schemaMap,
                                                   int depth,
                                                   Set<String> seenRefs) {
        Object ap = schema.getAdditionalProperties();
        if (ap == null) {
            return;
        }
        if (ap instanceof Boolean) {
            out.append(indent(depth)).append("additionalProperties: ").append(ap).append("\n");
            return;
        }
        if (ap instanceof Schema) {
            out.append(indent(depth)).append("additionalProperties schema:\n");
            renderSchema(out, (Schema<?>) ap, schemaMap, depth + 1, new LinkedHashSet<>(seenRefs));
        }
    }

    private static void renderLeafConstraints(StringBuilder out, Schema<?> schema, int depth) {
        if (schema == null) return;
        List<String> bits = new ArrayList<>();
        if (schema.getMinimum() != null) bits.add("minimum=" + schema.getMinimum());
        if (schema.getMaximum() != null) bits.add("maximum=" + schema.getMaximum());
        if (schema.getExclusiveMinimum() != null) bits.add("exclusiveMinimum=" + schema.getExclusiveMinimum());
        if (schema.getExclusiveMaximum() != null) bits.add("exclusiveMaximum=" + schema.getExclusiveMaximum());
        if (schema.getMultipleOf() != null) bits.add("multipleOf=" + schema.getMultipleOf());
        if (schema.getMinLength() != null) bits.add("minLength=" + schema.getMinLength());
        if (schema.getMaxLength() != null) bits.add("maxLength=" + schema.getMaxLength());
        if (schema.getPattern() != null) bits.add("pattern=" + schema.getPattern());
        if (!bits.isEmpty()) {
            out.append(indent(depth)).append("constraints: ").append(String.join(", ", bits)).append("\n");
        }
    }

    private static void renderSchemaCompositionsOnly(StringBuilder out,
                                                     Schema<?> schema,
                                                     Map<String, Schema<?>> schemaMap,
                                                     int depth,
                                                     Set<String> seenRefs) {
        if (schema == null) return;
        if (schema.getAllOf() != null && !schema.getAllOf().isEmpty()) {
            out.append(indent(depth)).append("allOf (merge all):\n");
            appendComposedVariants(out, schema.getAllOf(), schemaMap, depth, seenRefs, "allOf");
        }
        if (schema.getOneOf() != null && !schema.getOneOf().isEmpty()) {
            out.append(indent(depth)).append("oneOf (exactly one):\n");
            appendComposedVariants(out, schema.getOneOf(), schemaMap, depth, seenRefs, "oneOf");
        }
        if (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()) {
            out.append(indent(depth)).append("anyOf (one or more):\n");
            appendComposedVariants(out, schema.getAnyOf(), schemaMap, depth, seenRefs, "anyOf");
        }
        if (schema.getNot() != null) {
            out.append(indent(depth)).append("not:\n");
            renderSchema(out, schema.getNot(), schemaMap, depth + 1, new LinkedHashSet<>(seenRefs));
        }
    }

    private static boolean isComposedOnlySchema(Schema<?> schema) {
        return (schema.getAllOf() != null && !schema.getAllOf().isEmpty())
                || (schema.getOneOf() != null && !schema.getOneOf().isEmpty())
                || (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty())
                || schema.getNot() != null;
    }

    private static void savePromptFile(String outputDir,
                                       String endpointPath,
                                       String method,
                                       Operation operation,
                                       String prompt) throws IOException {
        String operationId = safeOperationId(operation, method, endpointPath);
        String fileName = sanitizeFileName(method + "_" + endpointPath + "_" + operationId) + ".md";

        Path outputPath = Paths.get(outputDir, fileName);
        Files.createDirectories(outputPath.getParent());
        Files.write(outputPath, prompt.getBytes(StandardCharsets.UTF_8));

        System.out.println("Saved: " + outputPath);
    }

    private static String safeOperationId(Operation operation, String method, String endpointPath) {
        if (operation != null && operation.getOperationId() != null && !operation.getOperationId().trim().isEmpty()) {
            return sanitizeFileName(operation.getOperationId().trim());
        }
        return sanitizeFileName(method.toLowerCase() + "_" + endpointPath.replace("/", "_"));
    }

    private static String extractRefName(String ref) {
        if (ref == null) {
            return "";
        }
        int lastSlash = ref.lastIndexOf('/');
        return lastSlash >= 0 ? ref.substring(lastSlash + 1) : ref;
    }

    private static String schemaType(Schema<?> schema) {
        if (schema == null) {
            return "unknown";
        }
        if (schema.getType() != null) {
            return schema.getType();
        }
        // OAS 3.1: type can be a Set<String> (e.g. ["string","null"])
        try {
            Object typesObj = schema.getClass().getMethod("getTypes").invoke(schema);
            if (typesObj instanceof Set) {
                Set<?> types = (Set<?>) typesObj;
                if (!types.isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (Object t : types) {
                        if (sb.length() > 0) sb.append("|");
                        sb.append(t);
                    }
                    return sb.toString();
                }
            }
        } catch (Exception ignored) {
            // OAS 3.0 parser — getTypes() not available
        }
        if (schema.get$ref() != null) {
            return "$ref:" + extractRefName(schema.get$ref());
        }
        if (schema.getProperties() != null && !schema.getProperties().isEmpty()) {
            return "object";
        }
        if (schema.getItems() != null) {
            return "array";
        }
        if (schema.getAllOf() != null && !schema.getAllOf().isEmpty()) return "allOf";
        if (schema.getOneOf() != null && !schema.getOneOf().isEmpty()) return "oneOf";
        if (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()) return "anyOf";
        return "unknown";
    }

    private static String sanitizeFileName(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "endpoint";
        }
        String cleaned = raw.replaceAll("[{}]", "_")
                .replaceAll("[/\\\\]", "_")
                .replaceAll("[:*?\"<>|]", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_+|_+$", "");
        return cleaned.isEmpty() ? "endpoint" : cleaned;
    }

    private static String valueOrFallback(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    private static String sanitizeInline(String value) {
        if (value == null) {
            return null;
        }
        return value.replace("\n", " ").replace("|", "\\|").trim();
    }

    private static String indent(int depth) {
        if (depth <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(depth * 2);
        for (int i = 0; i < depth; i++) {
            sb.append("  ");
        }
        return sb.toString();
    }
}

