import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.callbacks.Callback;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ArraySchema;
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
 * Per-endpoint Karate-Gatling prompt generator for Copilot.
 * Generates markdown prompts that instruct Copilot to build:
 * - Karate feature files
 * - data feeder files
 * - Gatling Scala simulations
 */
public class KarateGatlingPromptBuilder2Copilot {

    private static final String DEFAULT_INPUT_YAML_PATH = "src/main/resources/openapi.yaml";
    private static final String DEFAULT_OUTPUT_DIR = "generated-copilot-gatling-prompts";
    private static final int MAX_SCHEMA_DEPTH = 15;

    public static void main(String[] args) {
        String inputYamlPath = args != null && args.length > 0 && args[0] != null && !args[0].trim().isEmpty()
                ? args[0].trim()
                : DEFAULT_INPUT_YAML_PATH;
        String outputDir = args != null && args.length > 1 && args[1] != null && !args[1].trim().isEmpty()
                ? args[1].trim()
                : DEFAULT_OUTPUT_DIR;
        boolean includeNegative = args != null && args.length > 2 && Boolean.parseBoolean(args[2]);

        ParseOptions options = new ParseOptions();
        options.setResolve(true);
        options.setResolveFully(true);
        options.setFlatten(true);
        options.setResolveCombinators(true);

        SwaggerParseResult result = new OpenAPIV3Parser().readLocation(inputYamlPath, null, options);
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
                            operation, inputYamlPath, false, includeNegative);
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
                                operation, inputYamlPath, true, includeNegative);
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

        System.out.println("Karate-Gatling prompt generation complete. Success=" + success + ", Failed=" + failed);
    }

    private static String buildPrompt(OpenAPI openAPI,
                                      Map<String, Schema<?>> schemaMap,
                                      String endpointPath,
                                      String method,
                                      PathItem pathItem,
                                      Operation operation,
                                      String inputYamlPath,
                                      boolean isWebhook,
                                      boolean includeNegative) {
        StringBuilder md = new StringBuilder();
        String operationId = safeOperationId(operation, method, endpointPath);

        md.append("# Karate-Gatling Copilot Prompt\n\n");
        md.append("## Endpoint\n\n");
        md.append("- Method: `").append(method).append("`\n");
        md.append("- Path: `").append(endpointPath).append("`\n");
        md.append("- OperationId: `").append(operationId).append("`\n");
        md.append("- Summary: ").append(valueOrFallback(operation.getSummary(), "(not provided)")).append("\n");
        md.append("- Include negative scenarios: `").append(includeNegative).append("`\n");
        md.append("- Swagger source: `").append(inputYamlPath).append("`\n\n");

        if (isWebhook) {
            md.append("- Webhook operation: `true`\n\n");
        }

        appendCopilotGatlingInstructions(md, operationId, endpointPath, method, includeNegative, inputYamlPath);
        appendArtifactTargets(md, operationId);
        appendFeatureTemplate(md, openAPI, pathItem, operation, operationId, endpointPath, method, includeNegative);
        appendFeederTemplate(md, openAPI, pathItem, operation, operationId);
        appendScalaTemplate(md, operationId, includeNegative);
        appendCookieAndFeederGuidance(md, openAPI, operation, includeNegative);
        appendPerformanceCriteria(md);
        appendEndpointContract(md, openAPI, schemaMap, pathItem, operation);

        return md.toString();
    }

    private static void appendCopilotGatlingInstructions(StringBuilder md,
                                                          String operationId,
                                                          String endpointPath,
                                                          String method,
                                                          boolean includeNegative,
                                                          String inputYamlPath) {
        md.append("## Copilot Instructions\n\n");
        md.append("Generate Karate + Gatling assets for this endpoint. Reuse existing framework files if present and append new scenarios safely.\n\n");
        md.append("- If `").append(operationId).append(".feature` already exists, append only new scenarios.\n");
        md.append("- Do not delete/modify existing scenarios unless explicitly required.\n");
        md.append("- Use source Swagger at `").append(inputYamlPath).append("` when prompt details are insufficient.\n");
        md.append("- Endpoint under test: `").append(method).append(" ").append(endpointPath).append("`\n");
        if (!includeNegative) {
            md.append("- Generate only positive scenarios unless user explicitly asks for negative set.\n");
        }
        md.append("\n");
    }

    private static void appendArtifactTargets(StringBuilder md, String operationId) {
        md.append("## Required Generated Artifacts\n\n");
        md.append("1. Karate feature: `src/test/java/features/").append(operationId).append(".feature`\n");
        md.append("2. Data feeder: `src/test/resources/data/").append(operationId).append("_feeder.csv`\n");
        md.append("3. Gatling Scala simulation: `src/test/java/perf/").append(operationId).append("Simulation.scala`\n\n");
        md.append("Keep all names aligned with existing project naming conventions if files already exist.\n\n");
    }

    private static void appendFeatureTemplate(StringBuilder md,
                                              OpenAPI openAPI,
                                              PathItem pathItem,
                                              Operation operation,
                                              String operationId,
                                              String endpointPath,
                                              String method,
                                              boolean includeNegative) {
        List<Parameter> allParams = getAllParameters(openAPI, pathItem, operation);
        String successCode = findSuccessCode(operation);

        md.append("## Template: Karate Feature (`").append(operationId).append(".feature`)\n\n");
        md.append("```gherkin\n");
        md.append("Feature: ").append(method).append(" ").append(endpointPath).append(" performance-backed API tests\n\n");
        md.append("  Background:\n");
        md.append("    * url baseUrl\n");
        md.append("    * def row = __row\n");
        md.append("    * def authToken = row.authToken\n");
        md.append("    * header Authorization = 'Bearer ' + authToken\n");
        md.append("    * configure cookies = true\n");
        md.append("\n");
        md.append("  @").append(operationId).append(" @positive\n");
        md.append("  Scenario: Positive ").append(method).append(" ").append(endpointPath).append("\n");
        for (Parameter p : allParams) {
            String in = valueOrFallback(p.getIn(), "");
            if ("path".equals(in)) {
                md.append("    * path ").append("'").append(endpointPath.replace("{" + p.getName() + "}", "' + row." + p.getName() + " + '")).append("'\n");
                break;
            }
        }
        if (hasNoPathParam(allParams)) {
            md.append("    * path '").append(trimSlashes(endpointPath)).append("'\n");
        }
        for (Parameter p : allParams) {
            String in = valueOrFallback(p.getIn(), "");
            if ("query".equals(in)) {
                md.append("    * param ").append(p.getName()).append(" = row.").append(p.getName()).append("\n");
            } else if ("header".equals(in) && !"Authorization".equalsIgnoreCase(p.getName())) {
                md.append("    * header ").append(p.getName()).append(" = row.").append(p.getName()).append("\n");
            }
        }
        if (operation.getRequestBody() != null) {
            md.append("    * request row.requestBody\n");
        }
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then status ").append(successCode).append("\n");
        md.append("    And match response != null\n");
        md.append("\n");
        if (includeNegative) {
            md.append("  @").append(operationId).append(" @negative\n");
            md.append("  Scenario: Negative ").append(method).append(" ").append(endpointPath).append(" (invalid payload / auth)\n");
            if (hasNoPathParam(allParams)) {
                md.append("    * path '").append(trimSlashes(endpointPath)).append("'\n");
            }
            md.append("    * request row.negativeRequestBody\n");
            md.append("    * header Authorization = row.invalidAuth\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then status 400 || status 401 || status 403 || status 422\n");
        }
        md.append("```\n\n");
    }

    private static void appendFeederTemplate(StringBuilder md,
                                             OpenAPI openAPI,
                                             PathItem pathItem,
                                             Operation operation,
                                             String operationId) {
        List<String> cols = inferFeederColumns(openAPI, pathItem, operation);
        if (!cols.contains("authToken")) {
            cols.add(0, "authToken");
        }
        if (!cols.contains("requestBody") && operation.getRequestBody() != null) {
            cols.add("requestBody");
        }
        cols.add("invalidAuth");
        cols.add("negativeRequestBody");

        md.append("## Template: Feeder CSV (`").append(operationId).append("_feeder.csv`)\n\n");
        md.append("```csv\n");
        md.append(String.join(",", cols)).append("\n");
        List<String> sample = new ArrayList<>();
        for (String c : cols) {
            if ("authToken".equals(c)) {
                sample.add("token-123");
            } else if ("requestBody".equals(c)) {
                sample.add("{\"sample\":\"value\"}");
            } else if ("negativeRequestBody".equals(c)) {
                sample.add("{\"sample\":123}");
            } else if ("invalidAuth".equals(c)) {
                sample.add("Bearer invalid-token");
            } else {
                sample.add("sample-" + c);
            }
        }
        md.append(String.join(",", sample)).append("\n");
        md.append("```\n\n");
    }

    private static void appendScalaTemplate(StringBuilder md, String operationId, boolean includeNegative) {
        md.append("## Template: Gatling Scala (`").append(operationId).append("Simulation.scala`)\n\n");
        md.append("```scala\n");
        md.append("import com.intuit.karate.gatling.PreDef._\n");
        md.append("import io.gatling.core.Predef._\n\n");
        md.append("class ").append(capitalize(operationId)).append("Simulation extends Simulation {\n");
        md.append("  val protocol = karateProtocol()\n");
        md.append("  val feeder = csv(\"data/").append(operationId).append("_feeder.csv\").circular\n\n");
        md.append("  val positive = scenario(\"positive-").append(operationId).append("\")\n");
        md.append("    .feed(feeder)\n");
        md.append("    .exec(karateFeature(\"classpath:features/").append(operationId).append(".feature@positive\"))\n\n");
        if (includeNegative) {
            md.append("  val negative = scenario(\"negative-").append(operationId).append("\")\n");
            md.append("    .feed(feeder)\n");
            md.append("    .exec(karateFeature(\"classpath:features/").append(operationId).append(".feature@negative\"))\n\n");
        }
        md.append("  setUp(\n");
        md.append("    positive.inject(rampUsers(10).during(30), constantUsersPerSec(5).during(60))");
        if (includeNegative) {
            md.append(",\n    negative.inject(rampUsers(5).during(20))");
        }
        md.append("\n  ).protocols(protocol)\n");
        md.append("   .assertions(\n");
        md.append("      global.failedRequests.percent.lt(1),\n");
        md.append("      global.responseTime.percentile3.lt(1500),\n");
        md.append("      global.responseTime.percentile4.lt(2500)\n");
        md.append("   )\n");
        md.append("}\n");
        md.append("```\n\n");
    }

    private static void appendCookieAndFeederGuidance(StringBuilder md,
                                                      OpenAPI openAPI,
                                                      Operation operation,
                                                      boolean includeNegative) {
        md.append("## Cookie and Feeder Guidance\n\n");
        boolean hasSecurity = operation.getSecurity() != null && !operation.getSecurity().isEmpty()
                || (openAPI.getSecurity() != null && !openAPI.getSecurity().isEmpty());

        md.append("- Build feeder columns for path/query/header/body inputs.\n");
        md.append("- Keep at least 20 rows with valid realistic values; add boundary rows.\n");
        md.append("- In Karate feature, read feeder data row-by-row (Scenario Outline/examples or data-driven helper).\n");
        md.append("- If endpoint sets cookies (`Set-Cookie`), capture and reuse for subsequent requests.\n");
        md.append("- In simulation, bind feeder and pass row data into Karate call context/session.\n");

        if (hasSecurity) {
            md.append("- Security detected: include token/cookie auth acquisition and refresh handling.\n");
        }
        if (includeNegative) {
            md.append("- Add negative feeder rows for invalid payloads, missing mandatory fields, bad auth, and type mismatch.\n");
        }
        md.append("\n");
    }

    private static List<Parameter> getAllParameters(OpenAPI openAPI, PathItem pathItem, Operation operation) {
        List<Parameter> all = new ArrayList<>();
        if (pathItem != null && pathItem.getParameters() != null) {
            for (Parameter p : pathItem.getParameters()) {
                all.add(resolveParameter(openAPI, p));
            }
        }
        if (operation != null && operation.getParameters() != null) {
            for (Parameter p : operation.getParameters()) {
                all.add(resolveParameter(openAPI, p));
            }
        }
        return dedupeParameters(all);
    }

    private static boolean hasNoPathParam(List<Parameter> parameters) {
        for (Parameter p : parameters) {
            if ("path".equals(valueOrFallback(p.getIn(), ""))) {
                return false;
            }
        }
        return true;
    }

    private static String findSuccessCode(Operation operation) {
        if (operation == null || operation.getResponses() == null) {
            return "200";
        }
        for (String code : operation.getResponses().keySet()) {
            if (code != null && code.startsWith("2")) {
                return code;
            }
        }
        return "200";
    }

    private static List<String> inferFeederColumns(OpenAPI openAPI, PathItem pathItem, Operation operation) {
        List<String> cols = new ArrayList<>();
        for (Parameter p : getAllParameters(openAPI, pathItem, operation)) {
            String name = valueOrFallback(p.getName(), "");
            if (!name.isEmpty() && !cols.contains(name)) {
                cols.add(name);
            }
        }
        return cols;
    }

    private static String trimSlashes(String path) {
        if (path == null || path.isEmpty()) {
            return "";
        }
        String out = path;
        while (out.startsWith("/")) out = out.substring(1);
        while (out.endsWith("/")) out = out.substring(0, out.length() - 1);
        return out;
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return "Simulation";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static void appendPerformanceCriteria(StringBuilder md) {
        md.append("## Standard Performance Criteria for Scala Simulation\n\n");
        md.append("Include these workload profiles in `Simulation.scala` (toggleable):\n\n");
        md.append("- Smoke: 1-3 users, short warm check\n");
        md.append("- Load: ramp to steady users and hold\n");
        md.append("- Stress: exceed expected peak\n");
        md.append("- Spike: sudden burst and recovery\n");
        md.append("- Soak: longer steady-state window\n\n");
        md.append("Include Gatling assertions (adapt thresholds by environment):\n\n");
        md.append("- `global.failedRequests.percent` < 1\n");
        md.append("- `global.responseTime.percentile3` (p95) < 1500 ms\n");
        md.append("- `global.responseTime.percentile4` (p99) < 2500 ms\n");
        md.append("- minimum successful throughput/RPS target\n\n");
    }

    private static void appendEndpointContract(StringBuilder md,
                                               OpenAPI openAPI,
                                               Map<String, Schema<?>> schemaMap,
                                               PathItem pathItem,
                                               Operation operation) {
        appendSecurity(md, openAPI, operation);
        appendParameters(md, openAPI, pathItem, operation);
        appendRequestBody(md, openAPI, schemaMap, operation);
        appendResponses(md, openAPI, schemaMap, operation);
        appendCallbacks(md, openAPI, operation);
    }

    private static void appendSecurity(StringBuilder md, OpenAPI openAPI, Operation operation) {
        List<SecurityRequirement> reqs = operation.getSecurity();
        if (reqs == null || reqs.isEmpty()) {
            reqs = openAPI.getSecurity();
        }
        md.append("## Security\n\n");
        if (reqs == null || reqs.isEmpty()) {
            md.append("No explicit security requirements declared.\n\n");
            return;
        }
        Map<String, SecurityScheme> schemes = openAPI.getComponents() != null
                ? openAPI.getComponents().getSecuritySchemes()
                : null;
        for (SecurityRequirement req : reqs) {
            for (Map.Entry<String, List<String>> e : req.entrySet()) {
                md.append("- Scheme: `").append(e.getKey()).append("` scopes=`")
                        .append(e.getValue()).append("`\n");
                if (schemes != null && schemes.containsKey(e.getKey())) {
                    SecurityScheme s = schemes.get(e.getKey());
                    md.append("  - type=`").append(s.getType()).append("` in=`")
                            .append(s.getIn()).append("` name=`")
                            .append(valueOrFallback(s.getName(), "-")).append("`\n");
                }
            }
        }
        md.append("\n");
    }

    private static void appendParameters(StringBuilder md,
                                         OpenAPI openAPI,
                                         PathItem pathItem,
                                         Operation operation) {
        List<Parameter> all = new ArrayList<>();
        if (pathItem != null && pathItem.getParameters() != null) {
            for (Parameter p : pathItem.getParameters()) {
                all.add(resolveParameter(openAPI, p));
            }
        }
        if (operation.getParameters() != null) {
            for (Parameter p : operation.getParameters()) {
                all.add(resolveParameter(openAPI, p));
            }
        }

        md.append("## Parameters\n\n");
        if (all.isEmpty()) {
            md.append("No path/query/header/cookie parameters defined.\n\n");
            return;
        }

        md.append("| Name | In | Required | Type |\n");
        md.append("|---|---|---|---|\n");
        for (Parameter p : dedupeParameters(all)) {
            Schema<?> schema = extractParameterSchema(p);
            md.append("| `").append(valueOrFallback(p.getName(), "-")).append("` | `")
                    .append(valueOrFallback(p.getIn(), "-")).append("` | ")
                    .append(Boolean.TRUE.equals(p.getRequired()) ? "Yes" : "No")
                    .append(" | `").append(schemaType(schema)).append("` |\n");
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
            md.append("No request body defined.\n\n");
            return;
        }

        Content content = requestBody.getContent();
        if (content == null || content.isEmpty()) {
            md.append("Request body exists but content schema is not defined.\n\n");
            return;
        }

        for (Map.Entry<String, MediaType> entry : content.entrySet()) {
            md.append("### Media Type: `").append(entry.getKey()).append("`\n\n");
            MediaType media = entry.getValue();
            if (media == null || media.getSchema() == null) {
                md.append("No schema provided.\n\n");
                continue;
            }
            md.append("```text\n");
            renderSchema(md, media.getSchema(), schemaMap, 0, new LinkedHashSet<>());
            md.append("```\n\n");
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

        for (Map.Entry<String, ApiResponse> entry : responses.entrySet()) {
            String status = entry.getKey();
            ApiResponse resp = resolveResponse(openAPI, entry.getValue());
            md.append("### HTTP `").append(status).append("`\n\n");
            md.append("- Description: ").append(valueOrFallback(sanitizeInline(resp.getDescription()), "(not provided)")).append("\n");
            if (resp.getContent() == null || resp.getContent().isEmpty()) {
                md.append("- No response body schema\n\n");
                continue;
            }
            for (Map.Entry<String, MediaType> mediaEntry : resp.getContent().entrySet()) {
                md.append("- Content-Type: `").append(mediaEntry.getKey()).append("`\n");
                MediaType media = mediaEntry.getValue();
                if (media != null && media.getSchema() != null) {
                    md.append("\n```text\n");
                    renderSchema(md, media.getSchema(), schemaMap, 0, new LinkedHashSet<>());
                    md.append("```\n");
                }
            }
            md.append("\n");
        }
    }

    private static void appendCallbacks(StringBuilder md,
                                        OpenAPI openAPI,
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
            md.append("- Callback: `").append(callbackName).append("`\n");
            if (callback != null) {
                for (Map.Entry<String, PathItem> pathEntry : callback.entrySet()) {
                    md.append("  - Path expr: `").append(pathEntry.getKey()).append("`\n");
                }
            }
        }
        md.append("\n");
    }

    private static Parameter resolveParameter(OpenAPI openAPI, Parameter p) {
        if (p == null || p.get$ref() == null) {
            return p;
        }
        String refName = extractRefName(p.get$ref());
        if (openAPI.getComponents() == null || openAPI.getComponents().getParameters() == null) {
            return p;
        }
        Parameter resolved = openAPI.getComponents().getParameters().get(refName);
        return resolved != null ? resolved : p;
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
        if (response == null || response.get$ref() == null) {
            return response != null ? response : new ApiResponse();
        }
        String refName = extractRefName(response.get$ref());
        if (openAPI.getComponents() == null || openAPI.getComponents().getResponses() == null) {
            return response;
        }
        ApiResponse resolved = openAPI.getComponents().getResponses().get(refName);
        return resolved != null ? resolved : response;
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

        // discriminator
        if (schema.getDiscriminator() != null && schema.getDiscriminator().getPropertyName() != null) {
            out.append(indent(depth)).append("discriminator.propertyName: ")
                    .append(schema.getDiscriminator().getPropertyName()).append("\n");
        }

        // schema compositions – render first, then continue to properties/leaf
        if (schema.getAllOf() != null && !schema.getAllOf().isEmpty()) {
            out.append(indent(depth)).append("allOf (merge all):\n");
            appendComposedVariants(out, schema.getAllOf(), schemaMap, depth, seenRefs);
        }
        if (schema.getOneOf() != null && !schema.getOneOf().isEmpty()) {
            out.append(indent(depth)).append("oneOf (exactly one):\n");
            appendComposedVariants(out, schema.getOneOf(), schemaMap, depth, seenRefs);
        }
        if (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()) {
            out.append(indent(depth)).append("anyOf (one or more):\n");
            appendComposedVariants(out, schema.getAnyOf(), schemaMap, depth, seenRefs);
        }
        if (schema.getNot() != null) {
            out.append(indent(depth)).append("not:\n");
            renderSchema(out, schema.getNot(), schemaMap, depth + 1, new LinkedHashSet<>(seenRefs));
        }

        if (schema instanceof ArraySchema || "array".equals(schema.getType())) {
            out.append(indent(depth)).append("type: array\n");
            if (schema.getMinItems() != null || schema.getMaxItems() != null || Boolean.TRUE.equals(schema.getUniqueItems())) {
                List<String> ac = new ArrayList<>();
                if (schema.getMinItems() != null) ac.add("minItems=" + schema.getMinItems());
                if (schema.getMaxItems() != null) ac.add("maxItems=" + schema.getMaxItems());
                if (Boolean.TRUE.equals(schema.getUniqueItems())) ac.add("uniqueItems=true");
                out.append(indent(depth)).append("constraints: ").append(String.join(", ", ac)).append("\n");
            }
            if (schema.getItems() != null) {
                out.append(indent(depth)).append("items:\n");
                renderSchema(out, schema.getItems(), schemaMap, depth + 1, seenRefs);
            }
            return;
        }

        Map<String, Schema<?>> props = getSchemaProperties(schema);
        if (!props.isEmpty()) {
            Set<String> required = schema.getRequired() != null
                    ? new LinkedHashSet<>(schema.getRequired())
                    : Collections.emptySet();
            out.append(indent(depth)).append("type: object\n");
            if (!required.isEmpty()) {
                out.append(indent(depth)).append("required: ").append(required).append("\n");
            }
            for (Map.Entry<String, Schema<?>> p : props.entrySet()) {
                out.append(indent(depth + 1)).append("- ").append(p.getKey())
                        .append(required.contains(p.getKey()) ? " [required]" : "")
                        .append(" : ").append(schemaType(p.getValue())).append("\n");
                // Fully recurse so nested objects/arrays/compositions and ALL their
                // field constraints (minLength, maxLength, pattern, etc.) are surfaced
                if (p.getValue() != null) {
                    renderSchema(out, p.getValue(), schemaMap, depth + 2, new LinkedHashSet<>(seenRefs));
                }
            }
            return;
        }

        // composition-only schema (no properties, no array type) – already rendered above
        boolean isComposedOnly = (schema.getAllOf() != null && !schema.getAllOf().isEmpty())
                || (schema.getOneOf() != null && !schema.getOneOf().isEmpty())
                || (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty())
                || schema.getNot() != null;
        if (isComposedOnly) {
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
                                               Set<String> seenRefs) {
        int idx = 1;
        for (Schema<?> variant : variants) {
            out.append(indent(depth + 1)).append("- variant[").append(idx).append("]\n");
            renderSchema(out, variant, schemaMap, depth + 2, new LinkedHashSet<>(seenRefs));
            idx++;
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
        if (Boolean.TRUE.equals(schema.getNullable())) bits.add("nullable=true");
        if (schema.getEnum() != null && !schema.getEnum().isEmpty()) bits.add("enum=" + schema.getEnum());
        if (!bits.isEmpty()) {
            out.append(indent(depth)).append("constraints: ").append(String.join(", ", bits)).append("\n");
        }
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
            if (typesObj instanceof java.util.Set) {
                java.util.Set<?> types = (java.util.Set<?>) typesObj;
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
        int slash = ref.lastIndexOf('/');
        return slash >= 0 ? ref.substring(slash + 1) : ref;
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

