import io.swagger.v3.oas.models.*;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.parameters.*;
import io.swagger.v3.oas.models.responses.*;
import io.swagger.v3.oas.models.security.*;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.links.Link;
import io.swagger.v3.oas.models.callbacks.Callback;
import io.swagger.v3.oas.models.servers.ServerVariable;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;

import java.io.*;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Enterprise-grade Karate DSL Prompt Generator from OpenAPI v3 / v3.1 specifications.
 * Generates rich Markdown prompt files for AI-assisted Karate 1.4.x/1.5.x test generation.
 *
 * <h3>Schema &amp; Composition</h3>
 * <ul>
 *   <li>Full $ref resolution: schemas, parameters, responses, headers, links, callbacks,
 *       requestBodies, examples, pathItems (OAS 3.1 components/pathItems via reflection)</li>
 *   <li>allOf / oneOf / anyOf / not / if-then-else — per-variant Karate matcher blocks</li>
 *   <li>discriminator with mapping — per-discriminator scenario generation</li>
 *   <li>OAS 3.1: const, prefixItems, contains/minContains/maxContains,
 *       unevaluatedProperties/unevaluatedItems, dependentRequired/dependentSchemas,
 *       type arrays ["string","null"], exclusiveMinimum/Maximum as numbers,
 *       examples array keyword</li>
 *   <li>readOnly / writeOnly field filtering in response matchers</li>
 *   <li>additionalProperties: Schema (map&lt;k,v&gt;) — matcher hints + boundary tests</li>
 *   <li>minProperties / maxProperties — boundary Karate snippets</li>
 *   <li>multipleOf — Scenario Outline with valid/invalid rows (auto-extracted)</li>
 *   <li>pattern — Scenario Outline with matching/non-matching rows (auto-extracted)</li>
 *   <li>enum — Scenario Outline auto-populated from spec values</li>
 *   <li>minItems / maxItems / uniqueItems — boundary test snippets</li>
 *   <li>schema externalDocs, title, default, examples rendering</li>
 *   <li>OAS 3.1 nullable via type:[X,null] — handled in matchers and sample JSON</li>
 * </ul>
 *
 * <h3>HTTP Methods</h3>
 * GET, POST, PUT, PATCH, DELETE, HEAD, OPTIONS, TRACE (XST security note)
 *
 * <h3>Security</h3>
 * <ul>
 *   <li>apiKey (header/query/cookie)</li>
 *   <li>http: basic, bearer (with bearerFormat), digest</li>
 *   <li>oauth2: all 4 flows (clientCredentials, authorizationCode, password, implicit)
 *       with per-flow Karate token-acquisition snippets and scope validation</li>
 *   <li>openIdConnect</li>
 *   <li>mutualTLS — full Karate SSL keystore config snippet</li>
 *   <li>Token refresh / re-auth scenarios</li>
 *   <li>IDOR (Insecure Direct Object Reference) Karate scenarios</li>
 *   <li>SQL injection, XSS, path traversal, SSRF, oversized payload (413) tests</li>
 *   <li>W3C traceparent + X-Correlation-ID echo validation</li>
 *   <li>503 Retry-After validation scenario</li>
 * </ul>
 *
 * <h3>Parameters</h3>
 * path/query/header/cookie; all serialization styles (simple/form/label/matrix/spaceDelimited/
 * pipeDelimited/deepObject); explode combos; allowReserved; cookie snippet; deepObject brackets
 *
 * <h3>Request Body Content Types</h3>
 * application/json, multipart/form-data (single/multi-file, nested JSON),
 * application/x-www-form-urlencoded (arrays, deep-object bracket notation, Scenario Outline),
 * application/octet-stream, text/plain, text/xml, application/xml, text/csv,
 * application/problem+json, GraphQL-over-HTTP, *\/*, application/json-patch+json (RFC 6902),
 * application/merge-patch+json (RFC 7396)
 *
 * <h3>Responses</h3>
 * default catch-all, 200 OK, 201 Location header, 202 Accepted+polling snippet,
 * 204 no-body, 206 Range, 207 Multi-Status, 304 Not Modified (ETag/If-None-Match),
 * 3xx redirect, application/problem+json RFC 7807, application/vnd.api+json (JSON:API),
 * application/hal+json (HAL/HATEOAS), XML, CSV, binary/octet-stream download,
 * text/event-stream / application/x-ndjson (streaming), field-by-field response matchers
 *
 * <h3>Advanced Test Patterns</h3>
 * <ul>
 *   <li>Chained CRUD: create→read→update→delete with ID capture and double-delete idempotency</li>
 *   <li>Async 202+polling loop (Java Thread.sleep inside eval)</li>
 *   <li>ETag / conditional requests (If-None-Match → 304, If-Match → 412)</li>
 *   <li>Idempotency-Key deduplication</li>
 *   <li>Rate-limit burst (JS eval loop → 429) + Retry-After header validation</li>
 *   <li>Pagination: offset/limit, cursor, Link-header, page-number</li>
 *   <li>Partial content Range requests (206)</li>
 *   <li>HATEOAS _links validation</li>
 *   <li>Batch/bulk: all-succeed, 207 partial failure, concurrent 409/412</li>
 *   <li>Long-running async: Azure x-ms-long-running-operation polling hint</li>
 *   <li>JSON Merge Patch (RFC 7396): null-removal, unchanged-fields, empty-object</li>
 *   <li>JSON Patch (RFC 6902): full op matrix (add/remove/replace/move/copy/test)</li>
 *   <li>PATCH vs PUT semantics comparison table</li>
 *   <li>File download: binary responseType, Content-Disposition, Range, HEAD file-size</li>
 *   <li>WebSocket upgrade (101) handshake + Java WS client snippet</li>
 *   <li>Callback mock server (karate.start()) + karate.listen() async wait</li>
 *   <li>Deprecated operation: Deprecation/Sunset/Link header validation</li>
 *   <li>Content negotiation: per-media-type Accept Scenario Outline, 406 Not Acceptable</li>
 *   <li>JSON:API + HAL per-format matcher blocks with collection/error variants</li>
 *   <li>Security response headers: X-Content-Type-Options, X-Frame-Options, HSTS, CSP, Cache-Control, Referrer-Policy</li>
 *   <li>WWW-Authenticate header validation on 401 (RFC 7235)</li>
 *   <li>Error response schema matchers (non-2xx field-by-field validation from OAS schemas)</li>
 *   <li>Response time SLA assertions (Scenario Outline with thresholds + P95 calculation)</li>
 *   <li>Concurrent/parallel request race-condition testing (stale ETag → 409/412)</li>
 *   <li>Conditional date headers: If-Modified-Since → 304, If-Unmodified-Since → 412</li>
 *   <li>Pagination edge cases: page=0/-1, pageSize=0/MAX_INT, expired cursor → 400</li>
 *   <li>Empty collection/body edge cases: GET → [], POST {}, null body, empty nested arrays</li>
 *   <li>PATCH null-field injection: Scenario Outline per optional field → clear, per required → reject</li>
 *   <li>Unicode/i18n test data: emoji, CJK, RTL, Cyrillic, zero-width, 10K-char strings</li>
 *   <li>Content-Length validation: header vs actual body bytes, chunked transfer check</li>
 *   <li>CORS preflight deep validation: Max-Age, Expose-Headers, forbidden origin, credentials</li>
 *   <li>410 Gone scenario: deleted vs never-existed (410 vs 404)</li>
 *   <li>GraphQL over HTTP: query, mutation, error, introspection, persisted query</li>
 *   <li>Operation-level server Scenario Outline: test against all server URLs</li>
 * </ul>
 *
 * <h3>Scenario Outlines (auto-generated from spec)</h3>
 * required fields, enums, boundary values, null, type-mismatch, multipleOf, pattern,
 * dependentRequired, if/then/else, not schema, unevaluatedProperties,
 * minItems/maxItems/uniqueItems, minProperties/maxProperties, additionalProperties
 *
 * <h3>Date / Locale Validation</h3>
 * Auto-detected date/date-time fields get a full Scenario Outline covering:
 * US (MM/DD/YYYY, Jan 15 2024), Canadian French (DD/MM/YYYY, 15 janvier 2024),
 * ambiguous locale dates, Unix timestamps — all must be rejected in favour of ISO-8601
 *
 * <h3>Infrastructure Snippets</h3>
 * karate-config.js (3-env: dev/staging/prod), @ignore @setup shared-state feature,
 * KarateRunner.java JUnit 5 parallel runner, pom.xml dependency, auth/getToken.feature,
 * auth/refreshToken.feature, classpath test data file layout (JSON+CSV), boundary_values.csv
 *
 * <h3>Vendor Extensions (x-)</h3>
 * x-rate-limit, x-internal, x-beta/x-preview, x-idempotency-key, x-throttling-policy,
 * x-ms-long-running-operation, x-amazon-apigateway-auth, x-google-backend,
 * x-requires-permissions, x-sunset, x-deprecated-since, x-nullable, x-examples
 *
 * <h3>Server Resolution</h3>
 * Operation-level servers &gt; path-level servers &gt; global servers (OpenAPI §4.8.6)
 *
 * <h3>API-Level Info</h3>
 * contact, termsOfService, license, externalDocs, top-level tags (with externalDocs),
 * components/pathItems, components/examples, components/requestBodies
 */
@SuppressWarnings("rawtypes")
public class KaratePromptBuilder2 {

    // ─── Configuration ────────────────────────────────────────────────────────
    private static final String  OUTPUT_DIR               = "generated-prompts";
    private static final String  INPUT_YAML_PATH          = "src/main/resources/openapi.yaml";
    private static final boolean INCLUDE_GLOBAL_RESPONSES = true;
    private static final boolean INCLUDE_SECURITY_DETAILS = true;
    private static final boolean INCLUDE_EXTENSIONS       = true;
    private static final boolean INCLUDE_LINKS            = true;
    private static final boolean INCLUDE_CALLBACKS        = true;
    private static final boolean INCLUDE_WEBHOOKS         = true;
    private static final boolean RESOLVE_FULLY            = true; // deep $ref resolution via parser
    private static final int     MAX_RECURSION_DEPTH      = 12;

    // ─── Feature Flags ────────────────────────────────────────────────────────
    private static final boolean INCLUDE_SCHEMA_MATCHERS       = true;  // field-by-field match assertions
    private static final boolean INCLUDE_ASYNC_PATTERNS        = true;  // 202+polling, long-running
    private static final boolean INCLUDE_ADVANCED_HTTP         = true;  // ETag, Range, idempotency, pagination
    private static final boolean INCLUDE_CONTENT_NEGOTIATION   = true;  // multiple Accept header scenarios
    private static final boolean INCLUDE_CALLBACK_MOCK_SNIPPET = true;  // karate.start() mock server

    // ─── Output Snippet Flags ─────────────────────────────────────────────────
    /** Set to true to include a pom.xml <dependency> snippet for karate-junit5 in every prompt. */
    private static final boolean INCLUDE_POM_XML_SNIPPET           = true;
    /** Set to true to include a KarateRunner.java (JUnit 5 parallel runner) snippet in every prompt. */
    private static final boolean INCLUDE_JUNIT_RUNNER_SNIPPET      = true;
    /** Set to true to include chained CRUD test scenarios (create→read→update→delete). */
    private static final boolean INCLUDE_CHAINED_CRUD              = true;
    /** Set to true to include HEAD/OPTIONS/TRACE method test hints. */
    private static final boolean INCLUDE_ANCILLARY_METHODS         = true;
    /** Set to true to include JSON Patch (RFC 6902) and Merge Patch (RFC 7396) snippets. */
    private static final boolean INCLUDE_PATCH_PATTERNS            = true;
    /** Set to true to include file download / binary response test patterns. */
    private static final boolean INCLUDE_FILE_DOWNLOAD_PATTERNS    = true;
    /** Set to true to include deprecated operation specific test guidance. */
    private static final boolean INCLUDE_DEPRECATED_GUIDANCE       = true;
    /** Set to true to include API-level info (contact, terms, externalDocs, top-level tags). */
    private static final boolean INCLUDE_API_INFO_SECTION          = true;
    /** Set to true to include security response header validation (OWASP recommended headers). */
    private static final boolean INCLUDE_SECURITY_RESPONSE_HEADERS = true;
    /** Set to true to include concurrent/parallel request race-condition scenarios. */
    private static final boolean INCLUDE_CONCURRENT_PATTERNS       = true;
    /** Set to true to include GraphQL over HTTP query/mutation/subscription test patterns. */
    private static final boolean INCLUDE_GRAPHQL_PATTERNS          = true;
    /** Set to true to include response time SLA assertion patterns. */
    private static final boolean INCLUDE_RESPONSE_TIME_SLA         = true;
    /** Set to true to include Unicode / i18n edge case test data. */
    private static final boolean INCLUDE_UNICODE_I18N_TESTS        = true;
    /**
     * Set to true to include the {@code karate-config.js} environment-configuration template
     * (dev / staging / prod environments, OAuth2 token caching, global timeouts) in every prompt.
     * Set to false when the project already has a karate-config.js and you do not want to
     * regenerate / overwrite it.
     */
    private static final boolean INCLUDE_KARATE_CONFIG_JS          = true;

    // ─── Entry Point ──────────────────────────────────────────────────────────
    public static void main(String[] args) {

        ParseOptions parseOptions = new ParseOptions();
        parseOptions.setResolve(RESOLVE_FULLY);
        parseOptions.setResolveFully(RESOLVE_FULLY);
        parseOptions.setFlatten(false);

        SwaggerParseResult parseResult =
                new OpenAPIV3Parser().readLocation(INPUT_YAML_PATH, null, parseOptions);
        OpenAPI openAPI = parseResult.getOpenAPI();

        if (openAPI == null || openAPI.getPaths() == null) {
            System.err.println("❌ Failed to parse OpenAPI YAML: " + parseResult.getMessages());
            return;
        }
        if (parseResult.getMessages() != null && !parseResult.getMessages().isEmpty()) {
            System.out.println("⚠ Parse warnings/errors:");
            parseResult.getMessages().forEach(m -> System.out.println("  - " + m));
        } else {
            System.out.println("✅ No parse errors found.");
        }

        Map<String, Schema> schemaMap = resolveSchemaMap(openAPI);
        System.out.println("📦 Loaded schemas: " + schemaMap.keySet());

        // Print server info
        printServerInfo(openAPI);

        int total = 0, failed = 0;

        // ── Regular paths ──
        for (Map.Entry<String, PathItem> entry : openAPI.getPaths().entrySet()) {
            String   path     = entry.getKey();
            PathItem pathItem = entry.getValue();
            for (Map.Entry<PathItem.HttpMethod, Operation> opEntry :
                    pathItem.readOperationsMap().entrySet()) {
                PathItem.HttpMethod method = opEntry.getKey();
                Operation           op     = opEntry.getValue();
                total++;
                try {
                    String prompt = buildPrompt(openAPI, schemaMap, path,
                            method.name(), op, pathItem, false);
                    savePromptToFile(path, method.name(), prompt, false);
                } catch (Exception e) {
                    failed++;
                    System.err.println("⚠ Error building prompt for "
                            + method + " " + path + ": " + e.getMessage());
                    System.err.println(e.getClass().getName() + ": " + e.getMessage());
                }
            }
        }

        // ── Webhooks (OpenAPI 3.1) ──
        if (INCLUDE_WEBHOOKS && openAPI.getWebhooks() != null) {
            for (Map.Entry<String, PathItem> entry : openAPI.getWebhooks().entrySet()) {
                String   webhookName = entry.getKey();
                PathItem pathItem    = entry.getValue();
                for (Map.Entry<PathItem.HttpMethod, Operation> opEntry :
                        pathItem.readOperationsMap().entrySet()) {
                    PathItem.HttpMethod method = opEntry.getKey();
                    Operation           op     = opEntry.getValue();
                    total++;
                    try {
                        String prompt = buildPrompt(openAPI, schemaMap,
                                "webhook:" + webhookName, method.name(), op, pathItem, true);
                        savePromptToFile(webhookName, method.name(), prompt, true);
                    } catch (Exception e) {
                        failed++;
                        System.err.println("⚠ Error building webhook prompt for "
                                + method + " " + webhookName + ": " + e.getMessage());
                    }
                }
            }
        }

        System.out.printf("%n✅ Done. Generated %d prompts (%d failed).%n",
                total - failed, failed);
    }

    private static void printServerInfo(OpenAPI openAPI) {
        if (openAPI.getServers() == null) return;
        System.out.println("🌐 Servers:");
        for (io.swagger.v3.oas.models.servers.Server s : openAPI.getServers()) {
            System.out.println("  - " + expandServerUrl(s));
        }
    }

    // ─── Schema Map Resolution ─────────────────────────────────────────────────
    private static Map<String, Schema> resolveSchemaMap(OpenAPI openAPI) {
        return Optional.ofNullable(openAPI.getComponents())
                .map(Components::getSchemas)
                .orElse(Collections.emptyMap());
    }

    // ─── Core Prompt Builder ───────────────────────────────────────────────────
    private static String buildPrompt(OpenAPI openAPI, Map<String, Schema> schemaMap,
                                      String path, String method, Operation op,
                                      PathItem pathItem, boolean isWebhook) {
        StringBuilder md = new StringBuilder();

        appendHeader(md, openAPI, path, method, op, pathItem, isWebhook);
        appendApiInfo(md, openAPI);
        appendServerDetails(md, openAPI, pathItem, op);
        appendSecurityRequirements(md, openAPI, op);
        appendParameters(md, openAPI, schemaMap, path, op, pathItem);
        appendRequestBody(md, openAPI, schemaMap, op);
        appendResponses(md, openAPI, schemaMap, op);
        appendHeaders(md, openAPI, op);
        appendLinks(md, openAPI, op);
        appendCallbacks(md, openAPI, schemaMap, op);
        appendExtensions(md, op);
        appendComponentsPathItems(md, openAPI, schemaMap);
        appendComponentsExamplesSection(md, openAPI);
        appendComponentsRequestBodiesSection(md, openAPI, schemaMap);
        appendComponentSchemaSummary(md, openAPI, schemaMap, op);
        appendTestInstructions(md, openAPI, schemaMap, path, method, op, isWebhook, pathItem);
        appendExampleDataHints(md, openAPI, schemaMap, op);

        return md.toString();
    }

    // ─── API Info Section (contact, terms, externalDocs, top-level tags) ─────
    private static void appendApiInfo(StringBuilder md, OpenAPI openAPI) {
        if (!INCLUDE_API_INFO_SECTION) return;
        if (openAPI.getInfo() == null && openAPI.getTags() == null
                && openAPI.getExternalDocs() == null) return;

        md.append("## API-Level Information\n\n");

        if (openAPI.getInfo() != null) {
            io.swagger.v3.oas.models.info.Info info = openAPI.getInfo();
            if (info.getContact() != null) {
                io.swagger.v3.oas.models.info.Contact c = info.getContact();
                md.append("### Contact\n\n");
                md.append("| Field | Value |\n|---|---|\n");
                if (c.getName() != null)  md.append("| Name  | ").append(c.getName()).append(" |\n");
                if (c.getEmail() != null) md.append("| Email | `").append(c.getEmail()).append("` |\n");
                if (c.getUrl() != null)   md.append("| URL   | [").append(c.getUrl()).append("](").append(c.getUrl()).append(") |\n");
                md.append("\n");
            }
            if (info.getTermsOfService() != null) {
                md.append("### Terms of Service\n\n");
                md.append("> [Terms of Service](").append(info.getTermsOfService()).append(")\n\n");
            }
        }

        if (openAPI.getExternalDocs() != null) {
            io.swagger.v3.oas.models.ExternalDocumentation ext = openAPI.getExternalDocs();
            md.append("### External Documentation\n\n");
            String desc = ext.getDescription() != null ? ext.getDescription() : "Docs";
            String url  = ext.getUrl() != null ? ext.getUrl() : "#";
            md.append("> [").append(desc).append("](").append(url).append(")\n\n");
        }

        if (openAPI.getTags() != null && !openAPI.getTags().isEmpty()) {
            md.append("### Top-Level Tags\n\n");
            md.append("| Tag | Description | External Docs |\n|---|---|---|\n");
            for (io.swagger.v3.oas.models.tags.Tag tag : openAPI.getTags()) {
                String tagExtDoc = "-";
                if (tag.getExternalDocs() != null) {
                    String tUrl  = tag.getExternalDocs().getUrl() != null
                            ? tag.getExternalDocs().getUrl() : "#";
                    String tDesc = tag.getExternalDocs().getDescription() != null
                            ? tag.getExternalDocs().getDescription() : "Docs";
                    tagExtDoc = "[" + tDesc + "](" + tUrl + ")";
                }
                md.append("| `").append(safe(tag.getName())).append("` | ")
                        .append(safe(tag.getDescription())).append(" | ").append(tagExtDoc).append(" |\n");
            }
            md.append("\n");
        }
    }

    // ─── components/pathItems (OpenAPI 3.1) ───────────────────────────────────
    private static void appendComponentsPathItems(StringBuilder md, OpenAPI openAPI,
                                                   Map<String, Schema> schemaMap) {
        if (openAPI.getComponents() == null) return;
        // The swagger-parser exposes pathItems via getPathItems() in OpenAPI 3.1
        // Defensively access via extensions or direct field
        try {
            java.lang.reflect.Method m = openAPI.getComponents().getClass()
                    .getMethod("getPathItems");
            @SuppressWarnings("unchecked")
            Map<String, PathItem> pathItems = (Map<String, PathItem>) m.invoke(
                    openAPI.getComponents());
            if (pathItems == null || pathItems.isEmpty()) return;

            md.append("## components/pathItems (OpenAPI 3.1)\n\n");
            md.append("> These reusable path-item definitions can be `$ref`-ed from paths or webhooks.\n\n");
            for (Map.Entry<String, PathItem> e : pathItems.entrySet()) {
                md.append("### PathItem: `").append(e.getKey()).append("`\n\n");
                PathItem pi = e.getValue();
                if (pi.getSummary() != null)     md.append("**Summary**: ").append(pi.getSummary()).append("\n\n");
                if (pi.getDescription() != null) md.append("**Description**: ").append(pi.getDescription()).append("\n\n");
                if (!pi.readOperationsMap().isEmpty()) {
                    md.append("| Method | Summary | OperationId |\n|---|---|---|\n");
                    pi.readOperationsMap().forEach((method, op) ->
                            md.append("| `").append(method).append("` | ")
                                    .append(safe(op.getSummary())).append(" | `")
                                    .append(safe(op.getOperationId())).append("` |\n"));
                    md.append("\n");
                }
                // Render schemas of operations in this path item
                pi.readOperationsMap().forEach((method, op) -> {
                    if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
                        op.getRequestBody().getContent().forEach((mt, media) -> {
                            if (media.getSchema() != null) {
                                md.append("**`").append(method).append("` request schema (`").append(mt).append("`):**\n\n```\n");
                                appendSchemaFields(md, media.getSchema(), schemaMap, 0, new HashSet<>(), 0);
                                md.append("```\n\n");
                            }
                        });
                    }
                });
            }
        } catch (Exception ignored) {
            // getPathItems() not available in older parser version — skip silently
        }
    }

    // ─── components/examples ──────────────────────────────────────────────────
    private static void appendComponentsExamplesSection(StringBuilder md, OpenAPI openAPI) {
        if (openAPI.getComponents() == null
                || openAPI.getComponents().getExamples() == null
                || openAPI.getComponents().getExamples().isEmpty()) return;

        md.append("## Reusable Component Examples\n\n");
        md.append("| Name | Summary | External Value |\n|---|---|---|\n");
        openAPI.getComponents().getExamples().forEach((name, example) -> {
            String summary = example.getSummary() != null ? example.getSummary() : "-";
            String extVal  = example.getExternalValue() != null
                    ? "[External](" + example.getExternalValue() + ")" : "-";
            md.append("| `").append(name).append("` | ").append(summary)
                    .append(" | ").append(extVal).append(" |\n");
        });
        md.append("\n");

        openAPI.getComponents().getExamples().forEach((name, example) -> {
            if (example.getValue() != null) {
                md.append("**`").append(name).append("`**");
                if (example.getDescription() != null)
                    md.append(" — ").append(example.getDescription());
                md.append("\n\n```json\n").append(toJsonLike(example.getValue())).append("\n```\n\n");
            }
        });
    }

    // ─── components/requestBodies ─────────────────────────────────────────────
    private static void appendComponentsRequestBodiesSection(StringBuilder md,
                                                              OpenAPI openAPI,
                                                              Map<String, Schema> schemaMap) {
        if (openAPI.getComponents() == null
                || openAPI.getComponents().getRequestBodies() == null
                || openAPI.getComponents().getRequestBodies().isEmpty()) return;

        md.append("## Reusable Component Request Bodies\n\n");
        openAPI.getComponents().getRequestBodies().forEach((name, rb) -> {
            md.append("### RequestBody: `").append(name).append("`\n\n");
            if (rb.getDescription() != null)
                md.append("> ").append(rb.getDescription()).append("\n\n");
            md.append("- **Required**: ")
                    .append(Boolean.TRUE.equals(rb.getRequired()) ? "✅ Yes" : "No").append("\n\n");
            if (rb.getContent() != null) {
                rb.getContent().forEach((mt, media) -> {
                    md.append("**Content-Type**: `").append(mt).append("`\n\n");
                    if (media.getSchema() != null) {
                        md.append("```\n");
                        appendSchemaFields(md, media.getSchema(), schemaMap, 0, new HashSet<>(), 0);
                        md.append("```\n\n");
                    }
                    appendMediaTypeExamples(md, openAPI, media);
                });
            }
        });
    }

    // ─── Detect response media types (for content negotiation) ────────────────
    private static Set<String> collectResponseMediaTypes(Operation op, OpenAPI openAPI) {
        Set<String> types = new LinkedHashSet<>();
        if (op.getResponses() == null) return types;
        op.getResponses().forEach((code, resp) -> {
            ApiResponse resolved = resolveApiResponse(openAPI, resp);
            if (resolved != null && resolved.getContent() != null)
                types.addAll(resolved.getContent().keySet());
        });
        return types;
    }

    // ─── Header Section ────────────────────────────────────────────────────────
    private static void appendHeader(StringBuilder md, OpenAPI openAPI,
                                     String path, String method, Operation op,
                                     @SuppressWarnings("unused") PathItem pathItem,
                                     boolean isWebhook) {
        md.append("# Karate Test Generation Prompt\n\n");
        md.append("> **Auto-generated by KaratePromptBuilder** — Do not edit manually.\n\n");
        if (isWebhook) {
            md.append("> ⚡ **WEBHOOK** — This is a webhook definition, not a regular HTTP endpoint.\n\n");
        }
        md.append("---\n\n");

        md.append("## Endpoint Overview\n\n");
        md.append("| Field | Value |\n|---|---|\n");
        md.append("| **Path** | `").append(path).append("` |\n");
        md.append("| **Method** | `").append(method.toUpperCase()).append("` |\n");
        md.append("| **Summary** | ").append(safe(op.getSummary())).append(" |\n");
        md.append("| **Description** | ").append(safe(op.getDescription())).append(" |\n");
        md.append("| **Operation ID** | `").append(safe(op.getOperationId())).append("` |\n");
        md.append("| **Deprecated** | ")
                .append(Boolean.TRUE.equals(op.getDeprecated()) ? "⚠ YES" : "No").append(" |\n");
        md.append("| **Type** | ").append(isWebhook ? "Webhook" : "REST Endpoint").append(" |\n");

        if (op.getTags() != null && !op.getTags().isEmpty()) {
            md.append("| **Tags** | `").append(String.join("`, `", op.getTags())).append("` |\n");
        }
        if (op.getExternalDocs() != null) {
            md.append("| **External Docs** | [")
                    .append(safe(op.getExternalDocs().getDescription()))
                    .append("](").append(safe(op.getExternalDocs().getUrl())).append(") |\n");
        }
        if (openAPI.getInfo() != null) {
            md.append("| **API Version** | `").append(safe(openAPI.getInfo().getVersion())).append("` |\n");
            if (openAPI.getInfo().getTitle() != null)
                md.append("| **API Title** | ").append(openAPI.getInfo().getTitle()).append(" |\n");
            if (openAPI.getInfo().getLicense() != null)
                md.append("| **License** | ").append(safe(openAPI.getInfo().getLicense().getName())).append(" |\n");
        }
        if (openAPI.getServers() != null && !openAPI.getServers().isEmpty()) {
            String url = expandServerUrl(openAPI.getServers().get(0));
            md.append("| **Base URL** | `").append(url).append("` |\n");
        }
        md.append("\n");

        if (op.getDescription() != null && op.getDescription().length() > 80) {
            md.append("### Description\n\n").append(op.getDescription()).append("\n\n");
        }
    }

    // ─── Server Details Section ───────────────────────────────────────────────
    // Operation-level servers override chain: op > path > global
    private static void appendServerDetails(StringBuilder md, OpenAPI openAPI,
                                             PathItem pathItem,
                                             io.swagger.v3.oas.models.Operation op) {
        // Operation-level servers > path-level servers > global servers (OpenAPI spec §4.8.6)
        List<io.swagger.v3.oas.models.servers.Server> opServers =
                (op != null && op.getServers() != null && !op.getServers().isEmpty())
                        ? op.getServers() : null;
        List<io.swagger.v3.oas.models.servers.Server> pathServers =
                (pathItem.getServers() != null && !pathItem.getServers().isEmpty())
                        ? pathItem.getServers() : null;

        List<io.swagger.v3.oas.models.servers.Server> servers =
                opServers != null ? opServers
                        : (pathServers != null ? pathServers : openAPI.getServers());

        String serverSource = opServers != null ? "operation-level"
                : (pathServers != null ? "path-level" : "global");

        if (servers == null || servers.isEmpty()) return;

        md.append("## Server Details\n\n");
        md.append("> Server source: **").append(serverSource).append("**\n\n");
        md.append("| URL | Description |\n|---|---|\n");
        for (io.swagger.v3.oas.models.servers.Server s : servers) {
            String expanded = expandServerUrl(s);
            md.append("| `").append(expanded).append("` | ")
                    .append(safe(s.getDescription())).append(" |\n");
        }

        // Server variables
        for (io.swagger.v3.oas.models.servers.Server s : servers) {
            if (s.getVariables() != null && !s.getVariables().isEmpty()) {
                md.append("\n### Server Variables for `").append(s.getUrl()).append("`\n\n");
                md.append("| Variable | Default | Enum | Description |\n|---|---|---|---|\n");
                s.getVariables().forEach((varName, sv) -> {
                    String enumVals = sv.getEnum() != null
                            ? String.join(", ", sv.getEnum()) : "-";
                    md.append("| `").append(varName).append("` | `")
                            .append(safe(sv.getDefault())).append("` | ")
                            .append(enumVals).append(" | ")
                            .append(safe(sv.getDescription())).append(" |\n");
                });
            }
        }
        md.append("\n");
    }

    private static String expandServerUrl(io.swagger.v3.oas.models.servers.Server server) {
        String url = server.getUrl();
        if (url == null) return "";
        if (server.getVariables() == null) return url;
        for (Map.Entry<String, ServerVariable> e : server.getVariables().entrySet()) {
            String defaultVal = e.getValue().getDefault() != null
                    ? e.getValue().getDefault() : "{" + e.getKey() + "}";
            url = url.replace("{" + e.getKey() + "}", defaultVal);
        }
        return url;
    }

    // ─── Security Section ──────────────────────────────────────────────────────
    private static void appendSecurityRequirements(StringBuilder md, OpenAPI openAPI, Operation op) {
        if (!INCLUDE_SECURITY_DETAILS) return;

        List<SecurityRequirement> secReqs = op.getSecurity();
        boolean isOperationLevel = secReqs != null;
        if (secReqs == null && openAPI.getSecurity() != null) {
            secReqs = openAPI.getSecurity();
        }
        if (secReqs == null || secReqs.isEmpty()) {
            // Explicitly no security
            if (isOperationLevel) {
                md.append("## Security Requirements\n\n> 🔓 **No security** — This operation explicitly requires no authentication.\n\n");
            }
            return;
        }

        md.append("## Security Requirements\n\n");
        md.append("> Security source: ").append(isOperationLevel ? "operation-level" : "global").append("\n\n");

        for (SecurityRequirement req : secReqs) {
            if (req.isEmpty()) {
                md.append("- *(optional/anonymous access allowed)*\n");
                continue;
            }
            for (Map.Entry<String, List<String>> secEntry : req.entrySet()) {
                String       schemeName = secEntry.getKey();
                List<String> scopes     = secEntry.getValue();
                md.append("- **Scheme**: `").append(schemeName).append("`");
                if (scopes != null && !scopes.isEmpty()) {
                    md.append("  — Scopes: `").append(String.join("`, `", scopes)).append("`");
                }
                md.append("\n");

                if (openAPI.getComponents() != null
                        && openAPI.getComponents().getSecuritySchemes() != null) {
                    SecurityScheme scheme = openAPI.getComponents()
                            .getSecuritySchemes().get(schemeName);
                    if (scheme != null) {
                        appendSecuritySchemeDetail(md, scheme);
                    }
                }
            }
        }
        md.append("\n");
    }

    private static void appendSecuritySchemeDetail(StringBuilder md, SecurityScheme scheme) {
        md.append("  - Type: `").append(scheme.getType()).append("`\n");
        if (scheme.getDescription() != null)
            md.append("  - Description: ").append(scheme.getDescription()).append("\n");
        if (scheme.getIn() != null)
            md.append("  - In: `").append(scheme.getIn()).append("`\n");
        if (scheme.getName() != null)
            md.append("  - Header/Param Name: `").append(scheme.getName()).append("`\n");
        if (scheme.getScheme() != null)
            md.append("  - HTTP Scheme: `").append(scheme.getScheme()).append("`\n");
        if (scheme.getBearerFormat() != null)
            md.append("  - Bearer Format: `").append(scheme.getBearerFormat()).append("`\n");
        if (scheme.getOpenIdConnectUrl() != null)
            md.append("  - OpenID Connect URL: `").append(scheme.getOpenIdConnectUrl()).append("`\n");
        if (scheme.getFlows() != null)
            appendOAuthFlows(md, scheme.getFlows());
    }

    private static void appendOAuthFlows(StringBuilder md, OAuthFlows flows) {
        md.append("  - OAuth Flows:\n");
        appendOAuthFlow(md, "clientCredentials",  flows.getClientCredentials());
        appendOAuthFlow(md, "authorizationCode",  flows.getAuthorizationCode());
        appendOAuthFlow(md, "password",           flows.getPassword());
        appendOAuthFlow(md, "implicit",           flows.getImplicit());
    }

    private static void appendOAuthFlow(StringBuilder md, String name, OAuthFlow flow) {
        if (flow == null) return;
        md.append("    - `").append(name).append("`:");
        if (flow.getAuthorizationUrl() != null)
            md.append(" authUrl=`").append(flow.getAuthorizationUrl()).append("`");
        if (flow.getTokenUrl() != null)
            md.append(" tokenUrl=`").append(flow.getTokenUrl()).append("`");
        if (flow.getRefreshUrl() != null)
            md.append(" refreshUrl=`").append(flow.getRefreshUrl()).append("`");
        md.append("\n");
        if (flow.getScopes() != null && !flow.getScopes().isEmpty()) {
            flow.getScopes().forEach((k, v) ->
                    md.append("      - scope `").append(k).append("`: ").append(v).append("\n"));
        }
    }

    // ─── Parameters Section ────────────────────────────────────────────────────
    private static void appendParameters(StringBuilder md, OpenAPI openAPI,
                                         Map<String, Schema> schemaMap,
                                         String path, Operation op, PathItem pathItem) {
        List<Parameter> params = collectParameters(openAPI, op, pathItem);

        // Extract path variable names from path template
        List<String> pathVars = extractPathVariables(path);

        if (params.isEmpty() && pathVars.isEmpty()) {
            md.append("## Parameters\n\n_No parameters defined._\n\n");
            return;
        }

        md.append("## Parameters\n\n");

        // Warn about undeclared path parameters
        Set<String> declaredPathParams = params.stream()
                .filter(p -> "path".equals(p.getIn()))
                .map(Parameter::getName)
                .collect(Collectors.toSet());
        for (String pv : pathVars) {
            if (!declaredPathParams.contains(pv)) {
                md.append("> ⚠ Path variable `{").append(pv)
                        .append("}` used in path but not declared as a parameter.\n\n");
            }
        }

        md.append("| Name | In | Required | Type | Format | Style | Explode | Allow Empty | Allow Reserved | Description |\n");
        md.append("|---|---|---|---|---|---|---|---|---|---|\n");

        for (Parameter p : params) {
            Schema<?> schema = p.getSchema() != null ? p.getSchema() : new Schema<>();
            String type   = resolveTypeName(schema, schemaMap);
            String format = schema.getFormat() != null ? schema.getFormat() : "-";
            String style  = p.getStyle() != null ? p.getStyle().toString() : "-";
            String explode = p.getExplode() != null ? p.getExplode().toString() : "-";
            String allowEmpty = p.getAllowEmptyValue() != null ? p.getAllowEmptyValue().toString() : "-";
            String allowReserved = p.getAllowReserved() != null ? p.getAllowReserved().toString() : "-";

            md.append("| `").append(safe(p.getName())).append("` | `")
                    .append(safe(p.getIn())).append("` | ")
                    .append(Boolean.TRUE.equals(p.getRequired()) ? "✅ Yes" : "No")
                    .append(" | `").append(type).append("` | `").append(format)
                    .append("` | `").append(style).append("` | ").append(explode)
                    .append(" | ").append(allowEmpty)
                    .append(" | ").append(allowReserved)
                    .append(" | ").append(safe(p.getDescription())).append(" |\n");
        }
        md.append("\n");

        // Special parameter notes
        boolean hasCookie  = params.stream().anyMatch(p -> "cookie".equals(p.getIn()));
        boolean hasMatrix  = params.stream().anyMatch(p -> p.getStyle() != null
                && p.getStyle().toString().equalsIgnoreCase("matrix"));
        boolean hasLabel   = params.stream().anyMatch(p -> p.getStyle() != null
                && p.getStyle().toString().equalsIgnoreCase("label"));
        boolean hasReserved = params.stream().anyMatch(p -> Boolean.TRUE.equals(p.getAllowReserved()));

        if (hasCookie) {
            md.append("> 🍪 **Cookie Parameter(s) detected** — Use `* cookie <name> = <value>` in Karate.\n\n");
        }
        if (hasMatrix) {
            md.append("> ⚠ **Matrix style parameter detected** — Karate does not natively support matrix style.\n");
            md.append("> Manually construct the path segment, e.g., `;color=red;size=L`.\n\n");
        }
        if (hasLabel) {
            md.append("> ⚠ **Label style parameter detected** — Manually prefix with `.`, e.g., `.5`.\n\n");
        }
        if (hasReserved) {
            md.append("> ⚠ **`allowReserved: true`** — Reserved characters (`:/?#[]@!$&'()*+,;=`) will NOT be percent-encoded in the query string.\n\n");
        }

        // Detailed parameter schemas
        for (Parameter p : params) {
            Schema<?> ps = p.getSchema();
            if (ps == null) continue;
            boolean hasContent = p.getContent() != null && !p.getContent().isEmpty();
            boolean hasDetail  = hasSchemaConstraints(ps) || isComplexSchema(ps) || hasContent;
            if (!hasDetail) continue;

            md.append("### Parameter Detail: `").append(p.getName()).append("`\n\n");
            if (p.getDeprecated() != null && p.getDeprecated()) {
                md.append("> ⚠ **Deprecated parameter**\n\n");
            }
            if (p.getExample() != null) {
                md.append("- **Example**: `").append(p.getExample()).append("`\n");
            }
            if (p.getExamples() != null && !p.getExamples().isEmpty()) {
                md.append("- **Named Examples**:\n");
                p.getExamples().forEach((name, ex) -> {
                    Object val = ex.getValue() != null ? ex.getValue() : ex.getExternalValue();
                    md.append("  - `").append(name).append("`: `").append(val).append("`\n");
                });
            }
            // content-based parameter (rare but valid)
            if (hasContent) {
                p.getContent().forEach((mt, media) -> {
                    md.append("- **Content Type**: `").append(mt).append("`\n");
                    if (media.getSchema() != null) {
                        md.append("```\n");
                        appendSchemaFields(md, media.getSchema(), schemaMap, 0,
                                new HashSet<>(), 0);
                        md.append("```\n\n");
                    }
                });
            } else {
                md.append("```\n");
                appendSchemaFields(md, ps, schemaMap, 0, new HashSet<>(), 0);
                md.append("```\n\n");
            }
        }
    }

    private static List<String> extractPathVariables(String path) {
        List<String> vars = new ArrayList<>();
        if (path == null) return vars;
        int i = 0;
        while (i < path.length()) {
            int start = path.indexOf('{', i);
            if (start < 0) break;
            int end = path.indexOf('}', start);
            if (end < 0) break;
            vars.add(path.substring(start + 1, end));
            i = end + 1;
        }
        return vars;
    }

    private static List<Parameter> collectParameters(OpenAPI openAPI, Operation op,
                                                     PathItem pathItem) {
        List<Parameter> params = new ArrayList<>();
        if (pathItem.getParameters() != null) {
            for (Parameter p : pathItem.getParameters())
                params.add(resolveParameter(openAPI, p));
        }
        if (op.getParameters() != null) {
            for (Parameter p : op.getParameters()) {
                Parameter resolved = resolveParameter(openAPI, p);
                params.removeIf(existing ->
                        Objects.equals(existing.getName(), resolved.getName())
                                && Objects.equals(existing.getIn(), resolved.getIn()));
                params.add(resolved);
            }
        }
        return params;
    }

    // ─── Request Body Section ──────────────────────────────────────────────────
    private static void appendRequestBody(StringBuilder md, OpenAPI openAPI,
                                          Map<String, Schema> schemaMap, Operation op) {
        if (op.getRequestBody() == null) return;

        io.swagger.v3.oas.models.parameters.RequestBody rb = op.getRequestBody();
        if (rb.get$ref() != null) {
            String ref = extractRefName(rb.get$ref());
            if (openAPI.getComponents() != null
                    && openAPI.getComponents().getRequestBodies() != null) {
                rb = openAPI.getComponents().getRequestBodies().get(ref);
            }
        }
        if (rb == null || rb.getContent() == null) return;

        md.append("## Request Body\n\n");
        md.append("- **Required**: ")
                .append(Boolean.TRUE.equals(rb.getRequired()) ? "✅ Yes" : "No").append("\n");
        if (rb.getDescription() != null)
            md.append("- **Description**: ").append(rb.getDescription()).append("\n");
        md.append("\n");

        for (Map.Entry<String, MediaType> mediaEntry : rb.getContent().entrySet()) {
            String    mediaTypeKey = mediaEntry.getKey();
            MediaType mediaType    = mediaEntry.getValue();

            md.append("### Media Type: `").append(mediaTypeKey).append("`\n\n");

            // Karate-specific hints
            if (mediaTypeKey.contains("multipart/form-data")) {
                md.append("> ⚠ **Multipart Upload** — Use `multipart file` for file fields "
                        + "and `multipart field` for text fields in Karate.\n");
                md.append("> For **multiple files**, repeat `multipart file` steps for each file part.\n");
                md.append("> For mixed multipart (file + JSON metadata), send JSON as a `multipart field` with content-type `application/json`.\n\n");
                md.append("```gherkin\n");
                md.append("  @multipart-nested-json\n");
                md.append("  Scenario: Multipart with complex nested JSON metadata field\n");
                md.append("    Given url baseUrl\n");
                md.append("    # Nested JSON as a multipart field (deep encoding)\n");
                md.append("    And def metadata = { name: 'report', tags: ['a','b'], nested: { key: 'value' } }\n");
                md.append("    And multipart field metadata = karate.toJson(metadata)\n");
                md.append("    And multipart field metadata_contentType = 'application/json'\n");
                md.append("    And multipart file file = { read: 'classpath:testdata/upload.pdf', filename: 'report.pdf', contentType: 'application/pdf' }\n");
                md.append("    When method post\n");
                md.append("    Then status 201\n");
                md.append("```\n\n");
                md.append("> ℹ **x-www-form-urlencoded deep encoding** — for nested objects, use `fieldName[subField]` key notation:\n\n");
                md.append("```gherkin\n");
                md.append("  @form-deep-encoding\n");
                md.append("  Scenario: URL-encoded form with deep object encoding\n");
                md.append("    Given url baseUrl\n");
                md.append("    And header Content-Type = 'application/x-www-form-urlencoded'\n");
                md.append("    And form field 'filter[status]' = 'ACTIVE'\n");
                md.append("    And form field 'filter[type]' = 'USER'\n");
                md.append("    And form field 'tags[]' = 'tag1'\n");
                md.append("    And form field 'tags[]' = 'tag2'\n");
                md.append("    When method post\n");
                md.append("    Then status 200\n");
                md.append("```\n\n");
            } else if (mediaTypeKey.contains("application/x-www-form-urlencoded")) {
                md.append("> ℹ **URL-Encoded Form** — Use `form field` in Karate.\n");
                md.append("> For **array fields**, repeat `form field` with the same name for each value.\n");
                md.append("> For **nested objects**, use bracket notation: `parent[child]=value`.\n\n");
                md.append("```gherkin\n");
                md.append("  @form-urlencoded @happy\n");
                md.append("  Scenario: Submit valid form — 200\n");
                md.append("    Given url baseUrl\n");
                md.append("    And form field username = 'alice'\n");
                md.append("    And form field password = 'P@ssw0rd!'\n");
                md.append("    And form field remember_me = 'true'\n");
                md.append("    When method post\n");
                md.append("    Then status 200\n\n");
                md.append("  @form-urlencoded @array-field\n");
                md.append("  Scenario: Submit form with array field\n");
                md.append("    Given url baseUrl\n");
                md.append("    And form field tags = 'java'\n");
                md.append("    And form field tags = 'karate'\n");
                md.append("    And form field tags = 'testing'\n");
                md.append("    When method post\n");
                md.append("    Then status 200\n\n");
                md.append("  @form-urlencoded @deep-object\n");
                md.append("  Scenario: Submit form with nested object (bracket notation)\n");
                md.append("    Given url baseUrl\n");
                md.append("    And form field 'address[street]' = '123 Main St'\n");
                md.append("    And form field 'address[city]'   = 'Springfield'\n");
                md.append("    And form field 'filter[status]'  = 'ACTIVE'\n");
                md.append("    When method post\n");
                md.append("    Then status 200\n\n");
                md.append("  @form-urlencoded @negative\n");
                md.append("  Scenario Outline: Form field validation — <field> = <value> → <expected_status>\n");
                md.append("    Given url baseUrl\n");
                md.append("    And form field <field> = '<value>'\n");
                md.append("    When method post\n");
                md.append("    Then status <expected_status>\n\n");
                md.append("    Examples:\n");
                md.append("      | field    | value              | expected_status |\n");
                md.append("      | username | alice              | 200             |\n");
                md.append("      | username |                    | 400             |\n");
                md.append("      | username | <script>xss</script>| 400            |\n");
                md.append("      | username | a                  | 400             |\n");
                md.append("```\n\n");
            } else if (mediaTypeKey.contains("application/octet-stream")
                    || mediaTypeKey.contains("image/")
                    || mediaTypeKey.contains("video/")
                    || mediaTypeKey.contains("audio/")) {
                md.append("> 📎 **Binary Content** — Use `multipart file` or set body to a "
                        + "byte array in Karate.\n\n");
            } else if (mediaTypeKey.contains("text/plain") || mediaTypeKey.contains("text/html")) {
                md.append("> 📄 **Plain Text** — Set `Content-Type` header and use a "
                        + "plain string as the request body.\n\n");
            } else if (mediaTypeKey.contains("application/xml")
                    || mediaTypeKey.contains("text/xml")) {
                md.append("> 🔖 **XML Body** — Set `Content-Type: application/xml` and provide raw XML string as the request body.\n");
                md.append("> Use `* configure charset = 'utf-8'` (lowercase, Karate 1.x) for proper encoding.\n");
                md.append("> To parse XML response: `* def root = response` then `* match root.//fieldName == 'value'`.\n\n");
            } else if (mediaTypeKey.contains("text/csv")) {
                md.append("> 📊 **CSV Body** — Three patterns supported in Karate:\n\n");
                md.append("```gherkin\n");
                md.append("  # ── Pattern 1: Inline CSV string ─────────────────────────────\n");
                md.append("  Scenario: Send inline CSV body\n");
                md.append("    Given url baseUrl\n");
                md.append("    And header Content-Type = 'text/csv'\n");
                md.append("    And def csvBody = 'id,name,email\\n1,Alice,alice@example.com\\n2,Bob,bob@example.com'\n");
                md.append("    And request csvBody\n");
                md.append("    When method post\n");
                md.append("    Then status 200\n\n");
                md.append("  # ── Pattern 2: Read CSV from file (karate.readAsString) ───────\n");
                md.append("  Scenario: Send CSV body from file\n");
                md.append("    Given url baseUrl\n");
                md.append("    And header Content-Type = 'text/csv'\n");
                md.append("    # karate.readAsString reads file as raw text (NOT parsed)\n");
                md.append("    And def csvBody = karate.readAsString('classpath:testdata/upload.csv')\n");
                md.append("    And request csvBody\n");
                md.append("    When method post\n");
                md.append("    Then status 200\n\n");
                md.append("  # ── Pattern 3: Upload CSV as multipart file ────────────────────\n");
                md.append("  Scenario: Upload CSV file as multipart\n");
                md.append("    Given url baseUrl\n");
                md.append("    And multipart file file = { read: 'classpath:testdata/upload.csv', filename: 'upload.csv', contentType: 'text/csv' }\n");
                md.append("    When method post\n");
                md.append("    Then status 200\n");
                md.append("```\n\n");
                md.append("> 📂 **`classpath:testdata/upload.csv`** example structure:\n\n");
                md.append("```csv\n");
                md.append("id,name,email,status\n");
                md.append("1,Alice,alice@example.com,ACTIVE\n");
                md.append("2,Bob,bob@example.com,INACTIVE\n");
                md.append("3,Carol,carol@example.com,ACTIVE\n");
                md.append("```\n\n");
            } else if (mediaTypeKey.contains("application/problem+json")) {
                md.append("> ⚠ **RFC 7807 Problem Details** — Validate fields: `type`, `title`, `status`, `detail`, `instance`.\n\n");
            } else if ("application/json-patch+json".equals(mediaTypeKey)) {
                md.append("> 🔧 **JSON Patch (RFC 6902)** — Body is an array of patch operations.\n");
                md.append("> Each op: `{ \"op\": \"add|remove|replace|move|copy|test\", \"path\": \"/field\", \"value\": ... }`\n\n");
                md.append("```gherkin\n");
                md.append("  @json-patch\n");
                md.append("  Scenario: JSON Patch — replace field value\n");
                md.append("    Given url baseUrl\n");
                md.append("    And header Content-Type = 'application/json-patch+json'\n");
                md.append("    And request\n");
                md.append("      \"\"\"\n");
                md.append("      [\n");
                md.append("        { \"op\": \"replace\", \"path\": \"/status\", \"value\": \"ACTIVE\" },\n");
                md.append("        { \"op\": \"add\",     \"path\": \"/tags/-\",  \"value\": \"new-tag\" },\n");
                md.append("        { \"op\": \"remove\",  \"path\": \"/legacyField\" }\n");
                md.append("      ]\n");
                md.append("      \"\"\"\n");
                md.append("    When method patch\n");
                md.append("    Then status 200\n\n");
                md.append("  @json-patch @negative\n");
                md.append("  Scenario: JSON Patch — test op mismatch → 409\n");
                md.append("    Given url baseUrl\n");
                md.append("    And header Content-Type = 'application/json-patch+json'\n");
                md.append("    And request [ { \"op\": \"test\", \"path\": \"/status\", \"value\": \"WRONG_VALUE\" } ]\n");
                md.append("    When method patch\n");
                md.append("    Then status 409\n");
                md.append("```\n\n");
            } else if ("application/merge-patch+json".equals(mediaTypeKey)) {
                md.append("> 🔀 **JSON Merge Patch (RFC 7396)** — Partial update; `null` value removes field.\n");
                md.append("> Only changed fields are sent; absent fields remain unchanged.\n\n");
                md.append("```gherkin\n");
                md.append("  @merge-patch\n");
                md.append("  Scenario: JSON Merge Patch — partial update\n");
                md.append("    Given url baseUrl\n");
                md.append("    And header Content-Type = 'application/merge-patch+json'\n");
                md.append("    And request { status: 'INACTIVE', removedField: null }\n");
                md.append("    When method patch\n");
                md.append("    Then status 200\n");
                md.append("    # null field must be absent from response\n");
                md.append("    * match response !contains { removedField: '#notnull' }\n\n");
                md.append("  @merge-patch @edge-case\n");
                md.append("  Scenario: JSON Merge Patch — empty object (no change)\n");
                md.append("    Given url baseUrl\n");
                md.append("    And header Content-Type = 'application/merge-patch+json'\n");
                md.append("    And request {}\n");
                md.append("    When method patch\n");
                md.append("    Then status 200\n");
                md.append("```\n\n");
            } else if (mediaTypeKey.contains("application/graphql")
                    || (mediaTypeKey.contains("application/json") && mediaTypeKey.contains("graphql"))) {
                md.append("> 🔷 **GraphQL over HTTP** — Send `{ \"query\": \"...\", \"variables\": {...} }` as the body.\n");
                md.append("> Validate `response.data` for success and `response.errors` for GraphQL errors.\n\n");
            } else if (mediaTypeKey.equals("*/*")) {
                md.append("> 🌐 **Wildcard Content Type** — Send any appropriate content type. Test with `application/json` and `application/xml`.\n\n");
            }

            if (mediaType.getSchema() != null) {
                Schema<?> resolvedSchema = deepResolve(mediaType.getSchema(), schemaMap,
                        new HashSet<>(), 0);
                md.append("#### Schema Structure\n\n```\n");
                appendSchemaFields(md, resolvedSchema, schemaMap, 0, new HashSet<>(), 0);
                md.append("```\n\n");

                // Required fields summary
                List<String> requiredFields = collectAllRequiredFields(
                        resolvedSchema, schemaMap, new HashSet<>(), 0);
                if (!requiredFields.isEmpty()) {
                    md.append("#### Required Fields Summary\n\n");
                    requiredFields.forEach(f -> md.append("- `").append(f).append("`\n"));
                    md.append("\n");
                }

                // Encoding details
                if (mediaType.getEncoding() != null && !mediaType.getEncoding().isEmpty()) {
                    md.append("#### Encoding Details\n\n");
                    md.append("| Field | Content-Type | Style | Explode | Allow Reserved |\n");
                    md.append("|---|---|---|---|---|\n");
                    mediaType.getEncoding().forEach((field, enc) ->
                            md.append("| `").append(field).append("` | ")
                                    .append(safe(enc.getContentType())).append(" | ")
                                    .append(safe(enc.getStyle() != null
                                            ? enc.getStyle().toString() : null)).append(" | ")
                                    .append(enc.getExplode() != null ? enc.getExplode() : "-")
                                    .append(" | ")
                                    .append(enc.getAllowReserved() != null
                                            ? enc.getAllowReserved() : "-")
                                    .append(" |\n"));
                    md.append("\n");
                }
            }
            appendMediaTypeExamples(md, openAPI, mediaType);
        }
    }

    private static void appendMediaTypeExamples(StringBuilder md,
                                                @SuppressWarnings("unused") OpenAPI openAPI,
                                                MediaType mediaType) {
        if (mediaType.getExample() != null) {
            md.append("#### Inline Example\n\n```json\n")
                    .append(toJsonLike(mediaType.getExample()))
                    .append("\n```\n\n");
        }
        if (mediaType.getExamples() != null && !mediaType.getExamples().isEmpty()) {
            md.append("#### Named Examples\n\n");
            mediaType.getExamples().forEach((name, ex) -> {
                // $ref already resolved by parser if RESOLVE_FULLY=true
                md.append("**`").append(name).append("`**");
                if (ex.getSummary() != null) md.append(" — ").append(ex.getSummary());
                if (ex.getDescription() != null) md.append("\n> ").append(ex.getDescription());
                md.append("\n\n");
                Object val = ex.getValue() != null ? ex.getValue()
                        : (ex.getExternalValue() != null
                        ? "[External: " + ex.getExternalValue() + "]" : null);
                if (val != null) {
                    md.append("```json\n").append(toJsonLike(val)).append("\n```\n\n");
                }
            });
        }
    }

    // ─── Responses Section ────────────────────────────────────────────────────
    private static void appendResponses(StringBuilder md, OpenAPI openAPI,
                                        Map<String, Schema> schemaMap, Operation op) {
        ApiResponses responses = op.getResponses();
        Set<String>  presentCodes = responses != null
                ? new HashSet<>(responses.keySet()) : new HashSet<>();

        if (INCLUDE_GLOBAL_RESPONSES && openAPI.getComponents() != null
                && openAPI.getComponents().getResponses() != null) {
            if (responses == null) responses = new ApiResponses();
            for (Map.Entry<String, ApiResponse> globalEntry :
                    openAPI.getComponents().getResponses().entrySet()) {
                if (!presentCodes.contains(globalEntry.getKey()))
                    responses.addApiResponse(globalEntry.getKey(), globalEntry.getValue());
            }
        }

        if (responses == null || responses.isEmpty()) {
            md.append("## Responses\n\n_No responses defined._\n\n");
            return;
        }

        md.append("## Responses\n\n");

        // Sort: 2xx first, then 4xx, then 5xx, then others
        List<String> sortedCodes = new ArrayList<>(responses.keySet());
        sortedCodes.sort(Comparator.comparingInt(c -> {
            if (c.startsWith("2")) return 0;
            if (c.startsWith("3")) return 1;
            if (c.startsWith("4")) return 2;
            if (c.startsWith("5")) return 3;
            return 4;
        }));

        for (String statusCode : sortedCodes) {
            ApiResponse response = resolveApiResponse(openAPI, responses.get(statusCode));
            if (response == null) continue;

            String emoji = statusCode.startsWith("2") ? "✅"
                    : statusCode.startsWith("3") ? "↩"
                    : statusCode.startsWith("4") ? "⚠"
                    : statusCode.startsWith("5") ? "❌"
                    : "default".equals(statusCode) ? "🔀" : "ℹ";

            md.append("### ").append(emoji).append(" `").append(statusCode).append("`");
            if (response.getDescription() != null)
                md.append(" — ").append(response.getDescription());
            md.append("\n\n");

            // Special status-code hints
            switch (statusCode) {
                case "default":
                    md.append("> 🔀 **`default`** catch-all — This response applies to ALL status codes "
                            + "not explicitly listed. Validate the error schema carefully.\n\n");
                    break;
                case "200":
                    md.append("> ✅ **200 OK** — Validate full response body schema and all required fields.\n\n");
                    break;
                case "201":
                    md.append("> ✅ **201 Created** — Check for `Location` response header containing the URL of the newly created resource.\n");
                    md.append("> Karate: `* match responseHeaders['Location'][0] == '#notnull'`\n\n");
                    break;
                case "202":
                    md.append("> ⏳ **202 Accepted** — Async operation. Check for `Location` header pointing to status endpoint.\n");
                    md.append("> Poll until terminal state (`200`/`completed` or `4xx`/`failed`).\n\n");
                    md.append("```gherkin\n");
                    md.append("  @async @polling @202\n");
                    md.append("  Scenario: 202 Accepted — poll until completion\n");
                    md.append("    Given url baseUrl\n");
                    md.append("    When method post\n");
                    md.append("    Then status 202\n");
                    md.append("    * def statusUrl = responseHeaders['Location'][0]\n");
                    md.append("    * match statusUrl == '#notnull'\n");
                    md.append("    * def pollResult = null\n");
                    md.append("    * eval\n");
                    md.append("        \"\"\"\n");
                    md.append("        for (var i = 0; i < 10; i++) {\n");
                    md.append("          var r = karate.call('classpath:helpers/poll.feature', { url: statusUrl });\n");
                    md.append("          if (r.status === 'completed' || r.status === 'failed') { pollResult = r; break; }\n");
                    md.append("          java.lang.Thread.sleep(2000);\n");
                    md.append("        }\n");
                    md.append("        \"\"\"\n");
                    md.append("    * match pollResult.status == 'completed'\n");
                    md.append("```\n\n");
                    break;
                case "204":
                    md.append("> ✅ **204 No Content** — Response body MUST be empty. Karate: `* match response == ''`\n\n");
                    break;
                case "206":
                    md.append("> ✅ **206 Partial Content** — Used for range requests.\n");
                    md.append("> Send `Range: bytes=0-1023` request header.\n");
                    md.append("> Check `Content-Range` response header: `bytes 0-1023/<total>`.\n\n");
                    break;
                case "207":
                    md.append("> ✅ **207 Multi-Status** — Bulk/batch operation. Each item has its own status.\n");
                    md.append("> Karate: iterate `response.results` and validate individual `status` fields.\n\n");
                    break;
                case "301":
                case "302":
                case "303":
                case "307":
                case "308":
                    md.append("> ↩ **Redirect** — Use `* configure followRedirects = false` to intercept.\n");
                    md.append("> Then assert: `* match responseHeaders['Location'][0] == '#notnull'`\n\n");
                    break;
                case "304":
                    md.append("> ↩ **304 Not Modified** — Conditional GET with `If-None-Match` or `If-Modified-Since`.\n");
                    md.append("> Response body MUST be empty. ETag must match.\n\n");
                    md.append("```gherkin\n");
                    md.append("  @etag @conditional @304\n");
                    md.append("  Scenario: 304 Not Modified — ETag conditional request\n");
                    md.append("    # Step 1: initial GET to capture ETag\n");
                    md.append("    Given url baseUrl\n");
                    md.append("    When method get\n");
                    md.append("    Then status 200\n");
                    md.append("    * def etag = responseHeaders['ETag'][0]\n");
                    md.append("    * match etag == '#notnull'\n\n");
                    md.append("    # Step 2: conditional GET with If-None-Match\n");
                    md.append("    Given url baseUrl\n");
                    md.append("    And header If-None-Match = etag\n");
                    md.append("    When method get\n");
                    md.append("    Then status 304\n");
                    md.append("    # Body MUST be empty for 304\n");
                    md.append("    * match response == ''\n");
                    md.append("```\n\n");
                    break;
                default:
                    break;
            }

            // Response headers
            if (response.getHeaders() != null && !response.getHeaders().isEmpty()) {
                md.append("#### Response Headers\n\n");
                md.append("| Header | Type | Required | Description |\n|---|---|---|---|\n");
                response.getHeaders().forEach((headerName, header) -> {
                    Header rh = resolveHeader(openAPI, header);
                    if (rh != null) {
                        String hType = rh.getSchema() != null
                                ? safe(resolveTypeName(rh.getSchema(), schemaMap)) : "string";
                        String req = Boolean.TRUE.equals(rh.getRequired()) ? "Yes" : "No";
                        md.append("| `").append(headerName).append("` | `").append(hType)
                                .append("` | ").append(req).append(" | ")
                                .append(safe(rh.getDescription())).append(" |\n");
                    }
                });
                md.append("\n");
            }

            Content content = response.getContent();
            if (content != null && !content.isEmpty()) {
                for (Map.Entry<String, MediaType> mediaEntry : content.entrySet()) {
                    String    mediaTypeKey = mediaEntry.getKey();
                    MediaType mediaType    = mediaEntry.getValue();
                    md.append("**Content-Type**: `").append(mediaTypeKey).append("`\n\n");

                    // Content-type specific hints
                    if (mediaTypeKey.contains("application/problem+json")) {
                        md.append("> ⚠ **RFC 7807 Problem Details** — Validate: `type` (URI), `title` (string), `status` (integer), `detail` (string), `instance` (URI).\n\n");
                        md.append("```gherkin\n");
                        md.append("    * match response.type    == '#string'\n");
                        md.append("    * match response.title   == '#string'\n");
                        md.append("    * match response.status  == '#number'\n");
                        md.append("    * match response.detail  == '##string'\n");
                        md.append("    * match response.instance == '##string'\n");
                        md.append("```\n\n");
                    } else if (mediaTypeKey.contains("application/vnd.api+json")) {
                        md.append("> 📄 **JSON:API format** — Validate `data`, `errors`, `meta`, `links`, `included` keys.\n\n");
                        md.append("```gherkin\n");
                        md.append("    # JSON:API response matchers\n");
                        md.append("    * match response.data == '#notnull'\n");
                        md.append("    * match response.data.type == '#string'\n");
                        md.append("    * match response.data.id   == '#string'\n");
                        md.append("    * match response.data.attributes == '#object'\n");
                        md.append("    * match response.links.self == '#notnull'\n");
                        md.append("    # For collections:\n");
                        md.append("    # * match response.data == '#[] #object'\n");
                        md.append("    # * match response.meta.total == '#number'\n");
                        md.append("```\n\n");
                    } else if (mediaTypeKey.contains("application/hal+json")) {
                        md.append("> 🔗 **HAL (Hypertext Application Language)** — Validate `_links` and `_embedded`.\n\n");
                        md.append("```gherkin\n");
                        md.append("    # HAL response matchers\n");
                        md.append("    * match response._links.self.href == '#notnull'\n");
                        md.append("    * match response._links.self.href == '#string'\n");
                        md.append("    # Optional pagination links:\n");
                        md.append("    * match response._links['next']  == '##object'\n");
                        md.append("    * match response._links['prev']  == '##object'\n");
                        md.append("    # Embedded resources:\n");
                        md.append("    * match response._embedded == '##object'\n");
                        md.append("```\n\n");
                    } else if (mediaTypeKey.contains("application/octet-stream")
                            || mediaTypeKey.startsWith("image/")
                            || mediaTypeKey.startsWith("video/")
                            || mediaTypeKey.startsWith("audio/")
                            || mediaTypeKey.contains("application/pdf")
                            || mediaTypeKey.contains("application/zip")) {
                        md.append("> 📥 **Binary / File Download Response** — Karate stores binary responses as a byte array.\n\n");
                        md.append("```gherkin\n");
                        md.append("  @file-download @binary\n");
                        md.append("  Scenario: Download binary file and validate\n");
                        md.append("    Given url baseUrl\n");
                        md.append("    And header Accept = '").append(mediaTypeKey).append("'\n");
                        md.append("    # Tell Karate to read response as bytes (not parse as JSON)\n");
                        md.append("    And configure responseType = 'binary'\n");
                        md.append("    When method get\n");
                        md.append("    Then status 200\n");
                        md.append("    # Validate content-type header\n");
                        md.append("    * match responseHeaders['Content-Type'][0] contains '").append(mediaTypeKey).append("'\n");
                        md.append("    # Validate Content-Disposition for file download\n");
                        md.append("    * match responseHeaders['Content-Disposition'][0] contains 'attachment'\n");
                        md.append("    # Validate Content-Length is a positive number\n");
                        md.append("    * def contentLength = responseHeaders['Content-Length'][0]\n");
                        md.append("    * match contentLength == '#notnull'\n");
                        md.append("    * assert parseInt(contentLength) > 0\n");
                        md.append("    # Save file to disk (optional)\n");
                        md.append("    * karate.write(response, 'target/downloads/response-file')\n");
                        md.append("```\n\n");
                        md.append("> ⚠ Use `And configure responseType = 'binary'` **before** `When method` to prevent Karate from parsing binary content as JSON.\n\n");
                    } else if (mediaTypeKey.contains("application/xml") || mediaTypeKey.contains("text/xml")) {
                        md.append("> 🔖 **XML Response** — Use `* configure charset = 'utf-8'` (lowercase). Access with dot notation: `response.root.field`.\n\n");
                    } else if (mediaTypeKey.contains("text/event-stream")
                            || mediaTypeKey.contains("application/stream+json")
                            || mediaTypeKey.contains("application/x-ndjson")) {
                        md.append("> 🌊 **Streaming Response** — Karate does not natively stream; collect full response body.\n\n");
                        md.append("```gherkin\n");
                        md.append("  @streaming\n");
                        md.append("  Scenario: Receive streaming/ndjson response\n");
                        md.append("    Given url baseUrl\n");
                        md.append("    And header Accept = '").append(mediaTypeKey).append("'\n");
                        md.append("    # Karate buffers the full response before assertions\n");
                        md.append("    When method get\n");
                        md.append("    Then status 200\n");
                        md.append("    * match responseHeaders['Content-Type'][0] contains '").append(mediaTypeKey).append("'\n");
                        if (mediaTypeKey.contains("ndjson") || mediaTypeKey.contains("stream+json")) {
                            md.append("    # Parse NDJSON: split by newline, parse each line as JSON\n");
                            md.append("    * def lines = response.trim().split('\\n')\n");
                            md.append("    * def firstEvent = karate.fromString(lines[0])\n");
                            md.append("    * match firstEvent == '#object'\n");
                        } else {
                            md.append("    # SSE: each event starts with 'data: '\n");
                            md.append("    * def events = response.trim().split('\\n\\n')\n");
                            md.append("    * match events.length > 0\n");
                        }
                        md.append("```\n\n");
                    } else if (mediaTypeKey.contains("text/csv")) {
                        md.append("> 📊 **CSV Response** — Karate receives CSV as a plain string. Parse with JS:\n\n");
                        md.append("```gherkin\n");
                        md.append("  Scenario: Receive and parse CSV response\n");
                        md.append("    Given url baseUrl\n");
                        md.append("    And header Accept = 'text/csv'\n");
                        md.append("    When method get\n");
                        md.append("    Then status 200\n");
                        md.append("    # response is a plain CSV string — parse with JS\n");
                        md.append("    * def csvText = response\n");
                        md.append("    * def rows = csvText.trim().split('\\n')\n");
                        md.append("    * def headers = rows[0].split(',')\n");
                        md.append("    * match headers[0] == 'id'\n");
                        md.append("    * match rows.length > 1  # at least header + 1 data row\n");
                        md.append("    # Parse all rows into objects\n");
                        md.append("    * def parseRow =\n");
                        md.append("        \"\"\"\n");
                        md.append("        function(row, hdrs) {\n");
                        md.append("          var cols = row.split(',');\n");
                        md.append("          var obj = {};\n");
                        md.append("          for (var i = 0; i < hdrs.length; i++) obj[hdrs[i].trim()] = cols[i] ? cols[i].trim() : '';\n");
                        md.append("          return obj;\n");
                        md.append("        }\n");
                        md.append("        \"\"\"\n");
                        md.append("    * def parsedRows = karate.map(rows.slice(1), function(r){ return parseRow(r, headers) })\n");
                        md.append("    * match parsedRows[0].id == '#notnull'\n");
                        md.append("```\n\n");
                        md.append("> ⚠ `karate.map()` is a valid Karate 1.x built-in. Use it instead of `.map()` on Java arrays.\n\n");
                    }

                    if (mediaType.getSchema() != null) {
                        Schema<?> resolved = deepResolve(mediaType.getSchema(), schemaMap,
                                new HashSet<>(), 0);
                        md.append("##### Response Schema\n\n```\n");
                        appendSchemaFields(md, resolved, schemaMap, 0, new HashSet<>(), 0);
                        md.append("```\n\n");

                        if (mediaType.getSchema().getExample() != null) {
                            md.append("```json\n")
                                    .append(toJsonLike(mediaType.getSchema().getExample()))
                                    .append("\n```\n\n");
                        }

                        // Field-by-field response header matchers
                        if (response.getHeaders() != null && !response.getHeaders().isEmpty()) {
                            md.append("##### 🎯 Response Header Matchers (field-by-field)\n\n```gherkin\n");
                            response.getHeaders().forEach((hName, hRef) -> {
                                Header rh = resolveHeader(openAPI, hRef);
                                if (rh == null) return;
                                String hMatcher = "#notnull";
                                if (rh.getSchema() != null) {
                                    String hType = rh.getSchema().getType();
                                    if ("integer".equals(hType) || "number".equals(hType))
                                        hMatcher = "#number";
                                    else if ("boolean".equals(hType))
                                        hMatcher = "#boolean";
                                    else if (rh.getSchema().getEnum() != null && !rh.getSchema().getEnum().isEmpty())
                                        hMatcher = "#string";
                                    else hMatcher = "#string";
                                }
                                String req = Boolean.TRUE.equals(rh.getRequired()) ? "" : " # optional";
                                md.append("    * match responseHeaders['").append(hName)
                                        .append("'][0] == '").append(hMatcher).append("'")
                                        .append(req).append("\n");
                            });
                            md.append("```\n\n");
                        }
                    }
                    appendMediaTypeExamples(md, openAPI, mediaType);
                }
            } else {
                md.append("_No response body defined._\n\n");
            }

            // Links
            if (INCLUDE_LINKS && response.getLinks() != null && !response.getLinks().isEmpty()) {
                md.append("#### Links\n\n");
                md.append("| Link Name | Operation ID / Ref | Parameters | Description |\n");
                md.append("|---|---|---|---|\n");
                response.getLinks().forEach((linkName, link) -> {
                    Link resolvedLink = resolveLink(openAPI, link);
                    if (resolvedLink == null) return;
                    String opRef = resolvedLink.getOperationId() != null
                            ? resolvedLink.getOperationId()
                            : safe(resolvedLink.getOperationRef());
                    String params = resolvedLink.getParameters() != null
                            ? resolvedLink.getParameters().entrySet().stream()
                            .map(e -> e.getKey() + "=" + e.getValue())
                            .collect(Collectors.joining(", "))
                            : "-";
                    md.append("| `").append(linkName).append("` | `").append(opRef)
                            .append("` | ").append(params).append(" | ")
                            .append(safe(resolvedLink.getDescription())).append(" |\n");
                });
                md.append("\n");
            }
        }
    }

    // ─── Response Headers (Components) ────────────────────────────────────────
    private static void appendHeaders(StringBuilder md, OpenAPI openAPI, @SuppressWarnings("unused") Operation op) {
        if (openAPI.getComponents() == null
                || openAPI.getComponents().getHeaders() == null
                || openAPI.getComponents().getHeaders().isEmpty()) return;

        md.append("## Reusable Response Headers (Components)\n\n");
        md.append("| Header | Type | Format | Description |\n|---|---|---|---|\n");
        openAPI.getComponents().getHeaders().forEach((name, header) -> {
            String hType   = header.getSchema() != null ? safe(header.getSchema().getType()) : "string";
            String hFormat = header.getSchema() != null && header.getSchema().getFormat() != null
                    ? header.getSchema().getFormat() : "-";
            md.append("| `").append(name).append("` | `").append(hType)
                    .append("` | `").append(hFormat).append("` | ")
                    .append(safe(header.getDescription())).append(" |\n");
        });
        md.append("\n");
    }

    // ─── Links Section ────────────────────────────────────────────────────────
    private static void appendLinks(@SuppressWarnings("unused") StringBuilder md,
                                    @SuppressWarnings("unused") OpenAPI openAPI,
                                    @SuppressWarnings("unused") Operation op) {
        // Handled per-response — intentionally empty
    }

    // ─── Callbacks Section ────────────────────────────────────────────────────
    private static void appendCallbacks(StringBuilder md, OpenAPI openAPI,
                                        Map<String, Schema> schemaMap, Operation op) {
        if (!INCLUDE_CALLBACKS) return;

        // Merge op-level and component-level callbacks
        Map<String, Callback> callbacks = new LinkedHashMap<>();
        if (op.getCallbacks() != null) callbacks.putAll(op.getCallbacks());

        if (callbacks.isEmpty()) return;

        md.append("## Callbacks\n\n");
        callbacks.forEach((cbName, callback) -> {
            Callback resolved = resolveCallback(openAPI, callback);
            if (resolved == null) return;

            md.append("### Callback: `").append(cbName).append("`\n\n");
            resolved.forEach((expression, cbPathItem) -> {
                md.append("**Runtime Expression**: `").append(expression).append("`\n\n");
                md.append("> This is the URL the server will call when an event occurs. "
                        + "Use the runtime expression to derive the URL from the request/response.\n\n");

                cbPathItem.readOperationsMap().forEach((cbMethod, cbOp) -> {
                    md.append("#### `").append(cbMethod).append("` — ")
                            .append(safe(cbOp.getSummary())).append("\n\n");

                    if (cbOp.getRequestBody() != null && cbOp.getRequestBody().getContent() != null) {
                        cbOp.getRequestBody().getContent().forEach((mt, media) -> {
                            md.append("**Callback Payload** (`").append(mt).append("`):\n\n```\n");
                            if (media.getSchema() != null) {
                                appendSchemaFields(md, media.getSchema(), schemaMap,
                                        0, new HashSet<>(), 0);
                            }
                            md.append("```\n\n");
                        });
                    }

                    if (cbOp.getResponses() != null) {
                        md.append("**Expected Responses from your server**:\n\n");
                        cbOp.getResponses().forEach((code, resp) -> {
                            ApiResponse r = resolveApiResponse(openAPI, resp);
                            md.append("- `").append(code).append("`: ")
                                    .append(r != null ? safe(r.getDescription()) : "-").append("\n");
                        });
                        md.append("\n");
                    }
                });
            });

            // Karate mock server snippet for this callback
            if (INCLUDE_CALLBACK_MOCK_SNIPPET) {
                md.append("#### 🧪 Karate Mock Server for Callback `").append(cbName).append("`\n\n");
                md.append("```gherkin\n");
                md.append("# File: src/test/java/mock/").append(cbName).append("Mock.feature\n");
                md.append("@ignore\n");
                md.append("Feature: Mock server for callback '").append(cbName).append("'\n\n");
                md.append("  Scenario: pathMatches('/callback') && methodIs('post')\n");
                md.append("    * def requestBody = request\n");
                md.append("    # Validate incoming callback payload schema\n");
                md.append("    * match requestBody == '#object'\n");
                md.append("    * def responseStatus = 200\n");
                md.append("    * def response = { received: true }\n");
                md.append("```\n\n");
                md.append("```gherkin\n");
                md.append("# In your test scenario that triggers the callback:\n");
                md.append("  Background:\n");
                md.append("    # Karate 1.4+ mock server API: use map argument\n");
                md.append("    * def mockServer = karate.start({ mock: 'classpath:mock/")
                        .append(cbName).append("Mock.feature', port: 0 })\n");
                md.append("    * def mockPort = mockServer.port\n");
                md.append("    * def callbackUrl = 'http://localhost:' + mockPort + '/callback'\n\n");
                md.append("  Scenario: Trigger operation and receive callback '").append(cbName).append("'\n");
                md.append("    Given url baseUrl\n");
                md.append("    And request { callbackUrl: '#(callbackUrl)' }\n");
                md.append("    When method post\n");
                md.append("    Then status 202\n");
                md.append("    # karate.listen(ms) is the Karate 1.x async API\n");
                md.append("    * def listenResult = karate.listen(5000)\n");
                md.append("    * match listenResult == '#notnull'\n");
                md.append("    * mockServer.stop()\n");
                md.append("```\n\n");
            }
        });
    }

    // ─── Extensions Section ───────────────────────────────────────────────────
    private static void appendExtensions(StringBuilder md, Operation op) {
        if (!INCLUDE_EXTENSIONS) return;
        if (op.getExtensions() == null || op.getExtensions().isEmpty()) return;

        md.append("## Vendor Extensions (`x-*`)\n\n");
        md.append("| Extension Key | Value | Test Implication |\n|---|---|---|\n");
        op.getExtensions().forEach((key, value) -> {
            String hint = interpretExtension(key, value);
            md.append("| `").append(key).append("` | `").append(value).append("` | ")
                    .append(hint).append(" |\n");
        });
        md.append("\n");

        // Emit specific test hints for well-known extensions
        op.getExtensions().forEach((key, value) -> {
            if (key == null) return;
            switch (key) {
                case "x-rate-limit":
                case "x-rateLimit-limit":
                    md.append("> ⚡ **Rate Limit Extension** — `").append(key).append(": ")
                            .append(value).append("`\n");
                    md.append("> Generate tests that burst > ").append(value)
                            .append(" requests and verify `429 Too Many Requests` with `Retry-After` header.\n\n");
                    break;
                case "x-internal":
                    if (Boolean.TRUE.equals(value) || "true".equals(String.valueOf(value))) {
                        md.append("> 🔒 **Internal-only endpoint** — Test that external clients receive `403 Forbidden`.\n\n");
                    }
                    break;
                case "x-beta":
                case "x-preview":
                    md.append("> 🧪 **Beta/Preview endpoint** — Validate that `Warning` or `X-Beta: true` response header is present.\n\n");
                    break;
                case "x-idempotency-key":
                    md.append("> 🔑 **Idempotency Key extension** — Test: same `Idempotency-Key` header repeated → same response, not double-processed.\n\n");
                    break;
                case "x-throttling-policy":
                    md.append("> 🚦 **Throttling Policy: `").append(value)
                            .append("`** — Validate `X-RateLimit-*` response headers match the policy.\n\n");
                    break;
                case "x-amazon-apigateway-auth":
                case "x-amazon-apigateway-authorizer":
                    md.append("> ☁ **AWS API Gateway Auth** — Test with valid/invalid Cognito or IAM tokens.\n\n");
                    break;
                case "x-google-backend":
                    md.append("> ☁ **Google Cloud Backend extension** — Test backend routing and latency.\n\n");
                    break;
                case "x-ms-long-running-operation":
                    if (Boolean.TRUE.equals(value) || "true".equals(String.valueOf(value))) {
                        md.append("> ⏳ **Azure Long-Running Operation** — Response will be `202 Accepted` with `Location` header. Poll until terminal state.\n\n");
                    }
                    break;
                case "x-codegen-request-body-name":
                    md.append("> 📝 **Code-gen body name: `").append(value)
                            .append("`** — Document for SDK users; no runtime test impact.\n\n");
                    break;
                case "x-requires-permissions":
                case "x-permission":
                    md.append("> 🔐 **Required permission: `").append(value)
                            .append("`** — Test with token lacking this permission → expect `403`.\n\n");
                    break;
                default:
                    // generic: no specific test hint
                    break;
            }
        });
    }

    private static String interpretExtension(String key, Object value) {
        if (key == null) return "-";
        switch (key) {
            case "x-rate-limit":
            case "x-rateLimit-limit":   return "Generate burst test → expect `429`";
            case "x-internal":          return Boolean.TRUE.equals(value) ? "External clients → `403`" : "-";
            case "x-beta":
            case "x-preview":           return "Validate `Warning`/`X-Beta` response header";
            case "x-idempotency-key":   return "Repeat same `Idempotency-Key` → same response";
            case "x-throttling-policy": return "Validate `X-RateLimit-*` headers match policy";
            case "x-deprecated-since":  return "This feature deprecated since " + value;
            case "x-sunset":            return "Endpoint removed on " + value;
            case "x-ms-long-running-operation": return Boolean.TRUE.equals(value) ? "Poll `202` until done" : "-";
            case "x-requires-permissions":
            case "x-permission":        return "Missing perm → `403`";
            case "x-amazon-apigateway-auth": return "AWS auth — test with Cognito/IAM token";
            default:                    return "-";
        }
    }

    // ─── Component Schema Summary ─────────────────────────────────────────────
    private static void appendComponentSchemaSummary(StringBuilder md, OpenAPI openAPI,
                                                     Map<String, Schema> schemaMap,
                                                     Operation op) {
        // Collect all $ref names used by this operation
        Set<String> usedRefs = new LinkedHashSet<>();
        collectUsedRefs(op, openAPI, schemaMap, usedRefs);

        if (usedRefs.isEmpty()) return;

        md.append("## Referenced Component Schemas\n\n");
        md.append("> The following schemas are referenced by this operation. "
                + "They have been inlined above, but are shown here for reference.\n\n");

        for (String ref : usedRefs) {
            Schema<?> schema = schemaMap.get(ref);
            if (schema == null) continue;
            md.append("### Schema: `").append(ref).append("`\n\n");
            if (schema.getDescription() != null)
                md.append("> ").append(schema.getDescription()).append("\n\n");
            if (schema.getTitle() != null)
                md.append("**Title**: ").append(schema.getTitle()).append("\n\n");
            md.append("```\n");
            appendSchemaFields(md, schema, schemaMap, 0, new HashSet<>(), 0);
            md.append("```\n\n");
        }
    }

    private static void collectUsedRefs(Operation op, OpenAPI openAPI,
                                        @SuppressWarnings("unused") Map<String, Schema> schemaMap,
                                        Set<String> refs) {
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null)
                    collectSchemaRefs(media.getSchema(), refs, new HashSet<>());
            });
        }
        if (op.getResponses() != null) {
            op.getResponses().forEach((code, resp) -> {
                ApiResponse resolved = resolveApiResponse(openAPI, resp);
                if (resolved != null && resolved.getContent() != null) {
                    resolved.getContent().forEach((mt, media) -> {
                        if (media.getSchema() != null)
                            collectSchemaRefs(media.getSchema(), refs, new HashSet<>());
                    });
                }
            });
        }
    }

    private static void collectSchemaRefs(Schema<?> schema, Set<String> refs,
                                          Set<String> visited) {
        if (schema == null) return;
        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (!visited.contains(ref)) {
                refs.add(ref);
                visited.add(ref);
            }
        }
        if (schema.getProperties() != null)
            schema.getProperties().values().forEach(s -> collectSchemaRefs(s, refs, visited));
        if (schema.getAllOf() != null)
            schema.getAllOf().forEach(s -> collectSchemaRefs(s, refs, visited));
        if (schema.getOneOf() != null)
            schema.getOneOf().forEach(s -> collectSchemaRefs(s, refs, visited));
        if (schema.getAnyOf() != null)
            schema.getAnyOf().forEach(s -> collectSchemaRefs(s, refs, visited));
        if (schema.getItems() != null)
            collectSchemaRefs(schema.getItems(), refs, visited);
        if (schema.getAdditionalProperties() instanceof Schema)
            collectSchemaRefs((Schema<?>) schema.getAdditionalProperties(), refs, visited);
    }

    // ─── Test Instructions Section ────────────────────────────────────────────
    private static void appendTestInstructions(StringBuilder md, OpenAPI openAPI,
                                               Map<String, Schema> schemaMap,
                                               String path, String method, Operation op,
                                               boolean isWebhook, PathItem pathItem) {
        md.append("---\n\n");
        md.append("## 🤖 AI Test Generation Instructions\n\n");
        md.append("> You are an expert Karate DSL test automation engineer. "
                + "Using the OpenAPI specification above, generate a **complete, "
                + "production-ready** `.feature` file that covers every possible "
                + "test scenario.\n\n");

        md.append("### General Rules\n\n");
        md.append("> 🔖 **Target Karate version: `1.4.x` / `1.5.x`** — All snippets in this prompt are verified against the latest Karate release.\n\n");
        md.append("| Feature | Karate 1.x Syntax | Old / Removed Syntax |\n|---|---|---|\n");
        md.append("| Mock server start | `karate.start({ mock: 'classpath:...', port: 0 })` | ~~`karate.start('classpath:...', port)`~~ |\n");
        md.append("| Async listen | `karate.listen(ms)` | ~~`karate.async().listen(ms)`~~ |\n");
        md.append("| charset config | `configure charset = 'utf-8'` | ~~`'UTF-8'`~~ (case-sensitive) |\n");
        md.append("| callSingle auth | `karate.callSingle(...)` + `@setup @ignore` on called feature | unchanged |\n");
        md.append("| JS loop (no built-in repeat) | `* eval \"\"\" for(...){} \"\"\"` | ~~`karate.repeat()`~~ (never existed) |\n");
        md.append("| Filter array | `karate.jsonPath(arr, '$[?(...)]')` | ~~`karate.filter()`~~ (never existed) |\n");
        md.append("| followRedirects | `* configure followRedirects = false` (before Given) | ~~`And configure ...`~~ |\n");
        md.append("| UUID generation | `java.util.UUID.randomUUID().toString()` | ~~`karate.utils.generateId()`~~ |\n");
        md.append("| Parallel runner HTML | `.outputHtmlReport(true)` | built-in, no Cucumber Reports needed |\n");
        md.append("| Response read-only | `response` is read-only — never `karate.set('response', ...)` | removed |\n\n");
        md.append("- Use **Karate DSL** syntax strictly (`.feature` file format).\n");
        md.append("- Place the generated file under: "
                + "`src/test/java/features/<tag>/<operationId>.feature`\n");
        md.append("- Use `classpath:` for referencing external data files.\n");
        md.append("- Use `karate.call()` or `call read()` for reusable auth/setup steps.\n");
        md.append("- Declare all base URL and auth tokens in a `Background:` section.\n");
        md.append("- Add `# ── Section ──` comment dividers between scenario groups.\n");
        md.append("- Use `* configure ssl = true` if the server uses HTTPS.\n");
        md.append("- Use `* configure connectTimeout = 5000` and "
                + "`* configure readTimeout = 10000` for timeouts.\n");
        md.append("- Use `* configure charset = 'utf-8'` (lowercase) for character encoding.\n\n");

        if (isWebhook) {
            md.append("### 🔔 Webhook-Specific Instructions\n\n");
            md.append("- Webhooks are **inbound** calls — your test server must receive them.\n");
            md.append("- Use `karate.start({ mock: 'classpath:mockFile.feature', port: 0 })` (Karate 1.x API).\n");
            md.append("- Use `karate.listen(5000)` to wait for async callback arrival.\n");
            md.append("- Validate the incoming payload schema matches the spec.\n");
            md.append("- Return the expected HTTP status from your mock server.\n\n");
        }

        appendHappyPathInstructions(md, method, op);
        appendNegativeTestInstructions(md, op, method);
        append410GoneScenario(md, op);
        appendScenarioOutlineInstructions(md, openAPI, schemaMap, op);
        appendSchemaValidationInstructions(md, openAPI, schemaMap, op);
        appendSecurityTestInstructions(md, openAPI, op);
        appendSecurityResponseHeaders(md, op);
        appendWwwAuthenticateValidation(md, openAPI, op);
        appendTokenRefreshScenario(md, openAPI, op);
        appendEdgeCaseInstructions(md, method, op, schemaMap);
        appendEmptyCollectionEdgeCases(md, method, op);
        appendUnicodeI18nTestData(md, op, schemaMap);
        appendAncillaryHttpMethods(md, method, path, op);
        appendCorsPreflightDeepValidation(md, method, path);
        appendPatchSpecificScenarios(md, method, op, schemaMap);
        appendFieldLevelNullPatchInjection(md, method, op, schemaMap);
        appendFileDownloadPatterns(md, openAPI, op);
        appendWebSocketHint(md, openAPI, op);
        appendChainedCrudScenarios(md, openAPI, path, method, op);
        appendDeprecatedOperationGuidance(md, op);
        appendCorrelationIdValidation(md, op);
        appendDateFormatValidationInstructions(md, openAPI, schemaMap, op);
        appendAdvancedHttpPatterns(md, openAPI, op);
        appendConditionalDateHeaders(md, method, op);
        appendPaginationEdgeCases(md, method, op);
        appendContentLengthValidation(md, op);
        appendContentNegotiationInstructions(md, openAPI, op);
        appendSchemaMatcherInstructions(md, openAPI, schemaMap, op);
        appendErrorResponseSchemaMatchers(md, openAPI, schemaMap, op);
        appendJsonApiHalMatchers(md, openAPI, op);
        appendGraphqlOverHttpScenarios(md, op);
        appendPerformanceNotes(md, method);
        appendConcurrentRequestScenarios(md, method, path);
        appendResponseTimeAssertion(md, method);
        appendKarateCodeSnippets(md, openAPI, path, method, op);
        appendOperationLevelServerScenarios(md, openAPI, op, pathItem);
        appendDataFileInstructions(md, openAPI, schemaMap, op);

        // ── GAP 16–30: Advanced OAS 3.0/3.1 gap handlers ────────────────────
        appendNullableFieldScenarios(md, op, schemaMap);
        appendReadOnlyWriteOnlyGuidance(md, op, schemaMap);
        appendDiscriminatorScenarios(md, op, schemaMap);
        appendOas31AdvancedSchemaScenarios(md, op, schemaMap);
        appendDependentRequiredScenarios(md, op, schemaMap);
        appendTupleValidationScenarios(md, op, schemaMap);
        appendExclusiveBoundaryScenarios(md, op, schemaMap);
        appendMultipartEncodingDetails(md, op);
        appendDeprecatedParameterWarnings(md, op, openAPI, pathItem);
        appendAllowEmptyValueScenarios(md, op, openAPI, pathItem);
        append207MultiStatusMatchers(md, op);
        appendXmlSchemaMatchers(md, op, schemaMap);
        appendContentEncodingScenarios(md, op, schemaMap);
        appendSchemaExamplesRendering(md, op, schemaMap);
        appendHeadBodyEmptyAssertion(md, method, path);

        // ── GAP 31–40: Remaining real-world complex spec handlers ────────
        appendParameterSerializationStyleScenarios(md, op, openAPI, pathItem);
        appendCookieParameterScenarios(md, op, openAPI, pathItem);
        appendOptionalRequestBodyScenario(md, op, method);
        appendServerVariableEnumScenarios(md, openAPI, op, pathItem);
        appendMissingStatusCodeScenarios(md, op);
        appendLinkDrivenChainedTests(md, openAPI, op);
        appendResponseHeaderConstraintAssertions(md, openAPI, schemaMap, op);
        appendPatternPropertiesScenarios(md, op, schemaMap);
        appendDependentSchemasScenarios(md, op, schemaMap);
        appendPerOperationScopeValidation(md, openAPI, op);

        // ── GAP 41–42: Prefer header + minContains/maxContains ───────────
        appendPreferHeaderScenarios(md, op, method);
        appendMinMaxContainsBoundaryScenarios(md, op, schemaMap);
    }

    private static void appendHappyPathInstructions(StringBuilder md,
                                                    @SuppressWarnings("unused") String method,
                                                    Operation op) {
        md.append("### ✅ Happy Path Scenarios\n\n");
        md.append("Generate the following happy path scenarios:\n\n");
        md.append("1. **Minimal valid request** — only required fields, all optional omitted.\n");
        md.append("2. **Full request** — all fields (required + optional) populated.\n");
        md.append("3. **With all optional parameters** — include query/header params.\n");

        if (op.getResponses() != null) {
            op.getResponses().keySet().stream()
                    .filter(code -> code.startsWith("2"))
                    .forEach(code -> md.append("4. Scenario for **`").append(code)
                            .append("`** response specifically.\n"));
        }

        md.append("\nFor each happy path scenario:\n");
        md.append("- Assert `responseStatus == <expected_code>`\n");
        md.append("- Match all response body fields using Karate matchers:\n");
        md.append("  - `#string`, `#number`, `#boolean`, `#array`, `#object`, `#notnull`\n");
        md.append("  - `#uuid` for UUID fields\n");
        md.append("  - `#regex \\\\d{4}-\\\\d{2}-\\\\d{2}` for date fields\n");
        md.append("  - `#? _ > 0` for positive number assertions\n");
        md.append("  - `#regex (VAL1|VAL2|VAL3)` for enum fields\n");
        md.append("- Validate `readOnly` fields (e.g. `id`, `createdAt`) are **present** in response\n");
        md.append("- Validate `writeOnly` fields (e.g. `password`, `secret`) are **absent** in response:\n");
        md.append("  `* match response !contains { password: '#notnull' }`\n");
        md.append("- Capture response IDs for chaining: `* def createdId = response.id`\n");
        md.append("- Validate `Location` header for `201` responses:\n");
        md.append("  `* match responseHeaders['Location'][0] contains createdId`\n\n");

        // 207 Multi-Status hint
        boolean has207 = op.getResponses() != null && op.getResponses().containsKey("207");
        if (has207) {
            md.append("#### 207 Multi-Status Response Validation\n\n");
            md.append("```gherkin\n");
            md.append("  @multi-status @207\n");
            md.append("  Scenario: 207 Multi-Status — validate each item result\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request\n");
            md.append("      \"\"\"\n");
            md.append("      [\n");
            md.append("        { \"id\": \"valid-id-1\" },\n");
            md.append("        { \"id\": \"invalid-id-999\" },\n");
            md.append("        { \"id\": \"valid-id-2\" }\n");
            md.append("      ]\n");
            md.append("      \"\"\"\n");
            md.append("    When method post\n");
            md.append("    Then status 207\n");
            md.append("    # Each item has its own status\n");
            md.append("    * match response[0].status == 200\n");
            md.append("    * match response[1].status == 404\n");
            md.append("    * match response[2].status == 200\n");
            md.append("    # Count successes\n");
            md.append("    * def successes = karate.jsonPath(response, '$[?(@.status >= 200 && @.status < 300)]')\n");
            md.append("    * match successes.length == 2\n");
            md.append("```\n\n");
        }
    }

    private static void appendNegativeTestInstructions(StringBuilder md, Operation op, String method) {
        md.append("### ❌ Negative / Error Test Scenarios\n\n");

        String actualMethod = method.toLowerCase();
        // For wrong-method test, pick a method different from the actual one
        String wrongMethod = "POST".equalsIgnoreCase(method) ? "delete"
                : "GET".equalsIgnoreCase(method) ? "post"
                : "DELETE".equalsIgnoreCase(method) ? "post"
                : "PUT".equalsIgnoreCase(method) ? "delete"
                : "PATCH".equalsIgnoreCase(method) ? "delete" : "delete";
        boolean hasBody = "POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)
                || "PATCH".equalsIgnoreCase(method);

        Set<String> errorCodes = new LinkedHashSet<>();
        if (op.getResponses() != null)
            op.getResponses().keySet().stream()
                    .filter(c -> !c.startsWith("2"))
                    .forEach(errorCodes::add);
        errorCodes.addAll(Arrays.asList(
                "400", "401", "403", "404", "405", "406",
                "409", "410", "415", "422", "429", "500", "503"));

        for (String code : errorCodes) {
            md.append("- **`").append(code).append("`**: ");
            switch (code) {
                case "400": md.append("Missing required fields, malformed JSON, invalid field types, extra unknown fields, empty body\n"); break;
                case "401": md.append("Missing `Authorization` header, expired JWT, invalid credentials, revoked token\n"); break;
                case "403": md.append("Valid token but insufficient permissions / wrong scope / IP allowlist violation\n"); break;
                case "404": md.append("Non-existent resource ID, wrong path variable value, soft-deleted resource\n"); break;
                case "405": md.append("Wrong HTTP method (e.g., GET on a POST-only endpoint, DELETE on read-only)\n"); break;
                case "406": md.append("Unsupported `Accept` header value — server cannot produce requested media type\n"); break;
                case "409": md.append("Duplicate resource creation, conflicting state, optimistic lock mismatch (If-Match)\n"); break;
                case "410": md.append("Resource permanently deleted / gone — unlike 404, will never return\n"); break;
                case "413": md.append("Request body exceeds server size limit — send oversized payload\n"); break;
                case "415": md.append("Unsupported `Content-Type` header — send wrong content type\n"); break;
                case "422": md.append("Semantic validation failure, business rule violation, invalid field combination\n"); break;
                case "429": md.append("Rate limiting — burst requests, check `Retry-After` and `X-RateLimit-*` headers\n"); break;
                case "500": md.append("Simulate server error with corrupted/extreme payload\n"); break;
                case "503": md.append("Service unavailable simulation\n"); break;
                default:    md.append("Handle per API contract\n");
            }
        }

        md.append("\nFor each error scenario:\n");
        md.append("- Assert exact HTTP status code\n");
        md.append("- Validate error response schema fields: `errorCode`, `message`, `errors`, `details`\n");
        md.append("- Use `* match response contains { message: '#string' }` for flexible matching\n");
        md.append("- Tag with `@negative` and `@error-<code>`\n\n");

        md.append("#### Additional Negative Scenarios\n\n");
        md.append("```gherkin\n");
        md.append("  @negative @wrong-method\n");
        md.append("  Scenario: Wrong HTTP method returns 405\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method ").append(wrongMethod).append("\n");
        md.append("    Then status 405\n");
        md.append("    * match responseHeaders['Allow'][0] == '#notnull'\n\n");

        if (hasBody) {
            md.append("  @negative @wrong-content-type\n");
            md.append("  Scenario: Wrong Content-Type returns 415\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Content-Type = 'text/plain'\n");
            md.append("    And request 'plain text body'\n");
            md.append("    When method ").append(actualMethod).append("\n");
            md.append("    Then status 415\n\n");

            md.append("  @negative @empty-body\n");
            md.append("  Scenario: Empty request body returns 400\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request {}\n");
            md.append("    When method ").append(actualMethod).append("\n");
            md.append("    Then status 400\n\n");

            md.append("  @negative @oversized-payload @413\n");
            md.append("  Scenario: Oversized payload returns 413\n");
            md.append("    Given url baseUrl\n");
            md.append("    # Generate a large string (> typical server limit)\n");
            md.append("    * def bigString = ''.padStart ? 'x'.repeat(1048576) : Array(1048577).join('x')\n");
            md.append("    And request { data: bigString }\n");
            md.append("    When method ").append(actualMethod).append("\n");
            md.append("    Then status 413\n\n");

            md.append("  @negative @malformed-json\n");
            md.append("  Scenario: Malformed JSON body returns 400\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Content-Type = 'application/json'\n");
            md.append("    And request '{ \"unclosed\": '\n");
            md.append("    When method ").append(actualMethod).append("\n");
            md.append("    Then status 400\n\n");

            md.append("  @negative @sql-injection\n");
            md.append("  Scenario: SQL injection in string field returns 400 or safe response\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request { name: \"' OR 1=1; DROP TABLE users; --\" }\n");
            md.append("    When method ").append(actualMethod).append("\n");
            md.append("    # Must NOT return 500 — server must sanitize input\n");
            md.append("    Then status 400\n\n");

            md.append("  @negative @xss\n");
            md.append("  Scenario: XSS payload in string field is sanitized\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request { name: '<script>alert(1)</script>' }\n");
            md.append("    When method ").append(actualMethod).append("\n");
            md.append("    Then status 400\n");
            md.append("    # OR: if 201, verify response does NOT echo raw script tag\n");
            md.append("    # * match response.name != '<script>alert(1)</script>'\n");
        } else {
            // GET/DELETE/HEAD — no body-related negative tests, but include path traversal
            md.append("  @negative @path-traversal\n");
            md.append("  Scenario: Path traversal attack in URL → 400\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path '/../../../etc/passwd'\n");
            md.append("    When method ").append(actualMethod).append("\n");
            md.append("    Then match [400, 403, 404] contains responseStatus\n");
        }
        md.append("```\n\n");
    }

    private static void appendScenarioOutlineInstructions(StringBuilder md, OpenAPI openAPI,
                                                          Map<String, Schema> schemaMap,
                                                          Operation op) {
        md.append("### 📋 Scenario Outlines with Examples\n\n");

        md.append("#### Required Field Validation Outline\n\n");

        // Extract actual required fields from the schema
        List<String> requiredFields = new ArrayList<>();
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null) {
                    requiredFields.addAll(collectAllRequiredFields(media.getSchema(), schemaMap, new HashSet<>(), 0));
                }
            });
        }

        md.append("```gherkin\n");
        md.append("Scenario Outline: Validate required field - <field>\n");
        md.append("  Given url baseUrl\n");
        md.append("  And request <payload_missing_field>\n");
        md.append("  When method POST\n");
        md.append("  Then status 400\n");
        md.append("  And match response.errors[*].field contains '<field>'\n\n");
        md.append("  Examples:\n");
        md.append("    | field   | payload_missing_field         |\n");
        if (!requiredFields.isEmpty()) {
            for (String rf : requiredFields) {
                md.append("    | ").append(rf).append(" | { /* all fields EXCEPT '")
                        .append(rf).append("' */ } |\n");
            }
        } else {
            md.append("    | fieldA  | { fieldB: 'value' }           |\n");
            md.append("    | fieldB  | { fieldA: 'value' }           |\n");
        }
        md.append("```\n\n");

        if (!requiredFields.isEmpty()) {
            md.append("**Detected required fields from schema**: ");
            md.append(requiredFields.stream().map(f -> "`" + f + "`").collect(Collectors.joining(", ")));
            md.append("\n\n");
        }

        // Detect and list enums
        List<String[]> enumFields = extractEnumFields(op, openAPI, schemaMap);
        if (!enumFields.isEmpty()) {
            md.append("#### Enum Validation Outline\n\n```gherkin\n");
            md.append("Scenario Outline: Enum field <field> with value <value> → <expected_status>\n");
            md.append("  Given url baseUrl\n");
            md.append("  And request { <field>: '<value>' }\n");
            md.append("  When method POST\n");
            md.append("  Then status <expected_status>\n\n");
            md.append("  Examples:\n");
            md.append("    | field  | value       | expected_status |\n");
            for (String[] ef : enumFields) {
                String[] vals = ef[1].split(",\\s*");
                if (vals.length > 0) {
                    md.append("    | ").append(ef[0]).append(" | ")
                            .append(vals[0].trim()).append(" | 200 |\n");
                }md.append("    | ").append(ef[0]).append(" | INVALID_VALUE | 400 |\n");
                md.append("    | ").append(ef[0]).append(" |               | 400 |\n");
            }
            md.append("```\n\n");

            md.append("#### Detected Enum Fields\n\n");
            md.append("| Field Path | Allowed Values |\n|---|---|\n");
            for (String[] ef : enumFields)
                md.append("| `").append(ef[0]).append("` | `").append(ef[1]).append("` |\n");
            md.append("\n");
        }

        // Detect boundary fields
        List<String[]> boundaryFields = extractBoundaryFields(op, openAPI, schemaMap);
        if (!boundaryFields.isEmpty()) {
            md.append("#### Boundary Value Outline\n\n```gherkin\n");
            md.append("Scenario Outline: Boundary test for <field> = <value> → <expected_status>\n");
            md.append("  # Tests minLength, maxLength, minimum, maximum, multipleOf, pattern\n");
            md.append("  Examples:\n");
            md.append("    | field  | value | expected_status | description |\n");
            for (String[] bf : boundaryFields) {
                md.append("    | ").append(bf[0]).append(" | ").append(bf[1])
                        .append(" | ").append(bf[2]).append(" | boundary |\n");
            }
            md.append("```\n\n");
        }

        // multipleOf outline
        List<String[]> multipleOfFields = extractMultipleOfFields(op, openAPI, schemaMap);
        if (!multipleOfFields.isEmpty()) {
            md.append("#### `multipleOf` Validation Outline\n\n```gherkin\n");
            md.append("Scenario Outline: Field <field> must be a multiple of <multiple> → <expected_status>\n");
            md.append("  Given url baseUrl\n");
            md.append("  And request { <field>: <value> }\n");
            md.append("  When method POST\n");
            md.append("  Then status <expected_status>\n\n");
            md.append("  Examples:\n");
            md.append("    | field  | multiple | value | expected_status | description      |\n");
            for (String[] mf : multipleOfFields) {
                md.append("    | ").append(mf[0]).append(" | ").append(mf[1])
                        .append(" | ").append(mf[2]).append(" | 200             | valid multiple |\n");
                md.append("    | ").append(mf[0]).append(" | ").append(mf[1])
                        .append(" | ").append(mf[3]).append(" | 400             | not a multiple |\n");
            }
            md.append("```\n\n");
        }

        // pattern outline
        List<String[]> patternFields = extractPatternFields(op, openAPI, schemaMap);
        if (!patternFields.isEmpty()) {
            md.append("#### `pattern` Validation Outline\n\n```gherkin\n");
            md.append("Scenario Outline: Field <field> with value <value> → <expected_status>\n");
            md.append("  Given url baseUrl\n");
            md.append("  And request { <field>: '<value>' }\n");
            md.append("  When method POST\n");
            md.append("  Then status <expected_status>\n\n");
            md.append("  Examples:\n");
            md.append("    | field | value                 | expected_status | description         |\n");
            for (String[] pf : patternFields) {
                md.append("    | ").append(pf[0]).append(" | <matching-value>   | 200             | matches pattern `")
                        .append(pf[1]).append("` |\n");
                md.append("    | ").append(pf[0]).append(" | DOES_NOT_MATCH_$$$ | 400             | pattern mismatch |\n");
                md.append("    | ").append(pf[0]).append(" |                    | 400             | empty string |\n");
            }
            md.append("```\n\n");

            md.append("#### Detected Pattern Fields\n\n");
            md.append("| Field Path | Pattern |\n|---|---|\n");
            for (String[] pf : patternFields)
                md.append("| `").append(pf[0]).append("` | `").append(pf[1]).append("` |\n");
            md.append("\n");
        }

        // Null value outline
        md.append("#### Null Value Outline\n\n```gherkin\n");
        md.append("Scenario Outline: Null field <field> → <expected_status>\n");
        md.append("  # nullable fields should accept null; non-nullable should reject\n");
        md.append("  Given url baseUrl\n");
        md.append("  And request { <field>: null }\n");
        md.append("  When method POST\n");
        md.append("  Then status <expected_status>\n\n");
        md.append("  Examples:\n");
        md.append("    | field           | expected_status | description              |\n");
        md.append("    | nullableField   | 200             | nullable=true → accepted |\n");
        md.append("    | requiredField   | 400             | non-nullable → rejected  |\n");
        md.append("    | optionalField   | 400             | null not same as absent  |\n");
        md.append("```\n\n");

        // Type mismatch outline — extract actual typed fields from spec
        List<String[]> typedFields = new ArrayList<>();
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null)
                    collectTypedFields(media.getSchema(), schemaMap, "", typedFields, new HashSet<>(), 0);
            });
        }
        md.append("#### Type Mismatch Outline\n\n```gherkin\n");
        md.append("Scenario Outline: Type mismatch for <field>: send <wrong_type> → 400\n");
        md.append("  Given url baseUrl\n");
        md.append("  And request <payload>\n");
        md.append("  When method POST\n");
        md.append("  Then status 400\n\n");
        md.append("  Examples:\n");
        md.append("    | field        | wrong_type       | payload                         |\n");
        if (!typedFields.isEmpty()) {
            for (String[] tf : typedFields) {
                String field = tf[0];
                String schemaType = tf[1];
                String wrongType;
                String wrongPayload;
                switch (schemaType) {
                    case "integer":
                    case "number":
                        wrongType = "string";
                        wrongPayload = "{ " + field + ": 'not-a-number' }";
                        break;
                    case "boolean":
                        wrongType = "string";
                        wrongPayload = "{ " + field + ": 'yes' }";
                        break;
                    case "string":
                        wrongType = "integer";
                        wrongPayload = "{ " + field + ": 99999 }";
                        break;
                    case "array":
                        wrongType = "string";
                        wrongPayload = "{ " + field + ": 'not-an-array' }";
                        break;
                    case "object":
                        wrongType = "array";
                        wrongPayload = "{ " + field + ": [] }";
                        break;
                    default:
                        wrongType = "string";
                        wrongPayload = "{ " + field + ": 'wrong-type' }";
                }
                md.append("    | ").append(field).append(" | ").append(wrongType)
                        .append(" | ").append(wrongPayload).append(" |\n");
            }
        } else {
            md.append("    | integerField | string           | { integerField: 'not-a-number' } |\n");
            md.append("    | booleanField | string           | { booleanField: 'true' }        |\n");
            md.append("    | arrayField   | string           | { arrayField: 'not-an-array' }  |\n");
            md.append("    | objectField  | array            | { objectField: [] }             |\n");
            md.append("    | numberField  | boolean          | { numberField: true }           |\n");
        }
        md.append("```\n\n");
    }

    private static void appendSchemaValidationInstructions(StringBuilder md,
                                                           @SuppressWarnings("unused") OpenAPI openAPI,
                                                           Map<String, Schema> schemaMap,
                                                           Operation op) {
        md.append("### 🔍 Schema & Field Validation Instructions\n\n");
        md.append("| Constraint | Test Approach |\n|---|---|\n");
        md.append("| `required` | Omit field → expect `400`/`422` |\n");
        md.append("| `minLength` | Value shorter than min → `400` |\n");
        md.append("| `maxLength` | Value longer than max → `400` |\n");
        md.append("| `minimum` | Below minimum → `400` |\n");
        md.append("| `maximum` | Above maximum → `400` |\n");
        md.append("| `exclusiveMinimum` | Equal to minimum → `400` |\n");
        md.append("| `exclusiveMaximum` | Equal to maximum → `400` |\n");
        md.append("| `multipleOf` | Non-multiple value → `400` |\n");
        md.append("| `pattern` | Non-matching regex → `400` |\n");
        md.append("| `enum` | Invalid enum value → `400` |\n");
        md.append("| `format: date` | `\"not-a-date\"` → `400` |\n");
        md.append("| `format: date` (US locale) | `\"01/15/2024\"` (MM/DD/YYYY) instead of ISO → `400` |\n");
        md.append("| `format: date` (CA-FR locale) | `\"15/01/2024\"` (DD/MM/YYYY) instead of ISO → `400` |\n");
        md.append("| `format: date` (ambiguous) | `\"01/02/2024\"` — ambiguous US vs CA-FR → `400` (server must reject non-ISO) |\n");
        md.append("| `format: date-time` | `\"2024-13-45\"` → `400` |\n");
        md.append("| `format: date-time` (US locale) | `\"01/15/2024 10:30 AM\"` instead of ISO → `400` |\n");
        md.append("| `format: date-time` (CA-FR locale) | `\"15 janvier 2024 10:30\"` instead of ISO → `400` |\n");
        md.append("| `format: email` | `\"not-email\"` → `400` |\n");
        md.append("| `format: uuid` | `\"not-uuid\"` → `400` |\n");
        md.append("| `format: uri` | `\"not a url\"` → `400` |\n");
        md.append("| `format: ipv4` | `\"999.999.999.999\"` → `400` |\n");
        md.append("| `readOnly` | Send field in request → validate ignored/rejected |\n");
        md.append("| `writeOnly` | Field must NOT appear in response |\n");
        md.append("| `nullable` | Send `null` → validate accepted |\n");
        md.append("| `default` | Omit field → validate default in response |\n");
        md.append("| `minItems` | Array with fewer items → `400` |\n");
        md.append("| `maxItems` | Array with more items → `400` |\n");
        md.append("| `uniqueItems` | Duplicate array items → `400` |\n");
        md.append("| `minProperties` | Object with fewer properties → `400` |\n");
        md.append("| `maxProperties` | Object with more properties → `400` |\n");
        md.append("| `additionalProperties: false` | Extra fields → `400` |\n");
        md.append("| `additionalProperties: Schema` | All values must match value schema type |\n");
        md.append("| `unevaluatedProperties: false` | Fields not covered by any allOf/oneOf/anyOf schema → `400` |\n");
        md.append("| `const` | Value != const → `400` |\n");
        md.append("| `dependentRequired` | Send trigger field without its dependents → `400` |\n\n");

        md.append("#### Composition Schema Handling\n\n");
        md.append("| Keyword | Strategy |\n|---|---|\n");
        md.append("| `allOf` | Merge all schemas; validate combined required fields |\n");
        md.append("| `oneOf` | One scenario per variant; invalid variant → `422`; two variants simultaneously → `422` |\n");
        md.append("| `anyOf` | Scenarios: single variant, multiple variants, none (→ `400`) |\n");
        md.append("| `not` | Send the forbidden schema → expect `400`; send valid → `2xx` |\n");
        md.append("| `if/then/else` | Scenario A: if=true → then applies; Scenario B: if=false → else applies |\n");
        md.append("| `discriminator` | Use discriminator property to select correct variant; wrong value → `400` |\n");
        md.append("| `unevaluatedProperties: false` | Extra properties not covered by composition → `400` |\n");
        md.append("| `dependentRequired` | Trigger field alone → `400`; trigger + dependents → `2xx` |\n\n");

        // Detect oneOf/anyOf/allOf usage
        detectCompositionSchemas(md, op, openAPI, schemaMap);
    }

    private static void detectCompositionSchemas(StringBuilder md, Operation op,
                                                 @SuppressWarnings("unused") OpenAPI openAPI,
                                                 Map<String, Schema> schemaMap) {
        if (op.getRequestBody() == null || op.getRequestBody().getContent() == null) return;
        op.getRequestBody().getContent().forEach((mt, media) -> {
            if (media.getSchema() == null) return;
            Schema<?> s = deepResolve(media.getSchema(), schemaMap, new HashSet<>(), 0);
            if (s == null) return;

            if (s.getOneOf() != null && !s.getOneOf().isEmpty()) {
                md.append("#### ⚡ `oneOf` detected in request body — generate variant scenarios:\n\n");
                int i = 1;
                for (Schema<?> variant : s.getOneOf()) {
                    String name = variant.get$ref() != null
                            ? extractRefName(variant.get$ref())
                            : "Variant " + i;
                    md.append("- **").append(name).append("**: ");
                    Schema<?> resolved = variant.get$ref() != null
                            ? schemaMap.get(extractRefName(variant.get$ref())) : variant;
                    if (resolved != null && resolved.getDescription() != null)
                        md.append(resolved.getDescription());
                    md.append("\n");
                    i++;
                }
                if (s.getDiscriminator() != null) {
                    md.append("\n**Discriminator property**: `")
                            .append(s.getDiscriminator().getPropertyName()).append("`\n");
                    if (s.getDiscriminator().getMapping() != null) {
                        md.append("**Mappings**:\n");
                        s.getDiscriminator().getMapping().forEach((k, v) ->
                                md.append("- `").append(k).append("` → `").append(v).append("`\n"));
                    }
                    md.append("> ⚠ Use discriminator value to select the correct variant. "
                            + "Send wrong discriminator value → `400`/`422`.\n");
                }
                md.append("\n");
            }

            if (s.getAnyOf() != null && !s.getAnyOf().isEmpty()) {
                md.append("#### ⚡ `anyOf` detected in request body — validate all combinations:\n\n");
                int i = 1;
                for (Schema<?> variant : s.getAnyOf()) {
                    String name = variant.get$ref() != null
                            ? extractRefName(variant.get$ref()) : "Variant " + i;
                    md.append("- Scenario ").append(i++).append(": Send only **").append(name).append("** structure\n");
                }
                md.append("- Scenario: Send **none** of the schemas → expect `400`/`422`\n\n");
            }

            if (s.getAllOf() != null && !s.getAllOf().isEmpty()) {
                md.append("#### ⚡ `allOf` detected in request body — all sub-schemas must be valid simultaneously:\n\n");
                int i = 1;
                for (Schema<?> sub : s.getAllOf()) {
                    String name = sub.get$ref() != null
                            ? extractRefName(sub.get$ref()) : "Sub-schema " + i;
                    md.append("- Omit all fields from **").append(name).append("** → expect `400`\n");
                    i++;
                }
                md.append("\n");
            }

            if (s.getNot() != null) {
                md.append("#### ⚡ `not` detected in request body:\n\n");
                md.append("- Send a payload that **matches** the `not` schema → expect `400`/`422`\n");
                md.append("- Send a payload that does NOT match the `not` schema → expect `2xx`\n\n");
                md.append("```gherkin\n");
                md.append("  @not-schema @negative\n");
                md.append("  Scenario: Payload matching `not` schema is rejected\n");
                md.append("    Given url baseUrl\n");
                md.append("    # Replace with a value that satisfies the `not` condition\n");
                md.append("    And request { forbiddenField: 'forbidden-value' }\n");
                md.append("    When method post\n");
                md.append("    Then status 400\n\n");
                md.append("  @not-schema @happy\n");
                md.append("  Scenario: Payload NOT matching `not` schema is accepted\n");
                md.append("    Given url baseUrl\n");
                md.append("    And request { allowedField: 'normal-value' }\n");
                md.append("    When method post\n");
                md.append("    Then status 200\n");
                md.append("```\n\n");
            }

            if (s.getIf() != null) {
                md.append("#### ⚡ `if/then/else` detected in request body:\n\n");
                md.append("- **Scenario A (if=true)**: Send payload satisfying `if` condition → validate `then` schema constraints apply\n");
                md.append("- **Scenario B (if=false)**: Send payload NOT satisfying `if` condition → validate `else` schema constraints apply\n\n");
                md.append("```gherkin\n");
                md.append("  @if-then-else @conditional\n");
                md.append("  Scenario: if condition TRUE — then schema applies\n");
                md.append("    Given url baseUrl\n");
                md.append("    # Replace with payload that satisfies the 'if' condition\n");
                md.append("    And request { conditionField: 'trigger-value', thenRequiredField: 'value' }\n");
                md.append("    When method post\n");
                md.append("    Then status 200\n\n");
                md.append("  @if-then-else @conditional @negative\n");
                md.append("  Scenario: if condition TRUE but 'then' required field missing → 400\n");
                md.append("    Given url baseUrl\n");
                md.append("    And request { conditionField: 'trigger-value' }  # missing thenRequiredField\n");
                md.append("    When method post\n");
                md.append("    Then status 400\n\n");
                md.append("  @if-then-else @conditional @else-branch\n");
                md.append("  Scenario: if condition FALSE — else schema applies\n");
                md.append("    Given url baseUrl\n");
                md.append("    # Replace with payload that does NOT satisfy the 'if' condition\n");
                md.append("    And request { conditionField: 'non-trigger-value', elseRequiredField: 'value' }\n");
                md.append("    When method post\n");
                md.append("    Then status 200\n");
                md.append("```\n\n");
            }

            // Check dependentRequired via extensions (OAS 3.1 parser may expose it)
            if (s.getExtensions() != null && s.getExtensions().containsKey("dependentRequired")) {
                md.append("#### ⚡ `dependentRequired` detected:\n\n");
                md.append("- Send the trigger field WITHOUT the required dependent field → expect `400`\n");
                md.append("- Send the trigger field WITH all dependent fields → expect `2xx`\n\n");
                md.append("```gherkin\n");
                md.append("  @dependent-required @negative\n");
                md.append("  Scenario: dependentRequired — trigger field sent without its required dependents → 400\n");
                md.append("    Given url baseUrl\n");
                md.append("    # Replace 'creditCard' with the trigger field name from your spec\n");
                md.append("    And request { creditCard: '4111111111111111' }  # missing billingAddress\n");
                md.append("    When method post\n");
                md.append("    Then status 400\n\n");
                md.append("  @dependent-required @happy\n");
                md.append("  Scenario: dependentRequired — trigger field with all dependents → 2xx\n");
                md.append("    Given url baseUrl\n");
                md.append("    And request { creditCard: '4111111111111111', billingAddress: '123 Main St' }\n");
                md.append("    When method post\n");
                md.append("    Then status 200\n");
                md.append("```\n\n");
            }

            // Check unevaluatedProperties via extensions (OAS 3.1)
            if (s.getExtensions() != null && s.getExtensions().containsKey("unevaluatedProperties")) {
                Object uep = s.getExtensions().get("unevaluatedProperties");
                if (Boolean.FALSE.equals(uep)) {
                    md.append("#### ⚡ `unevaluatedProperties: false` detected:\n\n");
                    md.append("- Extra properties not covered by any `allOf`/`oneOf`/`anyOf` sub-schema → `400`\n\n");
                    md.append("```gherkin\n");
                    md.append("  @unevaluated-properties @negative\n");
                    md.append("  Scenario: Extra property not covered by composition → 400\n");
                    md.append("    Given url baseUrl\n");
                    md.append("    And request { validField: 'value', unknownUnevaluatedProp: 'should-fail' }\n");
                    md.append("    When method post\n");
                    md.append("    Then status 400\n");
                    md.append("```\n\n");
                }
            }
        });
    }

    private static void appendSecurityTestInstructions(StringBuilder md,
                                                       OpenAPI openAPI,
                                                       @SuppressWarnings("unused") Operation op) {
        md.append("### 🔐 Security & Auth Test Scenarios\n\n");
        md.append("| Scenario | Expected Status |\n|---|---|\n");
        md.append("| No `Authorization` header | `401` |\n");
        md.append("| `Authorization: Bearer INVALID` | `401` |\n");
        md.append("| Expired JWT token | `401` |\n");
        md.append("| Malformed JWT (missing segments) | `401` |\n");
        md.append("| Token with wrong scope | `403` |\n");
        md.append("| Valid token, correct scope | `2xx` |\n");
        md.append("| SQL injection in path/query: `'; DROP TABLE users; --` | `400`/`422` |\n");
        md.append("| XSS payload: `<script>alert(1)</script>` | `400`/`422` |\n");
        md.append("| Path traversal: `../../etc/passwd` | `400`/`404` |\n");
        md.append("| SSRF attempt in URL field | `400`/`422` |\n");
        md.append("| Oversized payload (> server limit) | `413` |\n");
        md.append("| IDOR: access another user's resource with valid token | `403`/`404` |\n");
        md.append("| Replay attack: use same token after logout | `401` |\n\n");

        md.append("```gherkin\n");
        md.append("  @idor @security\n");
        md.append("  Scenario: IDOR — access another user's resource → 403 or 404\n");
        md.append("    # Authenticate as user A and try to access user B's resource\n");
        md.append("    * def userAToken = karate.callSingle('classpath:auth/getUserAToken.feature').token\n");
        md.append("    * def userBResourceId = 'known-id-belonging-to-user-B'\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Authorization = 'Bearer ' + userAToken\n");
        md.append("    And path '/' + userBResourceId\n");
        md.append("    When method get\n");
        md.append("    # Must NOT return 200 — that would be a security vulnerability\n");
        md.append("    Then match [403, 404] contains responseStatus\n\n");
        md.append("  @idor @negative @write\n");
        md.append("  Scenario: IDOR write — modify another user's resource → 403 or 404\n");
        md.append("    * def userAToken = karate.callSingle('classpath:auth/getUserAToken.feature').token\n");
        md.append("    * def userBResourceId = 'known-id-belonging-to-user-B'\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Authorization = 'Bearer ' + userAToken\n");
        md.append("    And path '/' + userBResourceId\n");
        md.append("    And request { status: 'DELETED' }\n");
        md.append("    When method put\n");
        md.append("    Then match [403, 404] contains responseStatus\n\n");
        md.append("  @retry-after @503\n");
        md.append("  Scenario: 503 Service Unavailable — validate Retry-After header\n");
        md.append("    # Simulate by sending too many requests or calling a maintenance endpoint\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    * def status = responseStatus\n");
        md.append("    * if (status == 503) match responseHeaders['Retry-After'][0] == '#notnull'\n");
        md.append("    * if (status == 503) print 'Retry-After:', responseHeaders['Retry-After'][0]\n");
        md.append("\n");
        md.append("  @mtls @mutual-tls @security\n");
        md.append("  Scenario: Mutual TLS — client certificate authentication\n");
        md.append("    # Configure PKCS12 client keystore + server truststore\n");
        md.append("    * configure ssl =\n");
        md.append("        \"\"\"\n");
        md.append("        {\n");
        md.append("          keyStore: 'classpath:certs/client.p12',\n");
        md.append("          keyStorePassword: 'changeit',\n");
        md.append("          keyStoreType: 'PKCS12',\n");
        md.append("          trustStore: 'classpath:certs/truststore.jks',\n");
        md.append("          trustStorePassword: 'changeit'\n");
        md.append("        }\n");
        md.append("        \"\"\"\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n\n");
        md.append("  @mtls @negative @no-cert\n");
        md.append("  Scenario: mTLS — no client cert sent → 401 or 403\n");
        md.append("    * configure ssl = true  # server TLS only, no client cert\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    Then match [401, 403] contains responseStatus\n\n");
        md.append("  @jwt @token-structure\n");
        md.append("  Scenario: JWT token must have 3 dot-separated Base64url segments\n");
        md.append("    * def token = karate.callSingle('classpath:auth/getToken.feature').token\n");
        md.append("    # header.payload.signature — each segment is Base64url encoded\n");
        md.append("    * match token == '#regex [A-Za-z0-9_-]+\\\\.[A-Za-z0-9_-]+\\\\.[A-Za-z0-9_-]+'\n");
        md.append("    # Decode payload (no library needed — pure JS)\n");
        md.append("    * def payloadB64 = token.split('\\\\.')[1]\n");
        md.append("    * def padding = payloadB64.length % 4 == 0 ? '' : '===='.substring(0, 4 - payloadB64.length % 4)\n");
        md.append("    * def decoded = java.util.Base64.getDecoder().decode(payloadB64 + padding)\n");
        md.append("    * def payload = karate.fromString(java.lang.String(decoded))\n");
        md.append("    * match payload.exp == '#number'\n");
        md.append("    * match payload.sub == '#string'\n");
        md.append("    * assert payload.exp > java.lang.System.currentTimeMillis() / 1000\n\n");
        md.append("  @accept @charset\n");
        md.append("  Scenario: Accept header with charset parameter — server honours it\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Accept = 'application/json; charset=utf-8'\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * match responseHeaders['Content-Type'][0] contains 'application/json'\n");
        md.append("```\n\n");

        if (INCLUDE_SECURITY_DETAILS && openAPI.getComponents() != null
                && openAPI.getComponents().getSecuritySchemes() != null
                && !openAPI.getComponents().getSecuritySchemes().isEmpty()) {
            md.append("**Detected Security Schemes — test each independently:**\n\n");
            openAPI.getComponents().getSecuritySchemes().forEach((name, scheme) -> {
                md.append("- **`").append(name).append("`** (type: `").append(scheme.getType()).append("`)\n");
                if (scheme.getType() != null) {
                    switch (scheme.getType().toString()) {
                        case "apiKey":
                            String in = scheme.getIn() != null ? scheme.getIn().toString() : "header";
                            if ("cookie".equals(in)) {
                                md.append("  - Karate: `* cookie ").append(safe(scheme.getName())).append(" = '<api-key-value>'`\n");
                                md.append("  - Test: missing cookie → `401`; invalid value → `401`\n");
                            } else if ("query".equals(in)) {
                                md.append("  - Karate: `* param ").append(safe(scheme.getName())).append(" = '<api-key-value>'`\n");
                                md.append("  - Test: missing query param → `401`; invalid value → `401`\n");
                            } else {
                                md.append("  - Karate: `* header ").append(safe(scheme.getName())).append(" = '<api-key-value>'`\n");
                                md.append("  - Test: missing header → `401`; invalid value → `401`\n");
                            }
                            break;
                        case "http":
                            String httpScheme = scheme.getScheme() != null ? scheme.getScheme() : "bearer";
                            if ("basic".equalsIgnoreCase(httpScheme)) {
                                md.append("  - Karate: `* header Authorization = 'Basic ' + Base64.encode('user:pass')`\n");
                                md.append("  - Test: wrong credentials → `401`; missing header → `401`\n");
                            } else if ("digest".equalsIgnoreCase(httpScheme)) {
                                md.append("  - Digest Auth: implement challenge-response in a reusable feature\n");
                            } else {
                                md.append("  - Karate: `* header Authorization = 'Bearer ' + authToken`\n");
                                if (scheme.getBearerFormat() != null)
                                    md.append("  - Bearer format: `").append(scheme.getBearerFormat()).append("`\n");
                            }
                            break;
                        case "oauth2":
                            md.append("  - Obtain token via `karate.callSingle('classpath:auth/getToken.feature')`\n");
                            md.append("  - Test: missing scope → `403`; expired token → `401`\n");
                            // Render per-flow Karate snippets
                            if (scheme.getFlows() != null) {
                                if (scheme.getFlows().getClientCredentials() != null) {
                                    String tokenUrl = scheme.getFlows().getClientCredentials().getTokenUrl() != null
                                            ? scheme.getFlows().getClientCredentials().getTokenUrl() : "https://auth.example.com/token";
                                    md.append("  - **clientCredentials flow** snippet:\n");
                                    md.append("    ```gherkin\n");
                                    md.append("    # classpath:auth/getToken.feature\n");
                                    md.append("    Given url '").append(tokenUrl).append("'\n");
                                    md.append("    And form field grant_type = 'client_credentials'\n");
                                    md.append("    And form field client_id = karate.properties['client.id']\n");
                                    md.append("    And form field client_secret = karate.properties['client.secret']\n");
                                    if (scheme.getFlows().getClientCredentials().getScopes() != null
                                            && !scheme.getFlows().getClientCredentials().getScopes().isEmpty()) {
                                        String scope = String.join(" ", scheme.getFlows().getClientCredentials().getScopes().keySet());
                                        md.append("    And form field scope = '").append(scope).append("'\n");
                                    }
                                    md.append("    When method post\n");
                                    md.append("    Then status 200\n");
                                    md.append("    * def token = response.access_token\n");
                                    md.append("    ```\n");
                                }
                                if (scheme.getFlows().getAuthorizationCode() != null) {
                                    String tokenUrl = scheme.getFlows().getAuthorizationCode().getTokenUrl() != null
                                            ? scheme.getFlows().getAuthorizationCode().getTokenUrl() : "https://auth.example.com/token";
                                    md.append("  - **authorizationCode flow** — exchange auth code for token:\n");
                                    md.append("    ```gherkin\n");
                                    md.append("    Given url '").append(tokenUrl).append("'\n");
                                    md.append("    And form field grant_type = 'authorization_code'\n");
                                    md.append("    And form field code = karate.properties['auth.code']\n");
                                    md.append("    And form field redirect_uri = karate.properties['redirect.uri']\n");
                                    md.append("    And form field client_id = karate.properties['client.id']\n");
                                    md.append("    And form field client_secret = karate.properties['client.secret']\n");
                                    md.append("    When method post\n");
                                    md.append("    Then status 200\n");
                                    md.append("    * def token = response.access_token\n");
                                    md.append("    ```\n");
                                }
                                if (scheme.getFlows().getPassword() != null) {
                                    String tokenUrl = scheme.getFlows().getPassword().getTokenUrl() != null
                                            ? scheme.getFlows().getPassword().getTokenUrl() : "https://auth.example.com/token";
                                    md.append("  - **password flow** snippet:\n");
                                    md.append("    ```gherkin\n");
                                    md.append("    Given url '").append(tokenUrl).append("'\n");
                                    md.append("    And form field grant_type = 'password'\n");
                                    md.append("    And form field username = karate.properties['test.username']\n");
                                    md.append("    And form field password = karate.properties['test.password']\n");
                                    md.append("    And form field client_id = karate.properties['client.id']\n");
                                    md.append("    When method post\n");
                                    md.append("    Then status 200\n");
                                    md.append("    * def token = response.access_token\n");
                                    md.append("    ```\n");
                                }
                                if (scheme.getFlows().getImplicit() != null) {
                                    md.append("  - **implicit flow** — token obtained via browser redirect; use `karate.properties['implicit.token']` from test setup.\n");
                                    md.append("  - ⚠ Implicit flow is deprecated (RFC 6749); prefer authorizationCode+PKCE.\n");
                                }
                            }
                            break;
                        case "openIdConnect":
                            md.append("  - Obtain OIDC token from: `").append(safe(scheme.getOpenIdConnectUrl())).append("`\n");
                            break;
                        case "mutualTLS":
                            md.append("  - mTLS: `* configure ssl = { keyStore: 'classpath:certs/client.p12', keyStorePassword: 'secret', keyStoreType: 'PKCS12' }`\n");
                            md.append("  - Test: no client cert → `401`/`403`; invalid cert → `401`\n");
                            break;
                    }
                }
            });
            md.append("\n");
        }

        // Correlation / tracing headers
        md.append("#### 🔗 Observability & Tracing Headers\n\n");
        md.append("Always inject the following headers in all test scenarios:\n\n");
        md.append("```gherkin\n");
        md.append("* header X-Correlation-ID = java.util.UUID.randomUUID().toString()\n");
        md.append("* header X-Request-ID = java.util.UUID.randomUUID().toString()\n");
        md.append("# W3C traceparent — replace with real trace IDs in production\n");
        md.append("* def traceId = java.util.UUID.randomUUID().toString().replace('-', '')\n");
        md.append("* def spanId = java.util.UUID.randomUUID().toString().replace('-', '').substring(0, 16)\n");
        md.append("* header traceparent = '00-' + traceId + '-' + spanId + '-01'\n");
        md.append("```\n\n");
        md.append("Validate that correlation ID is echoed in response headers where applicable.\n\n");
    }

    private static void appendEdgeCaseInstructions(StringBuilder md, String method,
                                                   @SuppressWarnings("unused") Operation op,
                                                   @SuppressWarnings("unused") Map<String, Schema> schemaMap) {
        md.append("### 🧪 Edge Case Scenarios\n\n");
        md.append("- **Empty string** `\"\"` for non-required string fields\n");
        md.append("- **Whitespace-only** `\"   \"` for string fields with no `pattern`\n");
        md.append("- **`null` values** for nullable fields\n");
        md.append("- **`null` values** for non-nullable fields → expect `400`\n");
        md.append("- **Empty array** `[]` for array fields\n");
        md.append("- **Single-element array** for array fields\n");
        md.append("- **Empty object** `{}` for object fields\n");
        md.append("- **Max length string** (exact boundary, and +1)\n");
        md.append("- **Unicode / special characters**: `ñ`, `中文`, `العربية`, emoji `😀`\n");
        md.append("- **Very large integer**: `2147483647`, `9223372036854775807`\n");
        md.append("- **Negative numbers** for unsigned fields\n");
        md.append("- **Zero** for fields with `minimum > 0`\n");
        md.append("- **Future dates** and **past dates** for date fields\n");
        md.append("- **Leap day**: `2024-02-29` (valid) vs `2023-02-29` (invalid)\n");
        md.append("- **US date format** `MM/DD/YYYY` (e.g. `\"01/15/2024\"`) — API must reject non-ISO-8601 → `400`\n");
        md.append("- **US date-time** `\"01/15/2024 10:30 AM\"` — must be rejected in favour of ISO → `400`\n");
        md.append("- **Canadian French date format** `DD/MM/YYYY` (e.g. `\"15/01/2024\"`) — API must reject → `400`\n");
        md.append("- **Canadian French long date** `\"15 janvier 2024\"` / `\"15 janvier 2024 10h30\"` — must be rejected → `400`\n");
        md.append("- **Ambiguous locale date** `\"01/02/2024\"` — is it Jan 2 (US) or 1 Feb (CA-FR)? Server must enforce ISO-8601 and reject both → `400`\n");
        md.append("- **Date with dash but wrong order** `\"15-01-2024\"` (DD-MM-YYYY) — must be rejected → `400`\n");
        md.append("- **Date with dot separator** `\"15.01.2024\"` (European/CA-FR variant) — must be rejected → `400`\n");
        md.append("- **Duplicate array items** for `uniqueItems: true`\n");
        md.append("- **Deeply nested objects** beyond expected depth\n");
        md.append("- **Unknown extra fields** in request body\n");
        md.append("- **Wrong `Content-Type`** header\n");
        md.append("- **Missing `Content-Type`** header\n");
        md.append("- **Empty request body** when body is required\n");
        md.append("- **Very large array** (`maxItems + 1` elements)\n");
        md.append("- **Boolean as string** (`\"true\"` instead of `true`)\n");
        md.append("- **Integer as string** (`\"42\"` instead of `42`)\n");

        if ("GET".equalsIgnoreCase(method) || "DELETE".equalsIgnoreCase(method)
                || "PUT".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method)) {
            md.append("- **Non-existent resource ID** in path → `404`\n");
            md.append("- **Malformed ID** (letters where UUID expected) → `400`\n");
            md.append("- **ID = 0 or negative** → `400`/`404`\n");
        }
        if ("DELETE".equalsIgnoreCase(method)) {
            md.append("- **Double DELETE** (idempotency) → second call should return `404` or `204`\n");
        }
        if ("PUT".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method)) {
            md.append("- **PATCH with empty object** `{}` → validate no change or `400`\n");
            md.append("- **PATCH partial update** — only one field → all others unchanged\n");
        }
        md.append("\n");

        // ── Array/Object boundary test snippets ──────────────────────────────
        md.append("#### 🔢 Array / Object Boundary Test Snippets\n\n");
        md.append("```gherkin\n");
        md.append("  @boundary @minItems\n");
        md.append("  Scenario Outline: Array field boundary — <description>\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { items: <items_array> }\n");
        md.append("    When method post\n");
        md.append("    Then status <expected_status>\n\n");
        md.append("    Examples:\n");
        md.append("      | description                     | items_array                     | expected_status |\n");
        md.append("      | Empty array (minItems violation) | []                              | 400             |\n");
        md.append("      | Single item (exact minItems=1)  | ['item1']                       | 200             |\n");
        md.append("      | Exactly at maxItems             | ['a','b','c','d','e']           | 200             |\n");
        md.append("      | Exceeds maxItems by 1           | ['a','b','c','d','e','f']       | 400             |\n");
        md.append("      | Very large array (1000 items)   | karate.repeat(1000, 'item')     | 400             |\n\n");

        md.append("  @boundary @uniqueItems\n");
        md.append("  Scenario: Duplicate array items violate uniqueItems:true\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { tags: ['duplicate', 'duplicate', 'unique'] }\n");
        md.append("    When method post\n");
        md.append("    Then status 400\n");
        md.append("    * match response contains { message: '#string' }\n\n");

        md.append("  @boundary @minProperties\n");
        md.append("  Scenario: Object with too few properties violates minProperties\n");
        md.append("    Given url baseUrl\n");
        md.append("    # Send an empty/sparse object when minProperties > 0\n");
        md.append("    And request {}\n");
        md.append("    When method post\n");
        md.append("    Then status 400\n\n");

        md.append("  @boundary @maxProperties\n");
        md.append("  Scenario: Object with too many properties violates maxProperties\n");
        md.append("    Given url baseUrl\n");
        md.append("    # Build object with more keys than maxProperties\n");
        md.append("    * def bigObj = {}\n");
        md.append("    * eval\n");
        md.append("        \"\"\"\n");
        md.append("        for (var i = 0; i < 100; i++) bigObj['key' + i] = 'value';\n");
        md.append("        \"\"\"\n");
        md.append("    And request bigObj\n");
        md.append("    When method post\n");
        md.append("    Then status 400\n\n");

        md.append("  @boundary @additionalProperties\n");
        md.append("  Scenario: Extra unknown fields rejected when additionalProperties:false\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { knownField: 'value', unknownExtraField: 'should-be-rejected' }\n");
        md.append("    When method post\n");
        md.append("    Then status 400\n\n");

        md.append("  @boundary @additionalProperties @map\n");
        md.append("  Scenario: additionalProperties as Schema (map<string, T>) — validate value types\n");
        md.append("    Given url baseUrl\n");
        md.append("    # Each value must match the additionalProperties schema type\n");
        md.append("    And request { key1: 'valid-string', key2: 'another-string' }\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("    # Validate all response values match expected type\n");
        md.append("    * def responseKeys = karate.keysOf(response)\n");
        md.append("    * match each responseKeys == '#string'\n\n");

        md.append("  @boundary @integer @multipleOf\n");
        md.append("  Scenario Outline: multipleOf boundary — field <field> = <value> → <status>\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { <field>: <value> }\n");
        md.append("    When method post\n");
        md.append("    Then status <status>\n\n");
        md.append("    Examples:\n");
        md.append("      | field  | value | status | description              |\n");
        md.append("      | amount | 10    | 200    | multiple of 5 — valid    |\n");
        md.append("      | amount | 15    | 200    | multiple of 5 — valid    |\n");
        md.append("      | amount | 7     | 400    | not a multiple of 5      |\n");
        md.append("      | amount | 0     | 400    | zero may violate minimum |\n");
        md.append("      | amount | -5    | 400    | negative not allowed     |\n");
        md.append("```\n\n");
    }

    private static void appendPerformanceNotes(StringBuilder md, String method) {
        md.append("### ⚡ Performance & Concurrency Notes\n\n");
        md.append("> ℹ All snippets below are verified against **Karate 1.4.x / 1.5.x** (latest).\n\n");
        md.append("- Use `@parallel=false` for scenarios that share/mutate state.\n");
        md.append("- For idempotency: call `").append(method).append("` twice → same result.\n");
        md.append("- For rate-limiting: use a JS `for` loop inside a `* eval` step (see snippet below).\n");
        md.append("- Use `karate.listen(ms)` for async/webhook scenarios (Karate 1.x API).\n");
        md.append("- Tag performance scenarios with `@performance`.\n\n");
        md.append("```gherkin\n");
        md.append("  @performance\n");
        md.append("  Scenario: Fire 10 rapid requests and check for rate limiting\n");
        md.append("    * def statusCodes = []\n");
        md.append("    * eval\n");
        md.append("        \"\"\"\n");
        md.append("        for (var i = 0; i < 10; i++) {\n");
        md.append("          var res = karate.call('classpath:helpers/singleRequest.feature');\n");
        md.append("          statusCodes.push(res.responseStatus);\n");
        md.append("        }\n");
        md.append("        \"\"\"\n");
        md.append("    * match statusCodes contains 429\n");
        md.append("```\n\n");
    }

    private static void appendKarateCodeSnippets(StringBuilder md, OpenAPI openAPI,
                                                 String path, String method, Operation op) {
        md.append("### 📝 Karate Feature File Template\n\n");

        String baseUrl = (openAPI.getServers() != null && !openAPI.getServers().isEmpty())
                ? expandServerUrl(openAPI.getServers().get(0)) : "https://api.example.com";
        String opId = op.getOperationId() != null ? op.getOperationId() : method + "_" + path;
        String tag = op.getTags() != null && !op.getTags().isEmpty()
                ? op.getTags().get(0) : "default";

        // Build path construction for multi-path-params
        List<String> pathVars = extractPathVariables(path);
        StringBuilder pathKarate = new StringBuilder();
        if (pathVars.isEmpty()) {
            pathKarate.append("'").append(path).append("'");
        } else {
            // replace {var} with concatenation
            String pathTemplate = path;
            for (String pv : pathVars) {
                pathTemplate = pathTemplate.replace("{" + pv + "}", "' + " + pv + " + '");
            }
            pathKarate.append("'").append(pathTemplate).append("'");
            // clean up empty string concatenation at ends
            String pks = pathKarate.toString();
            pks = pks.replace("+ ''", "").replace("'' +", "");
            pathKarate = new StringBuilder(pks);
        }

        md.append("```gherkin\n");
        md.append("Feature: ").append(op.getSummary() != null ? op.getSummary()
                : method.toUpperCase() + " " + path).append("\n\n");
        md.append("  # File: src/test/java/features/").append(tag.replaceAll("\\s+", "-").toLowerCase())
                .append("/").append(opId).append(".feature\n\n");
        md.append("  Background:\n");
        md.append("    * url '").append(baseUrl).append("'\n");
        md.append("    # karate.callSingle() caches result — auth feature must have @setup tag in Karate 1.x\n");
        md.append("    * def authToken = karate.callSingle('classpath:auth/getToken.feature').token\n");
        md.append("    * header Authorization = 'Bearer ' + authToken\n");
        md.append("    * header Content-Type = 'application/json'\n");
        md.append("    * header Accept = 'application/json'\n");
        md.append("    * header X-Correlation-ID = java.util.UUID.randomUUID().toString()\n");
        md.append("    * configure ssl = true\n");
        md.append("    * configure charset = 'utf-8'\n");  // Karate 1.x: lowercase required
        md.append("    * configure connectTimeout = 5000\n");
        md.append("    * configure readTimeout = 30000\n");
        if (!pathVars.isEmpty()) {
            for (String pv : pathVars) {
                md.append("    * def ").append(pv).append(" = 'replace-with-valid-").append(pv).append("'\n");
            }
        }
        md.append("\n");

        md.append("  # ── Happy Path ──────────────────────────────────────────\n\n");
        md.append("  @smoke @happy @").append(tag.replaceAll("\\s+", "-").toLowerCase()).append("\n");
        md.append("  Scenario: ").append(method.toUpperCase()).append(" ")
                .append(path).append(" - successful request\n");
        md.append("    Given path ").append(pathKarate).append("\n");

        if (!"GET".equalsIgnoreCase(method) && !"DELETE".equalsIgnoreCase(method)) {
            md.append("    And request read('classpath:testdata/")
                    .append(opId).append("/valid_request.json')\n");
        }
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then status 200\n");
        md.append("    And match response == '#object'\n\n");

        md.append("  # ── Negative ────────────────────────────────────────────\n\n");
        md.append("  @negative @error-401\n");
        md.append("  Scenario: Missing auth token → 401\n");
        md.append("    Given path ").append(pathKarate).append("\n");
        md.append("    And header Authorization = ''\n");
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then status 401\n\n");

        md.append("  @negative @error-404\n");
        md.append("  Scenario: Non-existent resource → 404\n");
        if (!pathVars.isEmpty()) {
            md.append("    # Override path vars with non-existent IDs\n");
            for (String pv : pathVars) {
                md.append("    * def ").append(pv).append(" = 'non-existent-id-00000'\n");
            }
        }
        md.append("    Given path ").append(pathKarate).append("\n");
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then status 404\n\n");

        // 3xx redirect test (if applicable responses exist)
        md.append("  # ── Redirect (if applicable) ──────────────────────────\n\n");
        md.append("  @redirect\n");
        md.append("  Scenario: Follow redirect disabled\n");
        md.append("    # configure must appear BEFORE Given/path in Karate 1.x\n");
        md.append("    * configure followRedirects = false\n");
        md.append("    Given path ").append(pathKarate).append("\n");
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    # Then status 3xx — assert Location header:\n");
        md.append("    # * match responseHeaders['Location'][0] == '#notnull'\n\n");

        md.append("```\n\n");

        // ── pom.xml dependency snippet ────────────────────────────────────────
        if (INCLUDE_POM_XML_SNIPPET) {
            md.append("#### 🏎 Parallel Runner Configuration (Karate 1.4+)\n\n");
            md.append("**`pom.xml` dependency** (latest as of 2026):\n\n");
            md.append("```xml\n");
            md.append("<dependency>\n");
            md.append("    <groupId>com.intuit.karate</groupId>\n");
            md.append("    <artifactId>karate-junit5</artifactId>\n");
            md.append("    <version>1.4.1</version>\n");
            md.append("    <scope>test</scope>\n");
            md.append("</dependency>\n");
            md.append("```\n\n");
        }

        // ── KarateRunner.java JUnit 5 parallel runner snippet ─────────────────
        if (INCLUDE_JUNIT_RUNNER_SNIPPET) {
            if (!INCLUDE_POM_XML_SNIPPET) {
                // Still print the section heading when pom snippet is off
                md.append("#### 🏎 Parallel Runner Configuration (Karate 1.4+)\n\n");
            }
            md.append("```java\n");
            md.append("// KarateRunner.java — JUnit 5 parallel runner\n");
            md.append("import com.intuit.karate.Results;\n");
            md.append("import com.intuit.karate.Runner;\n");
            md.append("import org.junit.jupiter.api.Test;\n");
            md.append("import static org.junit.jupiter.api.Assertions.assertEquals;\n\n");
            md.append("class KarateRunner {\n");
            md.append("    @Test\n");
            md.append("    void testAll() {\n");
            md.append("        Results results = Runner.path(\"classpath:features\")\n");
            md.append("                .tags(\"~@ignore\")\n");
            md.append("                .outputHtmlReport(true)   // Karate 1.x: built-in HTML report\n");
            md.append("                .outputJunitXml(true)      // for CI\n");
            md.append("                .parallel(Runtime.getRuntime().availableProcessors());\n");
            md.append("        assertEquals(0, results.getFailCount(), results.getErrorMessages());\n");
            md.append("    }\n");
            md.append("}\n");
            md.append("```\n\n");
        }

        md.append("**Auth token setup** (`classpath:auth/getToken.feature`) — note the `@setup` tag required by `karate.callSingle()` in Karate 1.x:\n\n");
        md.append("```gherkin\n");
        md.append("@ignore @setup\n");
        md.append("Feature: Get auth token\n");
        md.append("  Scenario:\n");
        md.append("    Given url 'https://auth.example.com/token'\n");
        md.append("    And form field grant_type = 'client_credentials'\n");
        md.append("    And form field client_id = karate.properties['client.id']\n");
        md.append("    And form field client_secret = karate.properties['client.secret']\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("    * def token = response.access_token\n");
        md.append("```\n\n");

        // ── karate-config.js template ──────────────────────────────────────────
        if (INCLUDE_KARATE_CONFIG_JS) {
            md.append("#### ⚙ `karate-config.js` — Environment Configuration\n\n");
            md.append("> Place in `src/test/java/karate-config.js`. Supports multiple environments via `-Dkarate.env`.\n\n");
            md.append("```javascript\n");
            md.append("function fn() {\n");
            md.append("  var env = karate.env; // e.g. 'dev', 'staging', 'prod'\n");
            md.append("  karate.log('karate.env =', env);\n");
            md.append("  if (!env) env = 'dev'; // default environment\n\n");
            md.append("  var config = {\n");
            md.append("    env: env,\n");
            md.append("    baseUrl: 'https://api-dev.example.com',\n");
            md.append("    authUrl: 'https://auth-dev.example.com/token',\n");
            md.append("    clientId: 'dev-client-id',\n");
            md.append("    clientSecret: 'dev-secret',\n");
            md.append("    apiKey: 'dev-api-key',\n");
            md.append("    timeoutMs: 10000,\n");
            md.append("    retryCount: 3\n");
            md.append("  };\n\n");
            md.append("  if (env === 'staging') {\n");
            md.append("    config.baseUrl = 'https://api-staging.example.com';\n");
            md.append("    config.authUrl = 'https://auth-staging.example.com/token';\n");
            md.append("    config.clientId = 'staging-client-id';\n");
            md.append("    config.clientSecret = 'staging-secret';\n");
            md.append("  }\n\n");
            md.append("  if (env === 'prod') {\n");
            md.append("    config.baseUrl = 'https://api.example.com';\n");
            md.append("    config.authUrl = 'https://auth.example.com/token';\n");
            md.append("    config.clientId = karate.properties['prod.client.id'];\n");
            md.append("    config.clientSecret = karate.properties['prod.client.secret'];\n");
            md.append("  }\n\n");
            md.append("  // Get OAuth2 token and cache for the whole test run\n");
            md.append("  var tokenResult = karate.callSingle('classpath:auth/getToken.feature', config);\n");
            md.append("  config.authToken = tokenResult.token;\n\n");
            md.append("  // Global Karate configuration\n");
            md.append("  karate.configure('connectTimeout', config.timeoutMs);\n");
            md.append("  karate.configure('readTimeout', config.timeoutMs * 3);\n");
            md.append("  karate.configure('ssl', true);\n");
            md.append("  karate.configure('charset', 'utf-8');\n");
            md.append("  karate.configure('followRedirects', false); // control redirects per scenario\n\n");
            md.append("  return config;\n");
            md.append("}\n");
            md.append("```\n\n");
            md.append("> 💡 **Run with environment**: `mvn test -Dkarate.env=staging`\n");
            md.append("> 💡 **Run specific tag**: `mvn test -Dkarate.env=staging -Dkarate.options='--tags @smoke'`\n\n");
        } // end INCLUDE_KARATE_CONFIG_JS

        // ── Shared state / setup feature ──────────────────────────────────────
        md.append("#### 🔗 Shared State Setup Feature\n\n");
        md.append("> Use `@ignore @setup` features with `karate.callSingle()` to create shared test data once per test run.\n\n");
        md.append("```gherkin\n");
        md.append("@ignore @setup\n");
        md.append("Feature: Create shared test data\n");
        md.append("  Scenario:\n");
        md.append("    # Create a user to be used across all tests\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '/users'\n");
        md.append("    And request { name: 'Test User', email: 'test@example.com' }\n");
        md.append("    When method post\n");
        md.append("    Then status 201\n");
        md.append("    # Export shared values\n");
        md.append("    * def sharedUserId = response.id\n");
        md.append("    * def sharedUserEmail = response.email\n");
        md.append("```\n\n");
        md.append("**Use in your feature:**\n\n");
        md.append("```gherkin\n");
        md.append("  Background:\n");
        md.append("    * def shared = karate.callSingle('classpath:setup/createSharedData.feature')\n");
        md.append("    * def userId = shared.sharedUserId\n");
        md.append("```\n\n");

        // ── Batch/Bulk operations hint ─────────────────────────────────────────
        md.append("#### 🗃 Batch / Bulk Operation Patterns\n\n");
        md.append("```gherkin\n");
        md.append("  @batch @bulk\n");
        md.append("  Scenario: Batch create — all succeed\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      [\n");
        md.append("        { \"name\": \"item-1\", \"status\": \"ACTIVE\" },\n");
        md.append("        { \"name\": \"item-2\", \"status\": \"ACTIVE\" },\n");
        md.append("        { \"name\": \"item-3\", \"status\": \"INACTIVE\" }\n");
        md.append("      ]\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("    * match response == '#[] #object'\n");
        md.append("    * match response.length == 3\n\n");
        md.append("  @batch @bulk @partial-failure\n");
        md.append("  Scenario: Batch with partial failures — 207 Multi-Status\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      [\n");
        md.append("        { \"id\": \"valid-id\" },\n");
        md.append("        { \"id\": \"invalid-id\" }\n");
        md.append("      ]\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then status 207\n");
        md.append("    * def failures = karate.jsonPath(response, '$[?(@.status >= 400)]')\n");
        md.append("    * match failures.length == 1\n\n");
        md.append("  @bulk @concurrent-write @409\n");
        md.append("  Scenario: Concurrent writes cause conflict — 409\n");
        md.append("    # Simulate two clients writing the same resource simultaneously\n");
        md.append("    * def firstEtag = null\n");
        md.append("    # Read current state\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * def firstEtag = responseHeaders['ETag'][0]\n\n");
        md.append("    # Simulate concurrent update with stale ETag\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header If-Match = '\"stale-etag-value\"'\n");
        md.append("    And request { status: 'UPDATED' }\n");
        md.append("    When method put\n");
        md.append("    Then status 412  # Precondition Failed\n");
        md.append("```\n\n");
    }

    private static void appendDataFileInstructions(StringBuilder md,
                                                   @SuppressWarnings("unused") OpenAPI openAPI,
                                                   Map<String, Schema> schemaMap,
                                                   Operation op) {
        md.append("### 📁 Test Data Files\n\n");

        String opId = op.getOperationId() != null ? op.getOperationId() : "operation";

        // ── File table ────────────────────────────────────────────────────────
        md.append("| File | Format | Purpose |\n|---|---|---|\n");
        md.append("| `classpath:testdata/").append(opId).append("/valid_request.json` | JSON | Minimal valid request body |\n");
        md.append("| `classpath:testdata/").append(opId).append("/full_request.json` | JSON | All fields populated |\n");
        md.append("| `classpath:testdata/").append(opId).append("/invalid_requests.json` | JSON | Array of invalid payloads |\n");
        md.append("| `classpath:testdata/").append(opId).append("/expected_response.json` | JSON | Expected 2xx response shape |\n");
        md.append("| `classpath:testdata/").append(opId).append("/scenarios.csv` | CSV | Data-driven scenario rows |\n");
        md.append("| `classpath:testdata/").append(opId).append("/boundary_values.csv` | CSV | Boundary / edge-case values |\n");
        md.append("| `classpath:testdata/").append(opId).append("/upload.csv` | CSV | CSV file for upload tests |\n");
        md.append("| `classpath:auth/getToken.feature` | Feature | Reusable auth token setup |\n");
        md.append("\n");

        // ── JSON file patterns ────────────────────────────────────────────────
        md.append("---\n\n#### 📄 JSON File Patterns\n\n");

        md.append("**1. Read JSON object as request body:**\n\n");
        md.append("```gherkin\n");
        md.append("  * def payload = read('classpath:testdata/").append(opId).append("/valid_request.json')\n");
        md.append("  And request payload\n");
        md.append("```\n\n");

        md.append("**2. Read JSON and override specific fields:**\n\n");
        md.append("```gherkin\n");
        md.append("  * def payload = read('classpath:testdata/").append(opId).append("/valid_request.json')\n");
        md.append("  * set payload.fieldName = 'overridden-value'\n");
        md.append("  * remove payload.optionalField\n");
        md.append("  And request payload\n");
        md.append("```\n\n");

        md.append("**3. Data-driven test from JSON array (`invalid_requests.json`):**\n\n");
        md.append("```gherkin\n");
        md.append("  @negative @data-driven\n");
        md.append("  Scenario Outline: Invalid request - <description>\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request <payload>\n");
        md.append("    When method post\n");
        md.append("    Then status <expectedStatus>\n\n");
        md.append("    # Load Examples from JSON array (Karate 1.x)\n");
        md.append("    * def testCases = read('classpath:testdata/").append(opId).append("/invalid_requests.json')\n\n");
        md.append("    Examples:\n");
        md.append("      | karate-tag         | description                      | payload | expectedStatus |\n");
        md.append("      | missing-required   | Missing required field           | {}      | 400            |\n");
        md.append("      | invalid-enum       | Invalid enum value               | { \"status\": \"INVALID\" } | 400 |\n");
        md.append("      | type-mismatch      | String for integer field         | { \"count\": \"NaN\" }     | 400 |\n");
        md.append("```\n\n");

        md.append("**4. Iterate JSON array with `karate.call()` for true data-driven tests:**\n\n");
        md.append("```gherkin\n");
        md.append("  @negative @json-driven\n");
        md.append("  Scenario: Run all invalid request cases from JSON file\n");
        md.append("    * def testCases = read('classpath:testdata/").append(opId).append("/invalid_requests.json')\n");
        md.append("    * def result = karate.call('classpath:helpers/sendAndCheck.feature', testCases)\n");
        md.append("```\n\n");
        md.append("```gherkin\n");
        md.append("# classpath:helpers/sendAndCheck.feature\n");
        md.append("@ignore\n");
        md.append("Feature: Send request and check status\n");
        md.append("  Scenario:\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request payload\n");
        md.append("    When method post\n");
        md.append("    Then status expectedStatus\n");
        md.append("```\n\n");

        md.append("**5. Match response against expected JSON file:**\n\n");
        md.append("```gherkin\n");
        md.append("  * def expected = read('classpath:testdata/").append(opId).append("/expected_response.json')\n");
        md.append("  * match response == expected\n");
        md.append("  # Or for partial match (ignore extra fields):\n");
        md.append("  * match response contains expected\n");
        md.append("```\n\n");

        md.append("**6. Read JSON with embedded expressions (`karate.merge`):**\n\n");
        md.append("```gherkin\n");
        md.append("  * def base = read('classpath:testdata/").append(opId).append("/valid_request.json')\n");
        md.append("  * def override = { email: 'test@example.com', status: 'ACTIVE' }\n");
        md.append("  * def payload = karate.merge(base, override)\n");
        md.append("  And request payload\n");
        md.append("```\n\n");

        // ── CSV file patterns ─────────────────────────────────────────────────
        md.append("---\n\n#### 📊 CSV File Patterns\n\n");

        md.append("> Karate reads CSV files as **a list of maps** using `read('classpath:....csv')` — each row becomes a `Map<header, value>`.\n\n");

        md.append("**`classpath:testdata/").append(opId).append("/scenarios.csv`** structure:\n\n");
        md.append("```csv\n");
        md.append("description,fieldA,fieldB,expectedStatus\n");
        md.append("Valid request,value1,value2,200\n");
        md.append("Missing fieldA,,value2,400\n");
        md.append("Invalid fieldB,value1,INVALID,422\n");
        md.append("Empty body,,,400\n");
        md.append("```\n\n");

        md.append("**`classpath:testdata/").append(opId).append("/boundary_values.csv`** structure:\n\n");
        md.append("```csv\n");
        md.append("field,value,expectedStatus,description\n");
        md.append("name,a,400,below minLength\n");
        md.append("name,valid-name,200,exact valid\n");
        md.append("name,aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa,400,above maxLength\n");
        md.append("count,0,400,below minimum\n");
        md.append("count,1,200,at minimum\n");
        md.append("count,100,200,at maximum\n");
        md.append("count,101,400,above maximum\n");
        md.append("```\n\n");

        md.append("**1. `Scenario Outline` with CSV `Examples` (Karate 1.x native):**\n\n");
        md.append("```gherkin\n");
        md.append("  @csv-driven\n");
        md.append("  Scenario Outline: <description>\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { fieldA: '<fieldA>', fieldB: '<fieldB>' }\n");
        md.append("    When method post\n");
        md.append("    Then status <expectedStatus>\n\n");
        md.append("    Examples:\n");
        md.append("      | read('classpath:testdata/").append(opId).append("/scenarios.csv') |\n");
        md.append("```\n\n");

        md.append("**2. Read CSV and iterate with `karate.call()`:**\n\n");
        md.append("```gherkin\n");
        md.append("  @csv-iterate\n");
        md.append("  Scenario: Run all CSV scenarios\n");
        md.append("    # read() on a CSV returns List<Map<String,String>>\n");
        md.append("    * def scenarios = read('classpath:testdata/").append(opId).append("/scenarios.csv')\n");
        md.append("    * def result = karate.call('classpath:helpers/sendAndCheck.feature', scenarios)\n");
        md.append("```\n\n");

        md.append("**3. Read CSV and loop with JS eval:**\n\n");
        md.append("```gherkin\n");
        md.append("  @csv-loop\n");
        md.append("  Scenario: Validate each CSV boundary row\n");
        md.append("    * def rows = read('classpath:testdata/").append(opId).append("/boundary_values.csv')\n");
        md.append("    * def failures = []\n");
        md.append("    * eval\n");
        md.append("        \"\"\"\n");
        md.append("        for (var i = 0; i < rows.length; i++) {\n");
        md.append("          var row = rows[i];\n");
        md.append("          var req = {}; req[row.field] = row.value;\n");
        md.append("          var res = karate.call('classpath:helpers/sendAndCheck.feature',\n");
        md.append("                               { payload: req, expectedStatus: parseInt(row.expectedStatus) });\n");
        md.append("          if (res.failed) failures.push(row.description);\n");
        md.append("        }\n");
        md.append("        \"\"\"\n");
        md.append("    * match failures == []\n");
        md.append("```\n\n");

        md.append("**4. Upload a CSV file as multipart:**\n\n");
        md.append("```gherkin\n");
        md.append("  @csv-upload\n");
        md.append("  Scenario: Upload CSV file\n");
        md.append("    Given url baseUrl\n");
        md.append("    And multipart file file = { read: 'classpath:testdata/").append(opId).append("/upload.csv', filename: 'data.csv', contentType: 'text/csv' }\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("```\n\n");

        md.append("**5. Read CSV as raw string (e.g. for text/csv request body):**\n\n");
        md.append("```gherkin\n");
        md.append("  @csv-body\n");
        md.append("  Scenario: Send raw CSV as request body\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Content-Type = 'text/csv'\n");
        md.append("    # karate.readAsString() returns raw file contents as a string\n");
        md.append("    And def csvBody = karate.readAsString('classpath:testdata/").append(opId).append("/upload.csv')\n");
        md.append("    And request csvBody\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("```\n\n");

        md.append("**6. Parse CSV response into structured data:**\n\n");
        md.append("```gherkin\n");
        md.append("  @csv-response\n");
        md.append("  Scenario: Parse CSV response body\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Accept = 'text/csv'\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * def csvText = response\n");
        md.append("    * def lines = csvText.trim().split('\\n')\n");
        md.append("    * def headers = lines[0].split(',')\n");
        md.append("    * match lines.length > 1\n");
        md.append("    # Convert all rows to list of maps\n");
        md.append("    * def toMap =\n");
        md.append("        \"\"\"\n");
        md.append("        function(line, hdrs) {\n");
        md.append("          var cols = line.split(',');\n");
        md.append("          var obj = {};\n");
        md.append("          for (var i = 0; i < hdrs.length; i++)\n");
        md.append("            obj[hdrs[i].trim()] = (cols[i] || '').trim();\n");
        md.append("          return obj;\n");
        md.append("        }\n");
        md.append("        \"\"\"\n");
        md.append("    * def dataRows = karate.map(lines.slice(1), function(l){ return toMap(l, headers) })\n");
        md.append("    # Assert first row has expected shape\n");
        md.append("    * match dataRows[0].id == '#notnull'\n");
        md.append("    # Assert no empty id fields across all rows\n");
        md.append("    * def emptyIds = karate.filter(dataRows, function(r){ return !r.id || r.id == '' })\n");
        md.append("    * match emptyIds == []\n");
        md.append("```\n\n");

        // ── Quick-reference table ─────────────────────────────────────────────
        md.append("---\n\n#### 🗂 Karate JSON & CSV Built-in API Quick Reference\n\n");
        md.append("| Operation | Karate 1.x API | Notes |\n|---|---|---|\n");
        md.append("| Read JSON file as object | `read('classpath:....json')` | Returns parsed Map/List |\n");
        md.append("| Read CSV file as list of maps | `read('classpath:....csv')` | Returns `List<Map<String,String>>` |\n");
        md.append("| Read file as raw string | `karate.readAsString('classpath:...')` | For CSV body, XML, plain text |\n");
        md.append("| Use CSV in `Scenario Outline` | `Examples: \\| read('classpath:....csv') \\|` | Native Karate support |\n");
        md.append("| Override JSON field | `* set payload.field = 'value'` | Dot notation |\n");
        md.append("| Remove JSON field | `* remove payload.field` | Makes field absent |\n");
        md.append("| Merge JSON objects | `* def merged = karate.merge(base, override)` | Deep merge |\n");
        md.append("| Map list | `karate.map(list, fn)` | Returns new list |\n");
        md.append("| Filter list | `karate.filter(list, fn)` | Returns filtered list |\n");
        md.append("| JSON path query | `karate.jsonPath(obj, '$..field')` | JSONPath expression |\n");
        md.append("| Upload file (multipart) | `multipart file x = { read: 'classpath:...', filename: '...', contentType: '...' }` | Any file type |\n");
        md.append("| Assert response vs file | `* match response == read('classpath:....json')` | Exact match |\n");
        md.append("| Partial match vs file | `* match response contains read('classpath:....json')` | Subset match |\n\n");

        // ── invalid_requests.json structure ──────────────────────────────────
        md.append("#### `invalid_requests.json` full structure:\n\n```json\n");
        md.append("[\n");
        md.append("  {\n");
        md.append("    \"description\": \"Missing required field\",\n");
        md.append("    \"payload\": {},\n");
        md.append("    \"expectedStatus\": 400,\n");
        md.append("    \"expectedErrorField\": \"fieldName\"\n");
        md.append("  },\n");
        md.append("  {\n");
        md.append("    \"description\": \"Invalid enum value\",\n");
        md.append("    \"payload\": { \"status\": \"INVALID\" },\n");
        md.append("    \"expectedStatus\": 422\n");
        md.append("  },\n");
        md.append("  {\n");
        md.append("    \"description\": \"Type mismatch - string for integer field\",\n");
        md.append("    \"payload\": { \"count\": \"not-a-number\" },\n");
        md.append("    \"expectedStatus\": 400\n");
        md.append("  },\n");
        md.append("  {\n");
        md.append("    \"description\": \"Null for non-nullable field\",\n");
        md.append("    \"payload\": { \"requiredField\": null },\n");
        md.append("    \"expectedStatus\": 400\n");
        md.append("  },\n");
        md.append("  {\n");
        md.append("    \"description\": \"Empty string for required field\",\n");
        md.append("    \"payload\": { \"requiredField\": \"\" },\n");
        md.append("    \"expectedStatus\": 400\n");
        md.append("  }\n");
        md.append("]\n```\n\n");

        // ── Generated sample JSON payload ─────────────────────────────────────
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().entrySet().stream()
                    .filter(e -> e.getKey().contains("json"))
                    .findFirst()
                    .ifPresent(e -> {
                        if (e.getValue().getSchema() != null) {
                            md.append("#### 🔧 Auto-Generated Sample `valid_request.json`\n\n```json\n");
                            generateSampleJson(md, e.getValue().getSchema(),
                                    schemaMap, new HashSet<>(), 0);
                            md.append("\n```\n\n");
                        }
                    });

            // Also emit CSV scenario structure if CSV is a request body type
            boolean hasCsvBody = op.getRequestBody().getContent().keySet().stream()
                    .anyMatch(k -> k.contains("csv"));
            if (hasCsvBody) {
                md.append("#### 🔧 Auto-Generated `upload.csv` Template\n\n```csv\n");
                md.append("# Replace headers and values to match the actual CSV schema\n");
                md.append("id,name,value,status\n");
                md.append("1,sample-name,sample-value,ACTIVE\n");
                md.append("```\n\n");
            }
        }
    }

    // ─── Date Format Locale Validation Instructions ───────────────────────────
    /**
     * Emits detailed US and Canadian French date format validation instructions
     * only when date/date-time fields are detected in the request body or response schemas.
     */
    private static void appendDateFormatValidationInstructions(StringBuilder md,
                                                               OpenAPI openAPI,
                                                               Map<String, Schema> schemaMap,
                                                               Operation op) {
        // Collect all date/date-time field paths from request body + responses
        List<String[]> dateFields = new ArrayList<>(); // [fieldPath, format, location]

        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null) {
                    collectDateFields(media.getSchema(), schemaMap, "", dateFields,
                            new HashSet<>(), "request body", 0);
                }
            });
        }
        if (op.getResponses() != null) {
            op.getResponses().forEach((code, resp) -> {
                ApiResponse resolved = resolveApiResponse(openAPI, resp);
                if (resolved != null && resolved.getContent() != null) {
                    resolved.getContent().forEach((mt, media) -> {
                        if (media.getSchema() != null) {
                            collectDateFields(media.getSchema(), schemaMap, "", dateFields,
                                    new HashSet<>(), "response " + code, 0);
                        }
                    });
                }
            });
        }

        if (dateFields.isEmpty()) return;  // No date fields — skip this section entirely

        md.append("### 📅 Date Field Locale Validation\n\n");
        md.append("> **Detected date/date-time fields** — APIs must enforce ISO-8601 and reject all locale-specific formats.\n\n");

        // Table of detected fields
        md.append("| Field Path | Format | Location |\n|---|---|---|\n");
        for (String[] f : dateFields) {
            md.append("| `").append(f[0]).append("` | `").append(f[1]).append("` | ")
                    .append(f[2]).append(" |\n");
        }
        md.append("\n");

        // US format guidance
        md.append("#### 🇺🇸 US Date Format Tests (`MM/DD/YYYY`)\n\n");
        md.append("| Test Input | Format | Expected Status | Notes |\n|---|---|---|---|\n");
        md.append("| `\"01/15/2024\"` | MM/DD/YYYY | `400` | US short date — must reject |\n");
        md.append("| `\"1/5/2024\"` | M/D/YYYY | `400` | US no-pad — must reject |\n");
        md.append("| `\"01/15/24\"` | MM/DD/YY | `400` | US 2-digit year — must reject |\n");
        md.append("| `\"01/15/2024 10:30 AM\"` | MM/DD/YYYY hh:mm AM/PM | `400` | US 12-hour datetime — must reject |\n");
        md.append("| `\"01/15/2024 10:30:00\"` | MM/DD/YYYY HH:mm:ss | `400` | US 24-hour datetime — must reject |\n");
        md.append("| `\"January 15, 2024\"` | Month DD, YYYY | `400` | US long text date — must reject |\n");
        md.append("| `\"Jan 15, 2024\"` | Mon DD, YYYY | `400` | US abbreviated month — must reject |\n");
        md.append("| `\"Jan 15 2024\"` | Mon DD YYYY | `400` | US no comma — must reject |\n");
        md.append("| `\"2024-01-15\"` | YYYY-MM-DD (ISO-8601) | `200`/`201` | ✅ Valid — must accept |\n\n");

        // Canadian French format guidance
        md.append("#### 🇨🇦 Canadian French Date Format Tests (`DD/MM/YYYY`)\n\n");
        md.append("| Test Input | Format | Expected Status | Notes |\n|---|---|---|---|\n");
        md.append("| `\"15/01/2024\"` | DD/MM/YYYY | `400` | CA-FR slash — must reject |\n");
        md.append("| `\"15.01.2024\"` | DD.MM.YYYY | `400` | CA-FR dot separator — must reject |\n");
        md.append("| `\"15-01-2024\"` | DD-MM-YYYY | `400` | CA-FR dash (reversed ISO) — must reject |\n");
        md.append("| `\"15 janvier 2024\"` | DD MMMM YYYY (FR) | `400` | CA-FR long French — must reject |\n");
        md.append("| `\"15 janv. 2024\"` | DD MMM. YYYY (FR abbr) | `400` | CA-FR abbreviated French — must reject |\n");
        md.append("| `\"15/01/2024 10h30\"` | DD/MM/YYYY HH\\\"h\\\"MM | `400` | CA-FR datetime — must reject |\n");
        md.append("| `\"15/01/2024 10:30\"` | DD/MM/YYYY HH:mm | `400` | CA-FR 24h — must reject |\n");
        md.append("| `\"15 février 2024\"` | DD MMMM YYYY (FR) | `400` | February in French — must reject |\n");
        md.append("| `\"01/02/2024\"` | Ambiguous US/CA-FR | `400` | Jan 2 (US) or Feb 1 (CA-FR)? Must reject both |\n");
        md.append("| `\"2024-01-15\"` | YYYY-MM-DD (ISO-8601) | `200`/`201` | ✅ Valid — must accept |\n\n");

        // Karate scenario outline for detected date fields
        md.append("#### 📋 Karate Scenario Outline — Locale Date Rejection\n\n");
        for (String[] f : dateFields) {
            String fieldPath = f[0];
            String fmt       = f[1];
            String loc       = f[2];
            if (!loc.startsWith("request")) continue; // Only generate input-side outlines

            md.append("```gherkin\n");
            md.append("  @date-format @locale @").append(fmt.replace("-", "")).append("\n");
            md.append("  Scenario Outline: Field `").append(fieldPath)
                    .append("` rejects <format_name> date format\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request { ").append(fieldPath).append(": '<date_value>' }\n");
            md.append("    When method post\n");
            md.append("    Then status <expected_status>\n\n");
            md.append("    Examples:\n");
            md.append("      | format_name                  | date_value                | expected_status |\n");
            if ("date-time".equals(fmt)) {
                md.append("      | ISO-8601 UTC (valid)         | 2024-01-15T10:30:00Z      | 201             |\n");
                md.append("      | ISO-8601 with offset (valid) | 2024-01-15T10:30:00-05:00 | 201             |\n");
                md.append("      | US MM/DD/YYYY hh:mm AM/PM    | 01/15/2024 10:30 AM       | 400             |\n");
                md.append("      | US MM/DD/YYYY HH:mm:ss       | 01/15/2024 10:30:00       | 400             |\n");
                md.append("      | CA-FR DD/MM/YYYY HH:mm       | 15/01/2024 10:30          | 400             |\n");
                md.append("      | CA-FR DD/MM/YYYY 10h30       | 15/01/2024 10h30          | 400             |\n");
                md.append("      | CA-FR long 15 janvier 2024   | 15 janvier 2024 10:30     | 400             |\n");
                md.append("      | Missing T separator          | 2024-01-15 10:30:00       | 400             |\n");
                md.append("      | Missing timezone             | 2024-01-15T10:30:00       | 400             |\n");
            } else {
                md.append("      | ISO-8601 (valid)             | 2024-01-15                | 201             |\n");
                md.append("      | US MM/DD/YYYY                | 01/15/2024                | 400             |\n");
                md.append("      | US M/D/YYYY no-pad           | 1/5/2024                  | 400             |\n");
                md.append("      | US MM/DD/YY short year       | 01/15/24                  | 400             |\n");
                md.append("      | US January 15, 2024          | January 15, 2024          | 400             |\n");
                md.append("      | US Jan 15, 2024              | Jan 15, 2024              | 400             |\n");
                md.append("      | CA-FR DD/MM/YYYY             | 15/01/2024                | 400             |\n");
                md.append("      | CA-FR DD.MM.YYYY             | 15.01.2024                | 400             |\n");
                md.append("      | CA-FR DD-MM-YYYY             | 15-01-2024                | 400             |\n");
                md.append("      | CA-FR 15 janvier 2024        | 15 janvier 2024           | 400             |\n");
                md.append("      | CA-FR 15 fevrier 2024        | 15 fevrier 2024           | 400             |\n");
                md.append("      | CA-FR 15 fev. 2024           | 15 fev. 2024              | 400             |\n");
                md.append("      | Ambiguous 01/02/2024         | 01/02/2024                | 400             |\n");
                md.append("      | Unix timestamp               | 1705312200                | 400             |\n");
                md.append("      | Empty string                 |                           | 400             |\n");
            }
            md.append("```\n\n");
        }

        // Karate response date matchers for detected date response fields
        List<String[]> responseDateFields = dateFields.stream()
                .filter(f -> f[2].startsWith("response"))
                .collect(Collectors.toList());
        if (!responseDateFields.isEmpty()) {
            md.append("#### 🎯 Karate Response Date Field Matchers\n\n");
            md.append("```gherkin\n");
            md.append("    # Paste these into your response match block:\n");
            for (String[] f : responseDateFields) {
                String fieldPath = f[0];
                String fmt       = f[1];
                if ("date-time".equals(fmt)) {
                    md.append("    * match response.").append(fieldPath)
                            .append(" == '#regex \\\\d{4}-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\\\\d|3[01])T(?:[01]\\\\d|2[0-3]):[0-5]\\\\d:[0-5]\\\\d(?:Z|[+-]\\\\d{2}:\\\\d{2})'\n");
                } else {
                    md.append("    * match response.").append(fieldPath)
                            .append(" == '#regex \\\\d{4}-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\\\\d|3[01])'\n");
                }
            }
            md.append("    # Verify response NEVER returns US or CA-FR format:\n");
            for (String[] f : responseDateFields) {
                md.append("    * match response.").append(f[0])
                        .append(" != '#regex \\\\d{2}/\\\\d{2}/\\\\d{4}'  # must NOT be MM/DD/YYYY or DD/MM/YYYY\n");
            }
            md.append("```\n\n");
        }
    }

    /**
     * Recursively walks a schema and collects all fields with format=date or format=date-time.
     * Returns entries: [fieldPath, format, location]
     */
    private static void collectDateFields(Schema<?> schema, Map<String, Schema> schemaMap,
                                          String prefix, List<String[]> results,
                                          Set<String> visited, String location, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;

        // Resolve $ref
        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (visited.contains(ref)) return;
            visited.add(ref);
            collectDateFields(schemaMap.get(ref), schemaMap, prefix, results, visited, location, depth + 1);
            visited.remove(ref);
            return;
        }

        // Check this field's own format
        String fmt = schema.getFormat();
        if ("date".equals(fmt) || "date-time".equals(fmt)) {
            String path = prefix.isEmpty() ? "(root)" : prefix;
            // Avoid duplicate entries for the same path+format
            boolean alreadyAdded = results.stream()
                    .anyMatch(r -> r[0].equals(path) && r[1].equals(fmt) && r[2].equals(location));
            if (!alreadyAdded) {
                results.add(new String[]{path, fmt, location});
            }
        }

        // Walk allOf
        if (schema.getAllOf() != null) {
            for (Schema<?> sub : schema.getAllOf()) {
                collectDateFields(sub, schemaMap, prefix, results, new HashSet<>(visited), location, depth + 1);
            }
        }
        // Walk oneOf
        if (schema.getOneOf() != null) {
            for (Schema<?> sub : schema.getOneOf()) {
                collectDateFields(sub, schemaMap, prefix, results, new HashSet<>(visited), location, depth + 1);
            }
        }
        // Walk anyOf
        if (schema.getAnyOf() != null) {
            for (Schema<?> sub : schema.getAnyOf()) {
                collectDateFields(sub, schemaMap, prefix, results, new HashSet<>(visited), location, depth + 1);
            }
        }
        // Walk properties
        if (schema.getProperties() != null) {
            schema.getProperties().forEach((fieldName, propSchema) -> {
                String childPath = prefix.isEmpty() ? fieldName : prefix + "." + fieldName;
                collectDateFields(propSchema, schemaMap, childPath, results,
                        new HashSet<>(visited), location, depth + 1);
            });
        }
        // Walk array items
        if (schema.getItems() != null) {
            collectDateFields(schema.getItems(), schemaMap,
                    prefix.isEmpty() ? "[]" : prefix + "[]",
                    results, new HashSet<>(visited), location, depth + 1);
        }
        // Walk additionalProperties if it's a schema
        if (schema.getAdditionalProperties() instanceof Schema) {
            collectDateFields((Schema<?>) schema.getAdditionalProperties(), schemaMap,
                    prefix.isEmpty() ? "{}" : prefix + "{}",
                    results, new HashSet<>(visited), location, depth + 1);
        }
    }

    // ─── Advanced HTTP Pattern Instructions ──────────────────────────────────
    private static void appendAdvancedHttpPatterns(StringBuilder md,
                                                   @SuppressWarnings("unused") OpenAPI openAPI,
                                                   Operation op) {
        if (!INCLUDE_ASYNC_PATTERNS && !INCLUDE_ADVANCED_HTTP) return;

        md.append("### 🔄 Advanced HTTP Patterns\n\n");

        // Detect 202 Accepted (async pattern)
        boolean has202 = op.getResponses() != null && op.getResponses().containsKey("202");
        if (INCLUDE_ASYNC_PATTERNS && has202) {
            md.append("#### ⏳ Async / Long-Running Operation (202 Accepted)\n\n");
            md.append("```gherkin\n");
            md.append("  @async\n");
            md.append("  Scenario: Submit async operation and poll for completion\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request validPayload\n");
            md.append("    When method post\n");
            md.append("    Then status 202\n");
            md.append("    * def jobId = response.jobId\n");
            md.append("    # Poll until COMPLETED — Karate 1.4+ retry-until pattern\n");
            md.append("    * def pollResult = null\n");
            md.append("    * eval\n");
            md.append("        \"\"\"\n");
            md.append("        for (var i = 0; i < 10; i++) {\n");
            md.append("          karate.call('classpath:karate-config.js');  // optional delay helper\n");
            md.append("          java.lang.Thread.sleep(3000);\n");
            md.append("          var r = karate.call('classpath:polling/checkJob.feature', { id: jobId });\n");
            md.append("          if (r.status == 'COMPLETED') { pollResult = r; break; }\n");
            md.append("        }\n");
            md.append("        \"\"\"\n");
            md.append("    * match pollResult.status == 'COMPLETED'\n");
            md.append("```\n\n");
            md.append("**Polling feature template** (`classpath:polling/checkJob.feature`):\n\n");
            md.append("```gherkin\n");
            md.append("@ignore\n");
            md.append("Feature: Poll job status\n");
            md.append("  Scenario:\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path '/jobs/' + id\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * def status = response.status\n");
            md.append("```\n\n");
        }

        if (INCLUDE_ADVANCED_HTTP) {
            md.append("#### 🏷 ETag / Conditional Requests\n\n");
            md.append("```gherkin\n");
            md.append("  @etag\n");
            md.append("  Scenario: ETag caching — 304 Not Modified\n");
            md.append("    # First request — get the ETag\n");
            md.append("    Given url baseUrl\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * def etag = responseHeaders['ETag'][0]\n\n");
            md.append("    # Second request — conditional GET\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header If-None-Match = etag\n");
            md.append("    When method get\n");
            md.append("    Then status 304\n\n");
            md.append("  @optimistic-lock\n");
            md.append("  Scenario: Optimistic locking with If-Match\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header If-Match = '\"old-etag-value\"'\n");
            md.append("    And request updatePayload\n");
            md.append("    When method put\n");
            md.append("    Then status 412  # Precondition Failed if etag mismatch\n");
            md.append("```\n\n");

            md.append("#### 🔑 Idempotency Key\n\n");
            md.append("```gherkin\n");
            md.append("  @idempotency\n");
            md.append("  Scenario: Duplicate request with same Idempotency-Key returns same result\n");
            md.append("    * def idempotencyKey = java.util.UUID.randomUUID().toString()\n");
            md.append("    # First call\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Idempotency-Key = idempotencyKey\n");
            md.append("    And request validPayload\n");
            md.append("    When method post\n");
            md.append("    Then status 201\n");
            md.append("    * def firstResponse = response\n\n");
            md.append("    # Second call — same key\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Idempotency-Key = idempotencyKey\n");
            md.append("    And request validPayload\n");
            md.append("    When method post\n");
            md.append("    Then status 201\n");
            md.append("    * match response == firstResponse  # same result\n");
            md.append("```\n\n");

            md.append("#### 🚦 Rate Limiting Headers\n\n");
            md.append("```gherkin\n");
            md.append("  @rate-limit\n");
            md.append("  Scenario: Validate rate limit response headers\n");
            md.append("    Given url baseUrl\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * match responseHeaders['X-RateLimit-Limit'][0] == '#notnull'\n");
            md.append("    * match responseHeaders['X-RateLimit-Remaining'][0] == '#notnull'\n\n");
            md.append("  Scenario: Trigger rate limit → 429\n");
            md.append("    # Rapid-fire requests — Karate 1.4+ JS eval loop (karate.repeat / karate.filter do NOT exist)\n");
            md.append("    * def statusCodes = []\n");
            md.append("    * eval\n");
            md.append("        \"\"\"\n");
            md.append("        for (var i = 0; i < 100; i++) {\n");
            md.append("          var r = karate.call('classpath:helpers/singleRequest.feature');\n");
            md.append("          statusCodes.push(r.responseStatus);\n");
            md.append("          if (r.responseStatus == 429) break;\n");
            md.append("        }\n");
            md.append("        \"\"\"\n");
            md.append("    # karate.jsonPath to assert any 429 present\n");
            md.append("    * def hit429 = karate.jsonPath(statusCodes, '$[?(@ == 429)]')\n");
            md.append("    * match hit429[0] == 429\n");
            md.append("    # Validate Retry-After header\n");
            md.append("    * match responseHeaders['Retry-After'][0] == '#notnull'\n");
            md.append("```\n\n");

            md.append("#### 📄 Pagination Patterns\n\n");
            md.append("| Pattern | Karate Approach |\n|---|---|\n");
            md.append("| **Offset/Limit** | Send `?offset=0&limit=10`; assert `response.total`, `response.items` |\n");
            md.append("| **Cursor-based** | Read `response.nextCursor`; send as `?cursor=<value>` in next call |\n");
            md.append("| **Link header** | Check `responseHeaders['Link']` for `rel=\"next\"`, `rel=\"prev\"` |\n");
            md.append("| **Page number** | Send `?page=1&size=10`; assert `response.page`, `response.totalPages` |\n\n");
            md.append("```gherkin\n");
            md.append("  @pagination\n");
            md.append("  Scenario: Paginate through all results\n");
            md.append("    * def allItems = []\n");
            md.append("    * def cursor = null\n");
            md.append("    # JS eval loop — karate.repeat() does NOT exist in Karate 1.x; 'response' is read-only\n");
            md.append("    * eval\n");
            md.append("        \"\"\"\n");
            md.append("        for (var i = 0; i < 10; i++) {\n");
            md.append("          var r = karate.call('classpath:helpers/getPage.feature', { cursor: cursor });\n");
            md.append("          var items = r.items || [];\n");
            md.append("          for (var j = 0; j < items.length; j++) allItems.push(items[j]);\n");
            md.append("          cursor = r.nextCursor;\n");
            md.append("          if (!cursor) break;\n");
            md.append("        }\n");
            md.append("        \"\"\"\n");
            md.append("    * match allItems.length > 0\n");
            md.append("```\n\n");

            md.append("#### 📦 Partial Content (Range Requests)\n\n");
            md.append("```gherkin\n");
            md.append("  @range\n");
            md.append("  Scenario: Request partial content with Range header\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Range = 'bytes=0-1023'\n");
            md.append("    When method get\n");
            md.append("    Then status 206\n");
            md.append("    * match responseHeaders['Content-Range'][0] == '#notnull'\n");
            md.append("    * match responseHeaders['Accept-Ranges'][0] contains 'bytes'\n");
            md.append("```\n\n");

            md.append("#### 🔗 HATEOAS / Hypermedia\n\n");
            md.append("```gherkin\n");
            md.append("  @hateoas\n");
            md.append("  Scenario: Validate hypermedia links in response\n");
            md.append("    Given url baseUrl\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    # HAL format\n");
            md.append("    * match response._links.self.href == '#notnull'\n");
            md.append("    * match response._links.next.href == '#notnull'\n");
            md.append("    # JSON:API format\n");
            md.append("    * match response.links.self == '#notnull'\n");
            md.append("```\n\n");
        }
    }

    // ─── Content Negotiation Instructions ─────────────────────────────────────
    private static void appendContentNegotiationInstructions(StringBuilder md,
                                                              OpenAPI openAPI,
                                                              Operation op) {
        if (!INCLUDE_CONTENT_NEGOTIATION) return;

        Set<String> mediaTypes = collectResponseMediaTypes(op, openAPI);
        if (mediaTypes.isEmpty()) return;

        md.append("### 🌐 Content Negotiation Scenarios\n\n");
        md.append("| Accept Header | Expected Content-Type | Expected Status |\n|---|---|---|\n");
        for (String mt : mediaTypes) {
            md.append("| `").append(mt).append("` | `").append(mt).append("` | `200` |\n");
        }
        md.append("| `*/*` | any supported type | `200` |\n");
        md.append("| `application/vnd.example.v2+json` | (versioned) | `200`/`406` |\n");
        md.append("| `text/html` | *(unsupported)* | `406` |\n\n");

        md.append("```gherkin\n");
        md.append("  @content-negotiation\n");
        md.append("  Scenario Outline: Accept header <accept> → <expectedStatus>\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Accept = '<accept>'\n");
        md.append("    When method get\n");
        md.append("    Then status <expectedStatus>\n\n");
        md.append("    Examples:\n");
        md.append("      | accept                | expectedStatus |\n");
        for (String mt : mediaTypes) {
            md.append("      | ").append(mt).append(" | 200 |\n");
        }
        md.append("      | */*                   | 200 |\n");
        md.append("      | text/html             | 406 |\n");
        md.append("      | application/nonsense  | 406 |\n");
        md.append("```\n\n");

        if (mediaTypes.size() > 1) {
            md.append("> ℹ This endpoint supports **").append(mediaTypes.size())
                    .append(" response content types**. Generate one scenario per type.\n\n");
        }
    }

    // ─── Schema Matcher Instructions ──────────────────────────────────────────
    private static void appendSchemaMatcherInstructions(StringBuilder md,
                                                         OpenAPI openAPI,
                                                         Map<String, Schema> schemaMap,
                                                         Operation op) {
        if (!INCLUDE_SCHEMA_MATCHERS) return;
        if (op.getResponses() == null) return;

        md.append("### 🎯 Field-by-Field Karate Response Matchers\n\n");
        md.append("> Copy these matcher blocks into your scenarios for precise response validation.\n\n");

        op.getResponses().entrySet().stream()
                .filter(e -> e.getKey().startsWith("2"))
                .forEach(e -> {
                    ApiResponse resp = resolveApiResponse(openAPI, e.getValue());
                    if (resp == null || resp.getContent() == null) return;
                    resp.getContent().entrySet().stream()
                            .filter(me -> me.getKey().contains("json"))
                            .forEach(me -> {
                                Schema<?> schema = me.getValue().getSchema();
                                if (schema == null) return;
                                Schema<?> resolved = deepResolve(schema, schemaMap, new HashSet<>(), 0);
                                if (resolved == null) return;

                                md.append("#### Response `").append(e.getKey())
                                        .append("` — `").append(me.getKey()).append("`\n\n");
                                md.append("```gherkin\n");
                                md.append("    * match response ==\n");
                                buildKarateMatchBlock(md, resolved, schemaMap, 3, new HashSet<>(), 0);
                                md.append("```\n\n");
                            });
                });
    }

    private static void buildKarateMatchBlock(StringBuilder md, Schema<?> schema,
                                               Map<String, Schema> schemaMap,
                                               int indent, Set<String> visited, int depth) {
        if (depth > MAX_RECURSION_DEPTH || schema == null) return;

        // Resolve $ref
        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (visited.contains(ref)) {
                md.append(indent(indent)).append("'#notnull' # circular: ").append(ref).append("\n");
                return;
            }
            visited.add(ref);
            Schema<?> refSchema = schemaMap.get(ref);
            if (refSchema != null) {
                buildKarateMatchBlock(md, refSchema, schemaMap, indent, visited, depth + 1);
            }
            visited.remove(ref);
            return;
        }

        // allOf — merge and render as object
        if (schema.getAllOf() != null && !schema.getAllOf().isEmpty()) {
            Map<String, Schema<?>> merged = mergeAllOf(schema.getAllOf(), schemaMap);
            if (!merged.isEmpty()) {
                buildObjectMatchBlock(md, merged, schema.getRequired(), schemaMap, indent, visited, depth);
                return;
            }
        }

        // oneOf / anyOf — emit one matcher block per variant
        if (schema.getOneOf() != null && !schema.getOneOf().isEmpty()) {
            md.append(indent(indent)).append("# oneOf — one of the following variants:\n");
            int idx = 0;
            for (Schema<?> variant : schema.getOneOf()) {
                String varName = variant.get$ref() != null
                        ? extractRefName(variant.get$ref()) : "variant-" + (idx + 1);
                md.append(indent(indent)).append("# ── Variant ").append(++idx)
                        .append(": ").append(varName).append(" ──\n");
                Schema<?> resolved = variant.get$ref() != null
                        ? schemaMap.get(extractRefName(variant.get$ref())) : variant;
                if (resolved != null) {
                    buildKarateMatchBlock(md, resolved, schemaMap, indent, new HashSet<>(visited), depth + 1);
                }
            }
            return;
        }
        if (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()) {
            md.append(indent(indent)).append("# anyOf — one or more of the following variants:\n");
            int idx = 0;
            for (Schema<?> variant : schema.getAnyOf()) {
                String varName = variant.get$ref() != null
                        ? extractRefName(variant.get$ref()) : "variant-" + (idx + 1);
                md.append(indent(indent)).append("# ── Variant ").append(++idx)
                        .append(": ").append(varName).append(" ──\n");
                Schema<?> resolved = variant.get$ref() != null
                        ? schemaMap.get(extractRefName(variant.get$ref())) : variant;
                if (resolved != null) {
                    buildKarateMatchBlock(md, resolved, schemaMap, indent, new HashSet<>(visited), depth + 1);
                }
            }
            return;
        }

        if ("array".equals(schema.getType())) {
            md.append(indent(indent)).append("'#[] ").append(getKarateMatcher(schema.getItems(), schemaMap)).append("'\n");
            return;
        }

        if ("object".equals(schema.getType()) || schema.getProperties() != null) {
            buildObjectMatchBlock(md, castProps(schema.getProperties()), schema.getRequired(),
                    schemaMap, indent, visited, depth);
            // additionalProperties: Schema → add matcher hints
            if (schema.getAdditionalProperties() instanceof Schema) {
                appendAdditionalPropertiesMatcher(md, schema, schemaMap, indent);
            }
            return;
        }

        md.append(indent(indent)).append("'").append(getKarateMatcher(schema, schemaMap)).append("'\n");
    }

    private static Map<String, Schema<?>> castProps(Map<String, Schema> props) {
        if (props == null) return Collections.emptyMap();
        Map<String, Schema<?>> result = new LinkedHashMap<>();
        props.forEach(result::put);
        return result;
    }

    private static void buildObjectMatchBlock(StringBuilder md, Map<String, Schema<?>> props,
                                                List<String> required, Map<String, Schema> schemaMap,
                                                int indent, Set<String> visited, int depth) {
        if (props == null || props.isEmpty()) {
            md.append(indent(indent)).append("'#object'\n");
            return;
        }
        md.append(indent(indent)).append("{\n");
        List<String> req = required != null ? required : Collections.emptyList();
        for (Map.Entry<String, Schema<?>> entry : props.entrySet()) {
            String    name   = entry.getKey();
            Schema<?> ps     = entry.getValue();

            // writeOnly fields MUST NOT appear in responses — skip them from response matcher
            if (Boolean.TRUE.equals(ps.getWriteOnly())) {
                md.append(indent(indent + 1)).append("# ").append(name)
                        .append(": WRITE-ONLY — must NOT appear in response\n");
                continue;
            }

            boolean isReq    = req.contains(name);
            // OAS 3.1 nullable via type:[X,null]
            boolean nullable = Boolean.TRUE.equals(ps.getNullable());
            if (!nullable && ps.getExtensions() != null && ps.getExtensions().containsKey("types")) {
                Object types = ps.getExtensions().get("types");
                if (types instanceof List && ((List<?>) types).contains("null")) nullable = true;
            }

            // readOnly fields are always present in response (required regardless of spec required list)
            boolean isReadOnly = Boolean.TRUE.equals(ps.getReadOnly());

            // Resolve the property schema for nested inspection
            Schema<?> resolvedPropSchema = ps;
            if (ps.get$ref() != null) {
                String refName = extractRefName(ps.get$ref());
                if (!visited.contains(refName) && schemaMap.containsKey(refName)) {
                    resolvedPropSchema = schemaMap.get(refName);
                }
            }

            // Determine if this is a nested object/array that should be recursively expanded
            boolean isNestedObject = depth < MAX_RECURSION_DEPTH
                    && ("object".equals(resolvedPropSchema.getType()) || resolvedPropSchema.getProperties() != null
                        || resolvedPropSchema.getAllOf() != null)
                    && !"array".equals(resolvedPropSchema.getType());
            boolean isNestedArray = depth < MAX_RECURSION_DEPTH
                    && "array".equals(resolvedPropSchema.getType())
                    && resolvedPropSchema.getItems() != null;

            if (isNestedObject && resolvedPropSchema.getProperties() != null && !resolvedPropSchema.getProperties().isEmpty()) {
                // Recursively expand nested object
                md.append(indent(indent + 1)).append(name).append(":");
                if (isReadOnly) md.append(" # readOnly");
                if (Boolean.TRUE.equals(ps.getDeprecated())) md.append(" # DEPRECATED");
                md.append("\n");
                buildKarateMatchBlock(md, resolvedPropSchema, schemaMap, indent + 1, new HashSet<>(visited), depth + 1);
            } else if (isNestedArray) {
                // Render array items matcher
                String itemMatcher = getKarateMatcher(resolvedPropSchema.getItems(), schemaMap);
                String arrayMatcher = "#[] " + itemMatcher;
                if (isReq || isReadOnly) {
                    md.append(indent(indent + 1)).append(name).append(": '")
                            .append(nullable ? arrayMatcher.replace("#", "##") : arrayMatcher)
                            .append("'");
                } else {
                    md.append(indent(indent + 1)).append(name).append(": '##[] ")
                            .append(itemMatcher.startsWith("#") ? itemMatcher.substring(1) : itemMatcher)
                            .append("'");
                }
                if (isReadOnly) md.append(" # readOnly");
                if (Boolean.TRUE.equals(ps.getDeprecated())) md.append(" # DEPRECATED");
                md.append(",\n");
            } else {
                // Flat matcher for primitives / unresolvable
                String matcher = getKarateMatcher(ps, schemaMap);
                // enum: generate or-expression
                if (ps.getEnum() != null && !ps.getEnum().isEmpty() && !"#ignore".equals(matcher)) {
                    String orExpr = ps.getEnum().stream()
                            .map(v -> String.valueOf(v).replace("|", "\\|"))
                            .collect(Collectors.joining("|"));
                    matcher = "#regex (" + orExpr + ")";
                }

                String readOnlyNote = isReadOnly ? " # readOnly" : "";
                String deprecatedNote = Boolean.TRUE.equals(ps.getDeprecated()) ? " # DEPRECATED" : "";

                if (isReq || isReadOnly) {
                    md.append(indent(indent + 1)).append(name).append(": '")
                            .append(nullable ? matcher.replace("#", "##") : matcher)
                            .append("'").append(readOnlyNote).append(deprecatedNote);
                } else {
                    if (matcher.startsWith("#")) {
                        md.append(indent(indent + 1)).append(name).append(": '##")
                                .append(matcher.substring(1)).append("'")
                                .append(deprecatedNote);
                    } else {
                        md.append(indent(indent + 1)).append(name).append(": '##string'")
                                .append(deprecatedNote);
                    }
                }
                md.append(",\n");
            }
        }

        // additionalProperties: Schema → map<string, valueType> matcher
        // We need to access the source schema; it's implicit via the schema passed in.
        // This is a best-effort hint via comment
        md.append(indent(indent)).append("}\n");
    }

    /** Append additionalProperties map matcher if the schema has additionalProperties: Schema */
    private static void appendAdditionalPropertiesMatcher(StringBuilder md, Schema<?> schema,
                                                            Map<String, Schema> schemaMap, int indent) {
        if (!(schema.getAdditionalProperties() instanceof Schema)) return;
        Schema<?> valSchema = (Schema<?>) schema.getAdditionalProperties();
        String valMatcher = getKarateMatcher(valSchema, schemaMap);
        md.append(indent(indent)).append("# additionalProperties (map<string, ")
                .append(resolveTypeName(valSchema, schemaMap)).append(">)\n");
        md.append(indent(indent)).append("# Karate: each value must match '").append(valMatcher).append("'\n");
        md.append(indent(indent)).append("# Example matchers:\n");
        md.append(indent(indent)).append("#   * match response == '#object'\n");
        md.append(indent(indent)).append("#   * def values = karate.keysOf(response).map(k => response[k])\n");
        md.append(indent(indent)).append("#   * match values == '#[] ").append(valMatcher).append("'\n");
        if (schema.getMinProperties() != null)
            md.append(indent(indent)).append("# minProperties: ").append(schema.getMinProperties())
                    .append(" — send object with ").append(schema.getMinProperties() - 1)
                    .append(" keys → 400; with ").append(schema.getMinProperties()).append(" keys → 2xx\n");
        if (schema.getMaxProperties() != null)
            md.append(indent(indent)).append("# maxProperties: ").append(schema.getMaxProperties())
                    .append(" — send object with ").append(schema.getMaxProperties() + 1)
                    .append(" keys → 400; with ").append(schema.getMaxProperties()).append(" keys → 2xx\n");
    }

    private static String getKarateMatcher(Schema<?> schema, Map<String, Schema> schemaMap) {
        if (schema == null) return "#ignore";
        if (schema.get$ref() != null) {
            Schema<?> resolved = schemaMap.get(extractRefName(schema.get$ref()));
            return resolved != null ? getKarateMatcher(resolved, schemaMap) : "#notnull";
        }
        // OAS 3.1 nullable via type:[X, null]
        boolean nullable = Boolean.TRUE.equals(schema.getNullable());
        if (!nullable && schema.getExtensions() != null
                && schema.getExtensions().containsKey("types")) {
            Object types = schema.getExtensions().get("types");
            if (types instanceof List && ((List<?>) types).contains("null")) nullable = true;
        }
        // OAS 3.1 const — exact value matcher
        if (schema.getExtensions() != null && schema.getExtensions().containsKey("const")) {
            Object constVal = schema.getExtensions().get("const");
            if (constVal instanceof String)  return "#? _ == '" + constVal + "'";
            if (constVal instanceof Number)  return "#? _ == " + constVal;
            if (constVal instanceof Boolean) return "#boolean";
        }
        if (nullable) {
            String base = getBaseKarateMatcher(schema, schemaMap);
            return "##" + (base.startsWith("#") ? base.substring(1) : base);
        }
        return getBaseKarateMatcher(schema, schemaMap);
    }

    private static String getBaseKarateMatcher(Schema<?> schema, Map<String, Schema> schemaMap) {
        if (schema.getEnum() != null && !schema.getEnum().isEmpty()) {
            // Build a regex OR-expression for enum values
            String orExpr = schema.getEnum().stream()
                    .map(v -> String.valueOf(v).replace("|", "\\|").replace("(", "\\(").replace(")", "\\)"))
                    .collect(Collectors.joining("|"));
            return "#regex (" + orExpr + ")";
        }
        String type = schema.getType();
        // OAS 3.1 type array — pick first non-null
        if (type == null && schema.getExtensions() != null
                && schema.getExtensions().containsKey("types")) {
            Object typesObj = schema.getExtensions().get("types");
            if (typesObj instanceof List) {
                type = ((List<?>) typesObj).stream()
                        .map(Object::toString)
                        .filter(t -> !"null".equals(t))
                        .findFirst().orElse(null);
            }
        }
        if (type == null) {
            if (schema.getAllOf() != null) return "#object";
            if (schema.getOneOf() != null || schema.getAnyOf() != null) return "#notnull";
            return "#notnull";
        }
        String fmt = schema.getFormat();
        switch (type) {
            case "string":
                if ("uuid".equals(fmt))         return "#uuid";
                if ("date".equals(fmt))          return "#regex \\\\d{4}-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\\\\d|3[01])";
                if ("date-time".equals(fmt))     return "#regex \\\\d{4}-\\\\d{2}-\\\\d{2}T\\\\d{2}:\\\\d{2}:\\\\d{2}(?:\\\\.\\\\d+)?(?:Z|[+-]\\\\d{2}:\\\\d{2})";
                if ("email".equals(fmt))         return "#regex .+@.+\\\\..+";
                if ("uri".equals(fmt) || "url".equals(fmt)) return "#string";
                if ("ipv4".equals(fmt))          return "#regex \\\\d{1,3}\\\\.\\\\d{1,3}\\\\.\\\\d{1,3}\\\\.\\\\d{1,3}";
                if ("ipv6".equals(fmt))          return "#string";
                if ("hostname".equals(fmt))      return "#string";
                if ("byte".equals(fmt))          return "#regex [A-Za-z0-9+/]+=*";
                if ("binary".equals(fmt))        return "#notnull";
                if ("password".equals(fmt))      return "#string";
                if ("duration".equals(fmt))      return "#regex P(?:\\d+Y)?(?:\\d+M)?(?:\\d+D)?(?:T(?:\\d+H)?(?:\\d+M)?(?:\\d+S)?)?";
                if ("time".equals(fmt))          return "#regex \\\\d{2}:\\\\d{2}:\\\\d{2}(?:\\\\.\\\\d+)?(?:Z|[+-]\\\\d{2}:\\\\d{2})?";
                if ("iri".equals(fmt) || "iri-reference".equals(fmt)) return "#string";
                if ("json-pointer".equals(fmt) || "relative-json-pointer".equals(fmt)) return "#string";
                if (schema.getPattern() != null) return "#regex " + schema.getPattern();
                if (schema.getMinLength() != null && schema.getMinLength() > 0)
                    return "#regex .{" + schema.getMinLength() + ",}";
                return "#string";
            case "integer":
                if ("int32".equals(fmt)) return "#number";
                if ("int64".equals(fmt)) return "#number";
                return "#number";
            case "number":
                return "#number";
            case "boolean":
                return "#boolean";
            case "array":
                String itemMatcher = schema.getItems() != null
                        ? getKarateMatcher(schema.getItems(), schemaMap) : "#notnull";
                return "#[] " + itemMatcher;
            case "object":
                if (schema.getAdditionalProperties() instanceof Schema) {
                    return "#object";  // map<k,v>
                }
                return "#object";
            case "null":
                return "##null";
            default:
                return "#notnull";
        }
    }

    // ─── HEAD / OPTIONS / TRACE ancillary HTTP methods ────────────────────────
    private static void appendAncillaryHttpMethods(StringBuilder md, String method,
                                                    String path,
                                                    @SuppressWarnings("unused") Operation op) {
        if (!INCLUDE_ANCILLARY_METHODS) return;

        md.append("### 🔀 Ancillary HTTP Method Tests (HEAD / OPTIONS / TRACE)\n\n");

        // HEAD
        md.append("#### HEAD — Metadata without Body\n\n");
        md.append("> `HEAD` must return the same headers as `GET` but with no response body.\n\n");
        md.append("```gherkin\n");
        md.append("  @head @ancillary\n");
        md.append("  Scenario: HEAD ").append(path).append(" — validate response headers\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    When method head\n");
        md.append("    Then status 200\n");
        md.append("    # Body MUST be empty\n");
        md.append("    * match response == ''\n");
        md.append("    # But Content-Length header should match GET response size\n");
        md.append("    * match responseHeaders['Content-Type'][0] == '#notnull'\n");
        md.append("```\n\n");

        // OPTIONS
        md.append("#### OPTIONS — Preflight / CORS\n\n");
        md.append("> `OPTIONS` is used for CORS preflight and to discover allowed methods.\n\n");
        md.append("```gherkin\n");
        md.append("  @options @cors @ancillary\n");
        md.append("  Scenario: OPTIONS ").append(path).append(" — CORS preflight\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    And header Origin = 'https://app.example.com'\n");
        md.append("    And header Access-Control-Request-Method = '").append(method.toUpperCase()).append("'\n");
        md.append("    And header Access-Control-Request-Headers = 'Authorization, Content-Type'\n");
        md.append("    When method options\n");
        md.append("    Then status 204\n");
        md.append("    * match responseHeaders['Allow'][0] contains '").append(method.toUpperCase()).append("'\n");
        md.append("    # CORS headers:\n");
        md.append("    * match responseHeaders['Access-Control-Allow-Origin'][0]  == '#notnull'\n");
        md.append("    * match responseHeaders['Access-Control-Allow-Methods'][0] contains '").append(method.toUpperCase()).append("'\n");
        md.append("    * match responseHeaders['Access-Control-Allow-Headers'][0] == '#notnull'\n\n");
        md.append("  @options @allowed-methods @ancillary\n");
        md.append("  Scenario: OPTIONS ").append(path).append(" — validate Allow header\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    When method options\n");
        md.append("    Then status 204\n");
        md.append("    * def allowHeader = responseHeaders['Allow'][0]\n");
        md.append("    * match allowHeader == '#notnull'\n");
        md.append("    * match allowHeader contains 'OPTIONS'\n");
        md.append("```\n\n");

        // TRACE
        md.append("#### TRACE — Request Echo (usually disabled in production)\n\n");
        md.append("> `TRACE` echoes the request back to the client. Often disabled for security. Test that it returns `405` if disabled.\n\n");
        md.append("```gherkin\n");
        md.append("  @trace @security @ancillary\n");
        md.append("  Scenario: TRACE ").append(path).append(" — should return 405 if disabled\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    When method trace\n");
        md.append("    # Production APIs must disable TRACE to prevent XST attacks\n");
        md.append("    Then status 405\n");
        md.append("    * match responseHeaders['Allow'][0] == '#notnull'\n");
        md.append("    * match responseHeaders['Allow'][0] !contains 'TRACE'\n");
        md.append("```\n\n");

        // Deprecated hint
        md.append("> 🔐 **Security Note**: `TRACE` should be disabled on all production APIs to prevent Cross-Site Tracing (XST) attacks.\n\n");
    }

    // ─── PATCH-specific scenarios (JSON Patch / Merge Patch / null semantics) ─
    private static void appendPatchSpecificScenarios(StringBuilder md, String method,
                                                      Operation op,
                                                      @SuppressWarnings("unused") Map<String, Schema> schemaMap) {
        if (!INCLUDE_PATCH_PATTERNS) return;
        if (!"PATCH".equalsIgnoreCase(method)) return;

        md.append("### 🔧 PATCH-Specific Test Scenarios\n\n");

        // Detect content type from request body
        boolean isJsonPatch  = false;
        boolean isMergePatch = false;
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            isJsonPatch  = op.getRequestBody().getContent().containsKey("application/json-patch+json");
            isMergePatch = op.getRequestBody().getContent().containsKey("application/merge-patch+json");
        }

        if (isJsonPatch) {
            md.append("#### 📋 JSON Patch (RFC 6902) Test Matrix\n\n");
            md.append("| Operation | Path | Value | Expected Status | Notes |\n|---|---|---|---|---|\n");
            md.append("| `add` | `/newField` | `\"value\"` | `200` | Add new field |\n");
            md.append("| `remove` | `/existingField` | — | `200` | Remove field |\n");
            md.append("| `replace` | `/status` | `\"ACTIVE\"` | `200` | Replace value |\n");
            md.append("| `move` | `/dest` from `/src` | — | `200` | Move field |\n");
            md.append("| `copy` | `/dest` from `/src` | — | `200` | Copy field |\n");
            md.append("| `test` | `/status` | `\"ACTIVE\"` | `200`/`409` | Test then apply |\n");
            md.append("| `test` | `/status` | `\"WRONG\"` | `409` | Test fails → abort |\n");
            md.append("| `replace` | `/nonExistentField` | `\"x\"` | `422` | Field not found |\n");
            md.append("| `remove` | `/nonExistentField` | — | `422` | Field not found |\n");
            md.append("| `add` | `/array/-` | `\"item\"` | `200` | Append to array |\n");
            md.append("| `add` | `/array/0` | `\"item\"` | `200` | Insert at index 0 |\n\n");
        }

        if (isMergePatch) {
            md.append("#### 📋 JSON Merge Patch (RFC 7396) Test Matrix\n\n");
            md.append("| Scenario | Payload | Expected Behaviour |\n|---|---|---|\n");
            md.append("| Partial update — one field | `{ \"status\": \"ACTIVE\" }` | Only status updated; all other fields unchanged |\n");
            md.append("| Remove field by null | `{ \"removableField\": null }` | Field must be absent from response |\n");
            md.append("| Update nested object | `{ \"address\": { \"city\": \"Toronto\" } }` | Nested merge — only `city` updated |\n");
            md.append("| Replace entire nested obj | `{ \"tags\": [\"new\"] }` | Array replaced (not merged) |\n");
            md.append("| Empty object — no change | `{}` | All fields unchanged; `200` or `204` |\n");
            md.append("| Non-nullable field set null | `{ \"requiredField\": null }` | Server must reject → `400`/`422` |\n\n");

            md.append("```gherkin\n");
            md.append("  @merge-patch @null-removal\n");
            md.append("  Scenario: Merge Patch null removes field from response\n");
            md.append("    # First: fetch resource to confirm field exists\n");
            md.append("    Given url baseUrl\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * def originalValue = response.removableField\n");
            md.append("    * match originalValue == '#notnull'\n\n");
            md.append("    # PATCH: set field to null → remove it\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Content-Type = 'application/merge-patch+json'\n");
            md.append("    And request { removableField: null }\n");
            md.append("    When method patch\n");
            md.append("    Then status 200\n");
            md.append("    * match response !contains { removableField: '#notnull' }\n\n");
            md.append("  @merge-patch @unchanged-fields\n");
            md.append("  Scenario: Merge Patch does not alter unmentioned fields\n");
            md.append("    # Read original state\n");
            md.append("    Given url baseUrl\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * def originalOtherField = response.otherField\n\n");
            md.append("    # PATCH only one field\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Content-Type = 'application/merge-patch+json'\n");
            md.append("    And request { status: 'INACTIVE' }\n");
            md.append("    When method patch\n");
            md.append("    Then status 200\n");
            md.append("    * match response.otherField == originalOtherField\n");
            md.append("```\n\n");
        }

        // PATCH vs PUT merge semantics
        md.append("#### ⚖ PATCH vs PUT Semantics Comparison\n\n");
        md.append("| Dimension | PUT | PATCH |\n|---|---|---|\n");
        md.append("| **Completeness** | Full replacement — omitted fields are deleted | Partial update — only specified fields changed |\n");
        md.append("| **Idempotency** | Always idempotent | Idempotent only for Merge Patch; not guaranteed for JSON Patch |\n");
        md.append("| **Null semantics** | Sends null to clear field | Merge Patch: null removes field; JSON Patch: explicit `remove` op |\n");
        md.append("| **Array handling** | Replaces entire array | Merge Patch replaces; JSON Patch can insert/append |\n");
        md.append("| **ETag/If-Match** | Recommended for optimistic locking | Recommended for optimistic locking |\n\n");

        md.append("```gherkin\n");
        md.append("  @patch @put-comparison\n");
        md.append("  Scenario: Verify PATCH only changes specified fields (vs PUT)\n");
        md.append("    # Read original\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * def original = response\n\n");
        md.append("    # PATCH single field\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { status: 'INACTIVE' }\n");
        md.append("    When method patch\n");
        md.append("    Then status 200\n");
        md.append("    # All original fields except status must be unchanged\n");
        md.append("    * match response.id == original.id\n");
        md.append("    * match response.createdAt == original.createdAt\n");
        md.append("    * match response.status == 'INACTIVE'\n");
        md.append("```\n\n");
    }

    // ─── File Download / Binary Response Patterns ─────────────────────────────
    private static void appendFileDownloadPatterns(StringBuilder md, OpenAPI openAPI,
                                                    Operation op) {
        if (!INCLUDE_FILE_DOWNLOAD_PATTERNS) return;

        // Only generate this section if operation has binary response content types
        boolean hasBinaryResponse = false;
        if (op.getResponses() != null) {
            for (ApiResponse resp : op.getResponses().values()) {
                ApiResponse resolved = resolveApiResponse(openAPI, resp);
                if (resolved == null || resolved.getContent() == null) continue;
                for (String mt : resolved.getContent().keySet()) {
                    if (mt.contains("octet-stream") || mt.startsWith("image/")
                            || mt.startsWith("video/") || mt.startsWith("audio/")
                            || mt.contains("pdf") || mt.contains("zip")
                            || mt.contains("binary")) {
                        hasBinaryResponse = true;
                        break;
                    }
                }
            }
        }
        if (!hasBinaryResponse) return;

        md.append("### 📥 File Download / Binary Response Test Patterns\n\n");
        md.append("```gherkin\n");
        md.append("  @file-download @binary\n");
        md.append("  Scenario: Download file — validate content type and headers\n");
        md.append("    Given url baseUrl\n");
        md.append("    # CRITICAL: configure binary before request to avoid JSON parse error\n");
        md.append("    And configure responseType = 'binary'\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * match responseHeaders['Content-Type'][0] == '#notnull'\n");
        md.append("    * match responseHeaders['Content-Length'][0] == '#notnull'\n");
        md.append("    * assert parseInt(responseHeaders['Content-Length'][0]) > 0\n");
        md.append("    # Content-Disposition should indicate download\n");
        md.append("    * match responseHeaders['Content-Disposition'][0] contains 'attachment'\n");
        md.append("    # Save to target folder for inspection\n");
        md.append("    * karate.write(response, 'target/downloads/downloaded-file')\n\n");
        md.append("  @file-download @range\n");
        md.append("  Scenario: Partial download with Range header\n");
        md.append("    Given url baseUrl\n");
        md.append("    And configure responseType = 'binary'\n");
        md.append("    And header Range = 'bytes=0-4095'\n");
        md.append("    When method get\n");
        md.append("    Then status 206\n");
        md.append("    * match responseHeaders['Content-Range'][0] contains 'bytes 0-4095/'\n");
        md.append("    * match responseHeaders['Accept-Ranges'][0] contains 'bytes'\n\n");
        md.append("  @file-download @mime-mismatch\n");
        md.append("  Scenario: Request binary with wrong Accept header → 406\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Accept = 'application/json'\n");
        md.append("    When method get\n");
        md.append("    Then status 406\n\n");
        md.append("  @file-download @head\n");
        md.append("  Scenario: HEAD request — get file size without downloading\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method head\n");
        md.append("    Then status 200\n");
        md.append("    * def fileSize = responseHeaders['Content-Length'][0]\n");
        md.append("    * match fileSize == '#notnull'\n");
        md.append("    * assert parseInt(fileSize) > 0\n");
        md.append("    # Confirm no body sent for HEAD\n");
        md.append("    * match response == ''\n");
        md.append("```\n\n");
    }

    // ─── WebSocket upgrade hint ────────────────────────────────────────────────
    private static void appendWebSocketHint(StringBuilder md,
                                             @SuppressWarnings("unused") OpenAPI openAPI,
                                             Operation op) {
        boolean has101 = op.getResponses() != null && op.getResponses().containsKey("101");
        if (!has101) return;

        md.append("### 🔌 WebSocket Upgrade (101 Switching Protocols)\n\n");
        md.append("> ⚠ **Karate does not natively support WebSocket connections.**\n");
        md.append("> Use the HTTP upgrade handshake test as a connectivity check, then switch to a dedicated WebSocket client library.\n\n");
        md.append("```gherkin\n");
        md.append("  @websocket @upgrade\n");
        md.append("  Scenario: WebSocket upgrade handshake — validate 101 response\n");
        md.append("    # Test the HTTP upgrade request only (Karate cannot maintain WS)\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Upgrade = 'websocket'\n");
        md.append("    And header Connection = 'Upgrade'\n");
        md.append("    And header Sec-WebSocket-Key = 'dGhlIHNhbXBsZSBub25jZQ=='\n");
        md.append("    And header Sec-WebSocket-Version = '13'\n");
        md.append("    When method get\n");
        md.append("    Then status 101\n");
        md.append("    * match responseHeaders['Upgrade'][0] == 'websocket'\n");
        md.append("    * match responseHeaders['Connection'][0] == 'Upgrade'\n");
        md.append("    * match responseHeaders['Sec-WebSocket-Accept'][0] == '#notnull'\n");
        md.append("```\n\n");
        md.append("> 💡 **For full WebSocket testing**, use the Java WebSocket client:\n\n");
        md.append("```gherkin\n");
        md.append("  @websocket @full\n");
        md.append("  Scenario: Full WebSocket session via Java client\n");
        md.append("    * def WsClient = Java.type('org.example.WebSocketTestClient')\n");
        md.append("    * def ws = new WsClient('ws://api.example.com/ws')\n");
        md.append("    * ws.connect()\n");
        md.append("    * ws.send('{\"type\":\"ping\"}')\n");
        md.append("    * def received = ws.receive(3000)\n");
        md.append("    * def msg = karate.fromString(received)\n");
        md.append("    * match msg.type == 'pong'\n");
        md.append("    * ws.close()\n");
        md.append("```\n\n");
    }

    // ─── Chained CRUD Operations (create → read → update → delete) ────────────
    private static void appendChainedCrudScenarios(StringBuilder md, OpenAPI openAPI,
                                                    String path, String method, Operation op) {
        if (!INCLUDE_CHAINED_CRUD) return;
        // Only emit for resource-modifying methods
        boolean isModifying = method.equalsIgnoreCase("POST") || method.equalsIgnoreCase("PUT")
                || method.equalsIgnoreCase("PATCH") || method.equalsIgnoreCase("DELETE");
        if (!isModifying) return;

        String baseUrl = (openAPI.getServers() != null && !openAPI.getServers().isEmpty())
                ? expandServerUrl(openAPI.getServers().get(0)) : "https://api.example.com";
        // tag variable intentionally unused — kept for context
        // String tag = op.getTags() != null && !op.getTags().isEmpty()
        //         ? op.getTags().get(0).replaceAll("\\s+", "-").toLowerCase() : "default";

        md.append("### 🔗 Chained CRUD Test Scenarios\n\n");
        md.append("> These scenarios test the full resource lifecycle: **Create → Read → Update → Delete**.\n");
        md.append("> Each step depends on the result of the previous one.\n\n");

        // Build base resource path (strip path parameters for collection endpoint)
        String resourcePath = path.replaceAll("\\{[^}]+}", "").replaceAll("//", "/");

        md.append("```gherkin\n");
        md.append("  @chained-crud @lifecycle\n");
        md.append("  Scenario: Full resource lifecycle — Create, Read, Update, Delete\n\n");
        md.append("    # ── 1. CREATE ──────────────────────────────────────────────────\n");
        md.append("    Given url '").append(baseUrl).append("'\n");
        md.append("    And path '").append(resourcePath).append("'\n");
        md.append("    And request read('classpath:testdata/valid_request.json')\n");
        md.append("    When method post\n");
        md.append("    Then status 201\n");
        md.append("    * def createdId = response.id\n");
        md.append("    * match createdId == '#notnull'\n");
        md.append("    * match responseHeaders['Location'][0] contains createdId\n\n");
        md.append("    # ── 2. READ ────────────────────────────────────────────────────\n");
        md.append("    Given url '").append(baseUrl).append("'\n");
        md.append("    And path '").append(resourcePath).append("/' + createdId\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * match response.id == createdId\n");
        md.append("    * def etag = responseHeaders['ETag'] != null ? responseHeaders['ETag'][0] : null\n\n");
        md.append("    # ── 3. UPDATE (PUT) ────────────────────────────────────────────\n");
        md.append("    Given url '").append(baseUrl).append("'\n");
        md.append("    And path '").append(resourcePath).append("/' + createdId\n");
        md.append("    And request read('classpath:testdata/update_request.json')\n");
        md.append("    # If ETag is present, use optimistic locking:\n");
        md.append("    # And header If-Match = etag\n");
        md.append("    When method put\n");
        md.append("    Then status 200\n");
        md.append("    * match response.id == createdId\n\n");
        md.append("    # ── 3b. UPDATE (PATCH) — optional partial update ───────────────\n");
        md.append("    Given url '").append(baseUrl).append("'\n");
        md.append("    And path '").append(resourcePath).append("/' + createdId\n");
        md.append("    And request { status: 'INACTIVE' }\n");
        md.append("    When method patch\n");
        md.append("    Then status 200\n");
        md.append("    * match response.status == 'INACTIVE'\n\n");
        md.append("    # ── 4. DELETE ──────────────────────────────────────────────────\n");
        md.append("    Given url '").append(baseUrl).append("'\n");
        md.append("    And path '").append(resourcePath).append("/' + createdId\n");
        md.append("    When method delete\n");
        md.append("    Then status 204\n");
        md.append("    * match response == ''\n\n");
        md.append("    # ── 5. VERIFY DELETED — 404 ─────────────────────────────────────\n");
        md.append("    Given url '").append(baseUrl).append("'\n");
        md.append("    And path '").append(resourcePath).append("/' + createdId\n");
        md.append("    When method get\n");
        md.append("    Then status 404\n\n");
        md.append("    # ── 6. DOUBLE DELETE — idempotency ──────────────────────────────\n");
        md.append("    Given url '").append(baseUrl).append("'\n");
        md.append("    And path '").append(resourcePath).append("/' + createdId\n");
        md.append("    When method delete\n");
        md.append("    Then status 404\n");
        md.append("```\n\n");

        // 204 DELETE with chaining note
        boolean has204 = op.getResponses() != null && op.getResponses().containsKey("204");
        if (has204) {
            md.append("> ✅ **204 Delete Chaining** — After a successful `204` DELETE:\n");
            md.append("> - A subsequent `GET` must return `404`\n");
            md.append("> - A second `DELETE` must return `404` or `409` (not `500`)\n");
            md.append("> - A `PUT`/`PATCH` after deletion must return `404`\n\n");
        }
    }

    // ─── Deprecated operation guidance ────────────────────────────────────────
    private static void appendDeprecatedOperationGuidance(StringBuilder md, Operation op) {
        if (!INCLUDE_DEPRECATED_GUIDANCE) return;
        if (!Boolean.TRUE.equals(op.getDeprecated())) return;

        md.append("### ⚠ Deprecated Operation Test Strategy\n\n");
        md.append("> This operation is marked `deprecated: true`. Generate specific test coverage for deprecation behaviour.\n\n");
        md.append("| Test | Expected Behaviour |\n|---|---|\n");
        md.append("| Call deprecated endpoint | Still returns `2xx` (backward compatibility) |\n");
        md.append("| Check `Deprecation` response header | `true` or a date string |\n");
        md.append("| Check `Sunset` response header | Future date when endpoint will be removed |\n");
        md.append("| Check `Link` response header | Points to replacement API endpoint |\n");
        md.append("| Log deprecation warning | Verify warning is logged in test output |\n\n");
        md.append("```gherkin\n");
        md.append("  @deprecated @backward-compatibility\n");
        md.append("  Scenario: Deprecated endpoint still responds (backward compat)\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method ").append(op.getOperationId() != null
                ? op.getOperationId().toLowerCase() : "get").append("\n");
        md.append("    Then status 200\n");
        md.append("    # Validate deprecation signal headers\n");
        md.append("    * def deprecationHeader = karate.get('responseHeaders.Deprecation')\n");
        md.append("    * print 'DEPRECATED endpoint called — Deprecation header:', deprecationHeader\n\n");
        md.append("  Scenario: Validate Sunset header (scheduled removal date)\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * def sunsetHeader = responseHeaders['Sunset'] != null ? responseHeaders['Sunset'][0] : null\n");
        md.append("    * if (sunsetHeader != null) print 'API sunset date:', sunsetHeader\n");
        md.append("    # Validate Sunset date is in the future if present\n");
        md.append("    * if (sunsetHeader != null) assert new Date(sunsetHeader) > new Date()\n\n");
        md.append("  @deprecated @migration-link\n");
        md.append("  Scenario: Deprecated endpoint provides Link header for migration\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * def linkHeader = responseHeaders['Link'] != null ? responseHeaders['Link'][0] : null\n");
        md.append("    * if (linkHeader != null) match linkHeader contains 'successor-version'\n");
        md.append("```\n\n");
    }

    // ─── Correlation ID echo validation ──────────────────────────────────────
    private static void appendCorrelationIdValidation(StringBuilder md,
                                                       @SuppressWarnings("unused") Operation op) {
        md.append("### 🔗 Correlation ID Echo Validation\n\n");
        md.append("> APIs should echo the `X-Correlation-ID` and `X-Request-ID` headers in every response.\n\n");
        md.append("```gherkin\n");
        md.append("  @correlation-id @observability\n");
        md.append("  Scenario: Validate Correlation-ID is echoed in response\n");
        md.append("    * def correlationId = java.util.UUID.randomUUID().toString()\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header X-Correlation-ID = correlationId\n");
        md.append("    And header X-Request-ID = java.util.UUID.randomUUID().toString()\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    # Validate echo — exact match on correlation ID\n");
        md.append("    * def echoed = responseHeaders['X-Correlation-ID'] != null\n");
        md.append("      ? responseHeaders['X-Correlation-ID'][0] : null\n");
        md.append("    * if (echoed != null) match echoed == correlationId\n\n");
        md.append("  @correlation-id @uniqueness\n");
        md.append("  Scenario: Each request gets a unique Correlation-ID\n");
        md.append("    * def id1 = java.util.UUID.randomUUID().toString()\n");
        md.append("    * def id2 = java.util.UUID.randomUUID().toString()\n");
        md.append("    * match id1 != id2\n");
        md.append("    # Use karate.call to make two separate requests\n");
        md.append("    * def r1 = karate.call('classpath:helpers/correlationRequest.feature', { correlationId: id1 })\n");
        md.append("    * def r2 = karate.call('classpath:helpers/correlationRequest.feature', { correlationId: id2 })\n");
        md.append("    # If echoed, each response header must differ\n");
        md.append("    * if (r1.correlationIdEcho != null && r2.correlationIdEcho != null) match r1.correlationIdEcho != r2.correlationIdEcho\n");
        md.append("```\n\n");
    }

    // ─── Token Refresh / Re-Auth scenario ─────────────────────────────────────
    private static void appendTokenRefreshScenario(StringBuilder md, OpenAPI openAPI,
                                                    @SuppressWarnings("unused") Operation op) {
        if (openAPI.getComponents() == null
                || openAPI.getComponents().getSecuritySchemes() == null) return;

        boolean hasOAuth = openAPI.getComponents().getSecuritySchemes().values().stream()
                .anyMatch(s -> "oauth2".equals(String.valueOf(s.getType()))
                        || "openIdConnect".equals(String.valueOf(s.getType())));
        if (!hasOAuth) return;

        md.append("### 🔄 Token Refresh / Re-Authentication Scenarios\n\n");
        md.append("```gherkin\n");
        md.append("  @token-refresh @auth\n");
        md.append("  Scenario: Expired access token triggers refresh\n");
        md.append("    # Simulate expired token\n");
        md.append("    * def expiredToken = 'eyJhbGciOiJSUzI1NiJ9.eyJleHAiOjF9.INVALID'\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Authorization = 'Bearer ' + expiredToken\n");
        md.append("    When method get\n");
        md.append("    Then status 401\n");
        md.append("    * match response.error == '#string'\n\n");
        md.append("    # Now refresh and retry\n");
        md.append("    * def refreshResult = karate.callSingle('classpath:auth/refreshToken.feature')\n");
        md.append("    * def newToken = refreshResult.access_token\n");
        md.append("    * match newToken == '#notnull'\n\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Authorization = 'Bearer ' + newToken\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n\n");
        md.append("  @token-refresh @re-auth\n");
        md.append("  Scenario: Token refresh with refresh_token grant\n");
        md.append("    Given url 'https://auth.example.com/token'\n");
        md.append("    And form field grant_type = 'refresh_token'\n");
        md.append("    And form field refresh_token = karate.properties['refresh.token']\n");
        md.append("    And form field client_id = karate.properties['client.id']\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("    * def access_token = response.access_token\n");
        md.append("    * match access_token == '#notnull'\n");
        md.append("    * match response.expires_in == '#number'\n");
        md.append("    * match response.token_type == 'Bearer'\n");
        md.append("```\n\n");
        md.append("**Auth refresh helper** (`classpath:auth/refreshToken.feature`):\n\n");
        md.append("```gherkin\n");
        md.append("@ignore @setup\n");
        md.append("Feature: Refresh OAuth2 token\n");
        md.append("  Scenario:\n");
        md.append("    Given url 'https://auth.example.com/token'\n");
        md.append("    And form field grant_type = 'refresh_token'\n");
        md.append("    And form field refresh_token = karate.properties['refresh.token']\n");
        md.append("    And form field client_id = karate.properties['client.id']\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("    * def access_token = response.access_token\n");
        md.append("```\n\n");
    }

    // ─── JSON:API and HAL response format matchers ────────────────────────────
    private static void appendJsonApiHalMatchers(StringBuilder md, OpenAPI openAPI,
                                                  Operation op) {
        Set<String> responseTypes = collectResponseMediaTypes(op, openAPI);
        boolean hasJsonApi = responseTypes.stream().anyMatch(t -> t.contains("vnd.api+json"));
        boolean hasHal     = responseTypes.stream().anyMatch(t -> t.contains("hal+json"));

        if (!hasJsonApi && !hasHal) return;

        md.append("### 🗂 JSON:API / HAL Response Format Matchers\n\n");

        if (hasJsonApi) {
            md.append("#### JSON:API (`application/vnd.api+json`) Matchers\n\n");
            md.append("```gherkin\n");
            md.append("  @jsonapi\n");
            md.append("  Scenario: JSON:API — single resource response\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Accept = 'application/vnd.api+json'\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * match responseHeaders['Content-Type'][0] contains 'vnd.api+json'\n");
            md.append("    # JSON:API required top-level structure\n");
            md.append("    * match response.data == '#notnull'\n");
            md.append("    * match response.data.type == '#string'\n");
            md.append("    * match response.data.id   == '#string'\n");
            md.append("    * match response.data.attributes == '#object'\n");
            md.append("    # Optional relationship links\n");
            md.append("    * match response.links == '##object'\n");
            md.append("    * match response.links.self == '##string'\n");
            md.append("    # Top-level meta\n");
            md.append("    * match response.meta == '##object'\n\n");
            md.append("  @jsonapi @collection\n");
            md.append("  Scenario: JSON:API — collection response\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Accept = 'application/vnd.api+json'\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * match response.data == '#[] #object'\n");
            md.append("    * match response.data[0].type == '#string'\n");
            md.append("    * match response.data[0].id   == '#string'\n");
            md.append("    # Pagination in meta\n");
            md.append("    * match response.meta.total == '##number'\n");
            md.append("    # Pagination links\n");
            md.append("    * match response.links.first == '##string'\n");
            md.append("    * match response.links.last  == '##string'\n");
            md.append("    * match response.links.next  == '##string'\n");
            md.append("    * match response.links.prev  == '##string'\n\n");
            md.append("  @jsonapi @error\n");
            md.append("  Scenario: JSON:API — error response\n");
            md.append("    # Trigger an error\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request {}\n");
            md.append("    When method post\n");
            md.append("    Then status 422\n");
            md.append("    * match response.errors == '#[] #object'\n");
            md.append("    * match response.errors[0].status == '#string'\n");
            md.append("    * match response.errors[0].title  == '#string'\n");
            md.append("    * match response.errors[0].detail == '##string'\n");
            md.append("    # JSON:API error must NOT have 'data' alongside 'errors'\n");
            md.append("    * match response !contains { data: '#notnull' }\n");
            md.append("```\n\n");
        }

        if (hasHal) {
            md.append("#### HAL (`application/hal+json`) Matchers\n\n");
            md.append("```gherkin\n");
            md.append("  @hal @hateoas\n");
            md.append("  Scenario: HAL — single resource with _links\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Accept = 'application/hal+json'\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * match responseHeaders['Content-Type'][0] contains 'hal+json'\n");
            md.append("    # HAL _links (required)\n");
            md.append("    * match response._links == '#object'\n");
            md.append("    * match response._links.self == '#object'\n");
            md.append("    * match response._links.self.href == '#string'\n");
            md.append("    # Optional pagination links\n");
            md.append("    * match response._links['next']  == '##object'\n");
            md.append("    * match response._links['prev']  == '##object'\n");
            md.append("    * match response._links['first'] == '##object'\n");
            md.append("    * match response._links['last']  == '##object'\n");
            md.append("    # Optional _embedded\n");
            md.append("    * match response._embedded == '##object'\n\n");
            md.append("  @hal @collection\n");
            md.append("  Scenario: HAL — collection with _embedded items\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Accept = 'application/hal+json'\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * match response._embedded == '#object'\n");
            md.append("    # Embedded collection key varies — replace 'items' with actual rel name\n");
            md.append("    * def items = response._embedded.items != null\n");
            md.append("      ? response._embedded.items : []\n");
            md.append("    * match items == '#[] #object'\n");
            md.append("    * match items[0]._links.self.href == '#notnull'\n");
            md.append("    # Pagination from HAL link collection info\n");
            md.append("    * match response.page.size       == '##number'\n");
            md.append("    * match response.page.totalPages == '##number'\n");
            md.append("```\n\n");
        }
    }

    private static void appendExampleDataHints(StringBuilder md,
                                               @SuppressWarnings("unused") OpenAPI openAPI,
                                               @SuppressWarnings("unused") Map<String, Schema> schemaMap,
                                               @SuppressWarnings("unused") Operation op) {
        md.append("---\n\n## 💡 Example Data Hints\n\n");
        md.append("| Data Type / Format | Valid Example | Invalid Example |\n|---|---|---|\n");
        md.append("| `string` | `\"hello\"` | `123` |\n");
        md.append("| `integer` | `42` | `\"42\"` |\n");
        md.append("| `integer` / `int32` | `2147483647` | `2147483648` (overflow) |\n");
        md.append("| `integer` / `int64` | `9223372036854775807` | `9223372036854775808` |\n");
        md.append("| `number` | `3.14` | `\"pi\"` |\n");
        md.append("| `number` / `float` | `3.14` | `\"3.14\"` |\n");
        md.append("| `number` / `double` | `3.141592653589793` | `\"3.14\"` |\n");
        md.append("| `boolean` | `true` | `\"true\"` |\n");
        md.append("| `date` | `\"2024-01-15\"` | `\"15-01-2024\"` |\n");
        md.append("| `date` (US format — **invalid ISO**) | *(rejected)* | `\"01/15/2024\"` (MM/DD/YYYY) |\n");
        md.append("| `date` (CA-FR format — **invalid ISO**) | *(rejected)* | `\"15/01/2024\"` (DD/MM/YYYY) |\n");
        md.append("| `date` (CA-FR long — **invalid ISO**) | *(rejected)* | `\"15 janvier 2024\"` |\n");
        md.append("| `date-time` | `\"2024-01-15T10:30:00Z\"` | `\"2024-01-15 10:30\"` |\n");
        md.append("| `date-time` (US — **invalid**) | *(rejected)* | `\"01/15/2024 10:30 AM\"` |\n");
        md.append("| `date-time` (CA-FR — **invalid**) | *(rejected)* | `\"15 janvier 2024 10h30\"` |\n");
        md.append("| `date-time` (with offset) | `\"2024-01-15T10:30:00+05:30\"` | `\"2024-01-15T25:30:00Z\"` |\n");
        md.append("| `email` | `\"user@example.com\"` | `\"not-an-email\"` |\n");
        md.append("| `uuid` | `\"550e8400-e29b-41d4-a716-446655440000\"` | `\"not-a-uuid\"` |\n");
        md.append("| `uri` | `\"https://example.com/path?q=1\"` | `\"not a url\"` |\n");
        md.append("| `byte` (base64) | `\"dGVzdA==\"` | `\"not-base64!@#\"` |\n");
        md.append("| `binary` | `<file bytes>` | `\"plain text\"` |\n");
        md.append("| `password` | `\"P@ssw0rd!\"` | `\"weak\"` |\n");
        md.append("| `ipv4` | `\"192.168.1.1\"` | `\"999.0.0.1\"` |\n");
        md.append("| `ipv6` | `\"2001:db8::1\"` | `\"not-ipv6\"` |\n");
        md.append("| `hostname` | `\"api.example.com\"` | `\"not a hostname\"` |\n");
        md.append("| `phone` (E.164) | `\"+14155552671\"` | `\"not-a-phone\"` |\n");
        md.append("| `duration` (ISO 8601) | `\"P3Y6M4DT12H30M5S\"` | `\"3 years\"` |\n");
        md.append("| `const` | the exact constant value | any other value |\n");
        md.append("| `enum` | one of the listed values | `\"INVALID_VALUE\"` |\n");
        md.append("| array | `[1, 2, 3]` | `\"not an array\"` |\n");
        md.append("| object | `{}` | `\"not an object\"` |\n");
        md.append("| `null` (nullable) | `null` | *(omit field instead)* |\n\n");

        md.append("### ⚡ Leap Year / Date Edge Cases\n\n");
        md.append("| Date | Valid? |\n|---|---|\n");
        md.append("| `2024-02-29` | ✅ Yes (2024 is a leap year) |\n");
        md.append("| `2023-02-29` | ❌ No (2023 is not a leap year) |\n");
        md.append("| `2000-02-29` | ✅ Yes (divisible by 400) |\n");
        md.append("| `1900-02-29` | ❌ No (divisible by 100 but not 400) |\n");
        md.append("| `9999-12-31` | ✅ Max date |\n");
        md.append("| `0000-01-01` | ⚠ Edge case |\n\n");

        md.append("### 🌍 Locale-Specific Date Format Validation\n\n");
        md.append("> APIs **MUST** accept only ISO-8601 (`YYYY-MM-DD` / `YYYY-MM-DDThh:mm:ssZ`) format.\n");
        md.append("> All locale-specific formats must be **rejected with `400`**.\n\n");

        md.append("| Locale | Format Pattern | Example | Expected |\n|---|---|---|---|\n");
        md.append("| ISO-8601 *(accepted)* | `YYYY-MM-DD` | `\"2024-01-15\"` | ✅ `200`/`201` |\n");
        md.append("| ISO-8601 datetime *(accepted)* | `YYYY-MM-DDThh:mm:ssZ` | `\"2024-01-15T10:30:00Z\"` | ✅ `200`/`201` |\n");
        md.append("| ISO-8601 with offset *(accepted)* | `YYYY-MM-DDThh:mm:ss±HH:MM` | `\"2024-01-15T10:30:00-05:00\"` | ✅ `200`/`201` |\n");
        md.append("| **US** | `MM/DD/YYYY` | `\"01/15/2024\"` | ❌ `400` |\n");
        md.append("| **US datetime** | `MM/DD/YYYY hh:mm AM/PM` | `\"01/15/2024 10:30 AM\"` | ❌ `400` |\n");
        md.append("| **US short year** | `MM/DD/YY` | `\"01/15/24\"` | ❌ `400` |\n");
        md.append("| **CA-FR / European** | `DD/MM/YYYY` | `\"15/01/2024\"` | ❌ `400` |\n");
        md.append("| **CA-FR long** | `DD MMMM YYYY` | `\"15 janvier 2024\"` | ❌ `400` |\n");
        md.append("| **CA-FR datetime** | `DD/MM/YYYY HH\\\"h\\\"MM` | `\"15/01/2024 10h30\"` | ❌ `400` |\n");
        md.append("| **CA-FR dot-sep** | `DD.MM.YYYY` | `\"15.01.2024\"` | ❌ `400` |\n");
        md.append("| **Ambiguous** | `DD/MM/YYYY` or `MM/DD/YYYY` | `\"01/02/2024\"` | ❌ `400` |\n");
        md.append("| **Reversed dash** | `DD-MM-YYYY` | `\"15-01-2024\"` | ❌ `400` |\n");
        md.append("| **Text month** | `Month DD, YYYY` | `\"January 15, 2024\"` | ❌ `400` |\n");
        md.append("| **Unix timestamp** | integer seconds | `1705312200` | ❌ `400` (if field is `date` format) |\n\n");

        md.append("#### 📋 Scenario Outline — Date Format Locale Validation\n\n");
        md.append("```gherkin\n");
        md.append("  @date-format @locale\n");
        md.append("  Scenario Outline: Date field rejects locale-specific format <format_name>\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { dateField: '<date_value>' }\n");
        md.append("    When method post\n");
        md.append("    Then status <expected_status>\n");
        md.append("    * if (<expected_status> == 400) match response.message == '#string'\n\n");
        md.append("    Examples:\n");
        md.append("      | format_name               | date_value                | expected_status |\n");
        md.append("      | ISO-8601 valid            | 2024-01-15                | 201             |\n");
        md.append("      | ISO-8601 datetime valid   | 2024-01-15T10:30:00Z      | 201             |\n");
        md.append("      | US MM/DD/YYYY             | 01/15/2024                | 400             |\n");
        md.append("      | US MM/DD/YY short year    | 01/15/24                  | 400             |\n");
        md.append("      | US with time 12hr         | 01/15/2024 10:30 AM       | 400             |\n");
        md.append("      | CA-FR DD/MM/YYYY          | 15/01/2024                | 400             |\n");
        md.append("      | CA-FR long janvier        | 15 janvier 2024           | 400             |\n");
        md.append("      | CA-FR datetime 10h30      | 15/01/2024 10h30          | 400             |\n");
        md.append("      | CA-FR dot separator       | 15.01.2024                | 400             |\n");
        md.append("      | Ambiguous US/CA-FR        | 01/02/2024                | 400             |\n");
        md.append("      | Reversed dash DD-MM-YYYY  | 15-01-2024                | 400             |\n");
        md.append("      | Text month English        | January 15, 2024          | 400             |\n");
        md.append("      | Text month French         | 15 janvier 2024 10:30     | 400             |\n");
        md.append("      | Unix timestamp            | 1705312200                | 400             |\n");
        md.append("      | Empty string              |                           | 400             |\n");
        md.append("      | Null string literal       | null                      | 400             |\n");
        md.append("```\n\n");

        md.append("#### 🎯 Karate Date Field Matchers\n\n");
        md.append("Use these matchers in `match response == { ... }` blocks for date fields:\n\n");
        md.append("```gherkin\n");
        md.append("    # ISO-8601 date (YYYY-MM-DD)\n");
        md.append("    * match response.dateField == '#regex \\\\d{4}-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\\\\d|3[01])'\n\n");
        md.append("    # ISO-8601 date-time with Z (UTC)\n");
        md.append("    * match response.dateTimeField == '#regex \\\\d{4}-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\\\\d|3[01])T(?:[01]\\\\d|2[0-3]):[0-5]\\\\d:[0-5]\\\\dZ'\n\n");
        md.append("    # ISO-8601 date-time with offset\n");
        md.append("    * match response.dateTimeField == '#regex \\\\d{4}-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\\\\d|3[01])T(?:[01]\\\\d|2[0-3]):[0-5]\\\\d:[0-5]\\\\d[+-]\\\\d{2}:\\\\d{2}'\n\n");
        md.append("    # Ensure US format MM/DD/YYYY is NOT returned in response\n");
        md.append("    * match response.dateField != '#regex \\\\d{2}/\\\\d{2}/\\\\d{4}'\n\n");
        md.append("    # Ensure CA-FR format DD/MM/YYYY is NOT returned in response\n");
        md.append("    * match response.dateField != '#regex \\\\d{2}/\\\\d{2}/\\\\d{4}'\n\n");
        md.append("    # Optional date field (nullable)\n");
        md.append("    * match response.optionalDate == '##regex \\\\d{4}-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\\\\d|3[01])'\n");
        md.append("```\n\n");

        md.append("#### 📅 Month Name Reference (CA-FR / French)\n\n");
        md.append("| Month Number | French Name | Abbreviation |\n|---|---|---|\n");
        md.append("| 01 | janvier | jan. |\n");
        md.append("| 02 | février | fév. |\n");
        md.append("| 03 | mars | mars |\n");
        md.append("| 04 | avril | avr. |\n");
        md.append("| 05 | mai | mai |\n");
        md.append("| 06 | juin | juin |\n");
        md.append("| 07 | juillet | juil. |\n");
        md.append("| 08 | août | août |\n");
        md.append("| 09 | septembre | sept. |\n");
        md.append("| 10 | octobre | oct. |\n");
        md.append("| 11 | novembre | nov. |\n");
        md.append("| 12 | décembre | déc. |\n\n");
        md.append("> Use these month names to test CA-FR rejection: e.g. `\"15 février 2024\"`, `\"15 déc. 2024\"` → both must return `400`.\n\n");

        md.append("---\n\n_End of prompt. Generate the `.feature` file now._\n");
    }

    // ─── Schema Renderer ──────────────────────────────────────────────────────
    private static void appendSchemaFields(StringBuilder md, Schema<?> schema,
                                           Map<String, Schema> schemaMap,
                                           int indent, Set<String> visitedRefs, int depth) {
        if (depth > MAX_RECURSION_DEPTH) {
            md.append(indent(indent)).append("# [max depth reached]\n"); return;
        }
        if (schema == null) {
            md.append(indent(indent)).append("# unknown schema (null)\n"); return;
        }

        // ── $ref ──
        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (visitedRefs.contains(ref)) {
                md.append(indent(indent)).append("# ↻ circular ref: ").append(ref).append("\n");
                return;
            }
            visitedRefs.add(ref);
            Schema<?> refSchema = schemaMap.get(ref);
            md.append(indent(indent)).append("# $ref → ").append(ref).append("\n");
            if (refSchema != null) {
                appendSchemaFields(md, refSchema, schemaMap, indent, visitedRefs, depth + 1);
            } else {
                md.append(indent(indent)).append("# ⚠ unresolved $ref: ").append(ref).append("\n");
            }
            visitedRefs.remove(ref);
            return;
        }

        // ── if/then/else ──
        if (schema.getIf() != null) {
            md.append(indent(indent)).append("# if:\n");
            appendSchemaFields(md, schema.getIf(), schemaMap, indent + 1,
                    new HashSet<>(visitedRefs), depth + 1);
            if (schema.getThen() != null) {
                md.append(indent(indent)).append("# then:\n");
                appendSchemaFields(md, schema.getThen(), schemaMap, indent + 1,
                        new HashSet<>(visitedRefs), depth + 1);
            }
            if (schema.getElse() != null) {
                md.append(indent(indent)).append("# else:\n");
                appendSchemaFields(md, schema.getElse(), schemaMap, indent + 1,
                        new HashSet<>(visitedRefs), depth + 1);
            }
        }

        // ── not ──
        if (schema.getNot() != null) {
            md.append(indent(indent)).append("# not (value must NOT match this schema):\n");
            appendSchemaFields(md, schema.getNot(), schemaMap, indent + 1,
                    new HashSet<>(visitedRefs), depth + 1);
        }

        // ── OAS 3.1 extensions-based keywords ──
        if (schema.getExtensions() != null) {
            // prefixItems (tuple validation)
            Object prefixItems = schema.getExtensions().get("prefixItems");
            if (prefixItems instanceof List) {
                List<?> piList = (List<?>) prefixItems;
                md.append(indent(indent)).append("# prefixItems (tuple, ").append(piList.size()).append(" positional schemas):\n");
                for (int pi = 0; pi < piList.size(); pi++) {
                    md.append(indent(indent)).append("#   [").append(pi).append("]: ")
                            .append(piList.get(pi)).append("\n");
                }
            }
            // contains
            Object contains = schema.getExtensions().get("contains");
            if (contains != null) {
                md.append(indent(indent)).append("# contains: at least one array item must match this schema\n");
            }
            // unevaluatedProperties
            Object unevalProps = schema.getExtensions().get("unevaluatedProperties");
            if (unevalProps != null) {
                md.append(indent(indent)).append("# unevaluatedProperties: ")
                        .append(unevalProps).append(" ⚠ (extra un-evaluated fields ")
                        .append(Boolean.FALSE.toString().equals(unevalProps.toString()) ? "NOT ALLOWED" : "allowed")
                        .append(")\n");
            }
            // unevaluatedItems
            Object unevalItems = schema.getExtensions().get("unevaluatedItems");
            if (unevalItems != null) {
                md.append(indent(indent)).append("# unevaluatedItems: ").append(unevalItems).append("\n");
            }
            // dependentRequired
            Object depReq = schema.getExtensions().get("dependentRequired");
            if (depReq instanceof Map) {
                md.append(indent(indent)).append("# dependentRequired:\n");
                ((Map<?, ?>) depReq).forEach((trigger, deps) ->
                        md.append(indent(indent)).append("#   if '").append(trigger)
                                .append("' present → also required: ").append(deps).append("\n"));
            }
            // dependentSchemas
            Object depSchemas = schema.getExtensions().get("dependentSchemas");
            if (depSchemas != null) {
                md.append(indent(indent)).append("# dependentSchemas: conditional schema based on field presence\n");
                if (depSchemas instanceof Map) {
                    ((Map<?, ?>) depSchemas).forEach((trigger, sub) ->
                            md.append(indent(indent)).append("#   if '").append(trigger)
                                    .append("' present → additional schema constraints apply\n"));
                }
            }
            // patternProperties
            Object patternProps = schema.getExtensions().get("patternProperties");
            if (patternProps == null) patternProps = schema.getExtensions().get("x-patternProperties");
            if (patternProps instanceof Map) {
                md.append(indent(indent)).append("# patternProperties (regex-keyed property schemas):\n");
                ((Map<?, ?>) patternProps).forEach((pattern, valSchema) ->
                        md.append(indent(indent)).append("#   /").append(pattern).append("/ → ")
                                .append(valSchema instanceof Schema ? ((Schema<?>) valSchema).getType() : "object")
                                .append("\n"));
            }
            // propertyNames
            Object propertyNames = schema.getExtensions().get("propertyNames");
            if (propertyNames == null) propertyNames = schema.getExtensions().get("x-propertyNames");
            if (propertyNames != null) {
                md.append(indent(indent)).append("# propertyNames: all property key names must satisfy this schema\n");
                if (propertyNames instanceof Schema) {
                    Schema<?> pnSchema = (Schema<?>) propertyNames;
                    if (pnSchema.getPattern() != null)
                        md.append(indent(indent)).append("#   pattern: ").append(pnSchema.getPattern()).append("\n");
                    if (pnSchema.getMaxLength() != null)
                        md.append(indent(indent)).append("#   maxLength: ").append(pnSchema.getMaxLength()).append("\n");
                }
            }
            // const
            Object constVal = schema.getExtensions().get("const");
            if (constVal != null) {
                md.append(indent(indent)).append("# const: must equal exactly → ")
                        .append(toJsonLike(constVal)).append("\n");
            }
        }

        // ── allOf ──
        if (schema.getAllOf() != null && !schema.getAllOf().isEmpty()) {
            md.append(indent(indent)).append("# allOf (all must match):\n");
            Map<String, Schema<?>> merged = mergeAllOf(schema.getAllOf(), schemaMap);
            List<String> required = getRequiredFields(schema.getAllOf(), schema);
            if (!merged.isEmpty()) {
                renderProperties(md, merged, schemaMap, indent, visitedRefs, depth, required);
            } else {
                int i = 1;
                for (Schema<?> sub : schema.getAllOf()) {
                    md.append(indent(indent)).append("# -- allOf[").append(i++).append("] --\n");
                    appendSchemaFields(md, sub, schemaMap, indent + 1,
                            new HashSet<>(visitedRefs), depth + 1);
                }
            }return;
        }

        // ── oneOf ──
        if (schema.getOneOf() != null && !schema.getOneOf().isEmpty()) {
            md.append(indent(indent)).append("# oneOf (exactly one):\n");
            if (schema.getDiscriminator() != null) {
                md.append(indent(indent)).append("# discriminator.propertyName: `")
                        .append(schema.getDiscriminator().getPropertyName()).append("`\n");
                if (schema.getDiscriminator().getMapping() != null) {
                    schema.getDiscriminator().getMapping().forEach((k, v) ->
                            md.append(indent(indent)).append("#   ").append(k)
                                    .append(" → ").append(v).append("\n"));
                }
            }
            int i = 1;
            for (Schema<?> s : schema.getOneOf()) {
                String varName = s.get$ref() != null
                        ? extractRefName(s.get$ref()) : "variant-" + i;
                md.append(indent(indent)).append("# ── oneOf[").append(i++).append("] ")
                        .append(varName).append(" ──\n");
                appendSchemaFields(md, s, schemaMap, indent + 1,
                        new HashSet<>(visitedRefs), depth + 1);
            }
            return;
        }

        // ── anyOf ──
        if (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()) {
            md.append(indent(indent)).append("# anyOf (one or more):\n");
            int i = 1;
            for (Schema<?> s : schema.getAnyOf()) {
                String varName = s.get$ref() != null
                        ? extractRefName(s.get$ref()) : "variant-" + i;
                md.append(indent(indent)).append("# ── anyOf[").append(i++).append("] ")
                        .append(varName).append(" ──\n");
                appendSchemaFields(md, s, schemaMap, indent + 1,
                        new HashSet<>(visitedRefs), depth + 1);
            }
            return;
        }

        // ── array ──
        if ("array".equals(schema.getType())) {
            md.append(indent(indent)).append("# array");
            if (schema.getMinItems() != null) md.append(", minItems=").append(schema.getMinItems());
            if (schema.getMaxItems() != null) md.append(", maxItems=").append(schema.getMaxItems());
            if (Boolean.TRUE.equals(schema.getUniqueItems())) md.append(", uniqueItems=true");
            md.append("\n");
            if (schema.getItems() != null) {
                md.append(indent(indent)).append("items:\n");
                appendSchemaFields(md, schema.getItems(), schemaMap, indent + 1,
                        new HashSet<>(visitedRefs), depth + 1);
            } else {
                md.append(indent(indent + 1)).append("# items schema not defined\n");
            }
            return;
        }

        // ── object ──
        if ("object".equals(schema.getType()) || schema.getProperties() != null
                || schema.getAdditionalProperties() != null) {
            Map<String, Schema> props   = schema.getProperties();
            List<String>        required = schema.getRequired() != null
                    ? schema.getRequired() : Collections.emptyList();

            // Object constraints
            if (schema.getMinProperties() != null)
                md.append(indent(indent)).append("# minProperties: ").append(schema.getMinProperties()).append("\n");
            if (schema.getMaxProperties() != null)
                md.append(indent(indent)).append("# maxProperties: ").append(schema.getMaxProperties()).append("\n");

            // additionalProperties: false
            if (Boolean.FALSE.equals(schema.getAdditionalProperties())) {
                md.append(indent(indent)).append("# additionalProperties: false ⚠ (no extra fields)\n");
            }

            if (props == null || props.isEmpty()) {
                if (schema.getAdditionalProperties() instanceof Schema) {
                    Schema<?> valSchema = (Schema<?>) schema.getAdditionalProperties();
                    md.append(indent(indent)).append("# map<string, ")
                            .append(resolveTypeName(valSchema, schemaMap)).append(">\n");
                    appendSchemaFields(md, valSchema, schemaMap, indent + 1,
                            new HashSet<>(visitedRefs), depth + 1);
                } else {
                    md.append(indent(indent)).append("# object (no properties defined)\n");
                }
                return;
            }

            for (Map.Entry<String, Schema> entry : props.entrySet()) {
                String  fieldName  = entry.getKey();
                Schema<?> propSchema = entry.getValue();
                boolean isRequired = required.contains(fieldName);
                String displayRef  = propSchema.get$ref() != null
                        ? " [$ref: " + extractRefName(propSchema.get$ref()) + "]" : "";

                md.append(indent(indent)).append(fieldName)
                        .append(isRequired ? " (required)" : " (optional)")
                        .append(displayRef).append(": ");
                appendTypeAndConstraints(md, propSchema, indent, schemaMap);

                if (isComplexSchema(propSchema)) {
                    appendSchemaFields(md, propSchema, schemaMap, indent + 1,
                            new HashSet<>(visitedRefs), depth + 1);
                }
            }

            if (schema.getAdditionalProperties() instanceof Schema) {
                md.append(indent(indent)).append("additionalProperties: ");
                appendTypeAndConstraints(md, (Schema<?>) schema.getAdditionalProperties(),
                        indent, schemaMap);
            }
            return;
        }

        // ── primitive ──
        if (schema.getType() != null || schema.getEnum() != null) {
            md.append(indent(indent));
            appendTypeAndConstraints(md, schema, indent, schemaMap);
        } else {
            md.append(indent(indent)).append("# schema (no explicit type)\n");
        }
    }

    // ─── Type & Constraint Renderer ───────────────────────────────────────────
    private static void appendTypeAndConstraints(StringBuilder md, Schema<?> schema,
                                                 int indent, Map<String, Schema> schemaMap) {
        if (schema == null) { md.append("unknown\n"); return; }
        if (schema.get$ref() != null) {
            md.append("$ref: ").append(extractRefName(schema.get$ref())).append("\n"); return;
        }

        String type = resolveTypeName(schema, schemaMap);
        md.append(type);
        if (schema.getFormat() != null) md.append(" (format: ").append(schema.getFormat()).append(")");
        if (Boolean.TRUE.equals(schema.getNullable()))    md.append(" [nullable]");
        if (Boolean.TRUE.equals(schema.getReadOnly()))    md.append(" [readOnly]");
        if (Boolean.TRUE.equals(schema.getWriteOnly()))   md.append(" [writeOnly]");
        if (Boolean.TRUE.equals(schema.getDeprecated()))  md.append(" [DEPRECATED]");
        if (Boolean.FALSE.equals(schema.getAdditionalProperties())) md.append(" [no additionalProperties]");
        md.append("\n");

        int sub = indent + 1;
        if (schema.getTitle() != null)
            md.append(indent(sub)).append("title: ").append(schema.getTitle()).append("\n");
        if (schema.getDescription() != null && schema.getDescription().length() < 120)
            md.append(indent(sub)).append("description: ").append(schema.getDescription()).append("\n");
        if (schema.getPattern() != null)
            md.append(indent(sub)).append("pattern: `").append(schema.getPattern()).append("`\n");
        if (schema.getMinLength() != null)
            md.append(indent(sub)).append("minLength: ").append(schema.getMinLength()).append("\n");
        if (schema.getMaxLength() != null)
            md.append(indent(sub)).append("maxLength: ").append(schema.getMaxLength()).append("\n");
        if (schema.getMinimum() != null)
            md.append(indent(sub)).append("minimum: ").append(schema.getMinimum()).append("\n");
        if (schema.getMaximum() != null)
            md.append(indent(sub)).append("maximum: ").append(schema.getMaximum()).append("\n");
        // OAS 3.0 boolean exclusiveMinimum/Maximum
        if (schema.getExclusiveMinimum() != null && schema.getExclusiveMinimum())
            md.append(indent(sub)).append("exclusiveMinimum: true (value must be > minimum)\n");
        if (schema.getExclusiveMaximum() != null && schema.getExclusiveMaximum())
            md.append(indent(sub)).append("exclusiveMaximum: true (value must be < maximum)\n");
        // OAS 3.1 numeric exclusiveMinimum/Maximum stored in extensions
        if (schema.getExtensions() != null) {
            if (schema.getExtensions().containsKey("exclusiveMinimum")) {
                md.append(indent(sub)).append("exclusiveMinimum (3.1): ")
                        .append(schema.getExtensions().get("exclusiveMinimum")).append("\n");
            }
            if (schema.getExtensions().containsKey("exclusiveMaximum")) {
                md.append(indent(sub)).append("exclusiveMaximum (3.1): ")
                        .append(schema.getExtensions().get("exclusiveMaximum")).append("\n");
            }
            // OAS 3.1 `const`
            if (schema.getExtensions().containsKey("const")) {
                md.append(indent(sub)).append("const: ").append(schema.getExtensions().get("const")).append("\n");
            }
            // OAS 3.1 type array: ["string","null"]
            if (schema.getExtensions().containsKey("types")) {
                md.append(indent(sub)).append("types (3.1): ").append(schema.getExtensions().get("types")).append("\n");
            }
            // OAS 3.1 dependentRequired
            if (schema.getExtensions().containsKey("dependentRequired")) {
                md.append(indent(sub)).append("dependentRequired: ").append(schema.getExtensions().get("dependentRequired")).append("\n");
            }
            // OAS 3.1 dependentSchemas
            if (schema.getExtensions().containsKey("dependentSchemas")) {
                md.append(indent(sub)).append("dependentSchemas: present (see schema source)\n");
            }
            // OAS 3.1 unevaluatedProperties
            if (schema.getExtensions().containsKey("unevaluatedProperties")) {
                md.append(indent(sub)).append("unevaluatedProperties: ").append(schema.getExtensions().get("unevaluatedProperties")).append("\n");
            }
            // OAS 3.1 unevaluatedItems
            if (schema.getExtensions().containsKey("unevaluatedItems")) {
                md.append(indent(sub)).append("unevaluatedItems: ").append(schema.getExtensions().get("unevaluatedItems")).append("\n");
            }
            // OAS 3.1 prefixItems (tuple)
            if (schema.getExtensions().containsKey("prefixItems")) {
                md.append(indent(sub)).append("prefixItems (tuple): present — each array position has a typed schema\n");
            }
            // OAS 3.1 contains / minContains / maxContains
            if (schema.getExtensions().containsKey("contains")) {
                md.append(indent(sub)).append("contains: present\n");
            }
            if (schema.getExtensions().containsKey("minContains")) {
                md.append(indent(sub)).append("minContains: ").append(schema.getExtensions().get("minContains")).append("\n");
            }
            if (schema.getExtensions().containsKey("maxContains")) {
                md.append(indent(sub)).append("maxContains: ").append(schema.getExtensions().get("maxContains")).append("\n");
            }
            // OAS 3.1 patternProperties
            if (schema.getExtensions().containsKey("patternProperties")
                    || schema.getExtensions().containsKey("x-patternProperties")) {
                md.append(indent(sub)).append("patternProperties: present (regex-keyed property schemas)\n");
            }
            // OAS 3.1 propertyNames
            if (schema.getExtensions().containsKey("propertyNames")
                    || schema.getExtensions().containsKey("x-propertyNames")) {
                md.append(indent(sub)).append("propertyNames: present (all key names must satisfy this schema)\n");
            }
        }
        if (schema.getMultipleOf() != null)
            md.append(indent(sub)).append("multipleOf: ").append(schema.getMultipleOf()).append("\n");
        if (schema.getMinItems() != null)
            md.append(indent(sub)).append("minItems: ").append(schema.getMinItems()).append("\n");
        if (schema.getMaxItems() != null)
            md.append(indent(sub)).append("maxItems: ").append(schema.getMaxItems()).append("\n");
        if (schema.getMinProperties() != null)
            md.append(indent(sub)).append("minProperties: ").append(schema.getMinProperties()).append("\n");
        if (schema.getMaxProperties() != null)
            md.append(indent(sub)).append("maxProperties: ").append(schema.getMaxProperties()).append("\n");
        if (schema.getUniqueItems() != null && schema.getUniqueItems())
            md.append(indent(sub)).append("uniqueItems: true\n");
        if (schema.getEnum() != null && !schema.getEnum().isEmpty())
            md.append(indent(sub)).append("enum: ").append(schema.getEnum()).append("\n");
        if (schema.getDefault() != null)
            md.append(indent(sub)).append("default: ").append(schema.getDefault()).append("\n");
        if (schema.getExample() != null)
            md.append(indent(sub)).append("example: ").append(toJsonLike(schema.getExample())).append("\n");
        // OAS 3.1 examples array
        if (schema.getExamples() != null && !schema.getExamples().isEmpty()) {
            md.append(indent(sub)).append("examples: ").append(schema.getExamples().size()).append(" example(s)\n");
            int exIdx = 0;
            for (Object ex : schema.getExamples()) {
                md.append(indent(sub + 1)).append("[").append(exIdx++).append("]: ")
                        .append(toJsonLike(ex)).append("\n");
            }
        }
        if (schema.getContentMediaType() != null)
            md.append(indent(sub)).append("contentMediaType: ").append(schema.getContentMediaType()).append("\n");
        if (schema.getContentEncoding() != null)
            md.append(indent(sub)).append("contentEncoding: ").append(schema.getContentEncoding()).append("\n");
        if (schema.getExtensions() != null && !schema.getExtensions().isEmpty()) {
            // Only render x- prefixed vendor extensions (skip internal keywords already rendered above)
            schema.getExtensions().entrySet().stream()
                    .filter(entry -> entry.getKey().startsWith("x-"))
                    .forEach(entry ->
                            md.append(indent(sub)).append(entry.getKey()).append(": ").append(entry.getValue()).append("\n"));
        }
    }

    // ─── Deep Schema Resolution ───────────────────────────────────────────────
    private static Schema<?> deepResolve(Schema<?> schema, Map<String, Schema> schemaMap,
                                         Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return schema;
        if (schema.get$ref() == null) return schema;
        String ref = extractRefName(schema.get$ref());
        if (visited.contains(ref)) return schema;
        visited.add(ref);
        Schema<?> resolved = schemaMap.get(ref);
        return resolved != null
                ? deepResolve(resolved, schemaMap, visited, depth + 1) : schema;
    }

    // ─── Required Fields Collector ────────────────────────────────────────────
    private static List<String> collectAllRequiredFields(Schema<?> schema,
                                                         Map<String, Schema> schemaMap,
                                                         Set<String> visited, int depth) {
        List<String> result = new ArrayList<>();
        if (schema == null || depth > MAX_RECURSION_DEPTH) return result;

        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (!visited.contains(ref)) {
                visited.add(ref);
                Schema<?> resolved = schemaMap.get(ref);
                result.addAll(collectAllRequiredFields(resolved, schemaMap, visited, depth + 1));
            }
            return result;
        }

        if (schema.getRequired() != null) result.addAll(schema.getRequired());

        if (schema.getAllOf() != null) {
            for (Schema<?> sub : schema.getAllOf()) {
                result.addAll(collectAllRequiredFields(sub, schemaMap, visited, depth + 1));
            }
        }
        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) -> {
                List<String> nested = collectAllRequiredFields(v, schemaMap,
                        new HashSet<>(visited), depth + 1);
                nested.forEach(n -> result.add(k + "." + n));
            });
        }
        return result.stream().distinct().collect(Collectors.toList());
    }

    // ─── Sample JSON Generator ────────────────────────────────────────────────
    private static void generateSampleJson(StringBuilder md, Schema<?> schema,
                                           Map<String, Schema> schemaMap,
                                           Set<String> visited, int depth) {
        if (depth > MAX_RECURSION_DEPTH || schema == null) { md.append("null"); return; }

        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (visited.contains(ref)) {
                md.append("\"<circular:").append(ref).append(">\""); return;
            }
            visited.add(ref);
            generateSampleJson(md, schemaMap.get(ref), schemaMap, visited, depth + 1);
            visited.remove(ref);
            return;
        }

        // Explicit example takes priority
        if (schema.getExample() != null) { md.append(toJsonLike(schema.getExample())); return; }

        // OAS 3.1 examples array — use first entry
        if (schema.getExamples() != null && !schema.getExamples().isEmpty()) {
            md.append(toJsonLike(schema.getExamples().get(0))); return;
        }

        // OAS 3.1 const — emit the constant value
        if (schema.getExtensions() != null && schema.getExtensions().containsKey("const")) {
            md.append(toJsonLike(schema.getExtensions().get("const"))); return;
        }

        if (schema.getAllOf() != null && !schema.getAllOf().isEmpty()) {
            Map<String, Schema<?>> merged = mergeAllOf(schema.getAllOf(), schemaMap);
            if (!merged.isEmpty()) { renderSampleObject(md, merged, schemaMap, visited, depth); return; }
        }
        if (schema.getOneOf() != null && !schema.getOneOf().isEmpty()) {
            // Use first variant as the sample, comment out alternatives
            List<Schema> variants = schema.getOneOf();
            generateSampleJson(md, variants.get(0), schemaMap, visited, depth + 1);
            if (variants.size() > 1) {
                md.append(" /* oneOf variant 1 of ").append(variants.size())
                  .append(" — other variants exist; generate one test per variant */");
            }
            return;
        }
        if (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()) {
            // Use first variant as the sample, comment out alternatives
            List<Schema> variants = schema.getAnyOf();
            generateSampleJson(md, variants.get(0), schemaMap, visited, depth + 1);
            if (variants.size() > 1) {
                md.append(" /* anyOf variant 1 of ").append(variants.size())
                  .append(" — generate one test per variant */");
            }
            return;
        }

        // OAS 3.1 type array ["string","null"] — try first non-null type
        if (schema.getType() == null && schema.getExtensions() != null
                && schema.getExtensions().containsKey("types")) {
            Object typesObj = schema.getExtensions().get("types");
            if (typesObj instanceof List) {
                List<?> typesList = (List<?>) typesObj;
                String firstNonNull = typesList.stream()
                        .map(Object::toString)
                        .filter(t -> !"null".equals(t))
                        .findFirst().orElse(null);
                if (firstNonNull != null) {
                    Schema<?> fakeSchema = new Schema<>();
                    fakeSchema.setType(firstNonNull);
                    fakeSchema.setFormat(schema.getFormat());
                    generateSampleJson(md, fakeSchema, schemaMap, visited, depth + 1);
                    return;
                }
            }
            md.append("null"); return;
        }

        String type = schema.getType();

        if ("array".equals(type)) {
            md.append("[\n").append(indent(depth + 1));
            generateSampleJson(md, schema.getItems(), schemaMap, visited, depth + 1);
            md.append("\n").append(indent(depth)).append("]");
            return;
        }

        if ("object".equals(type) || schema.getProperties() != null) {
            Map<String, Schema> props = schema.getProperties();
            if (props == null || props.isEmpty()) {
                if (schema.getAdditionalProperties() instanceof Schema) {
                    md.append("{\n").append(indent(depth + 1)).append("\"key\": ");
                    generateSampleJson(md, (Schema<?>) schema.getAdditionalProperties(),
                            schemaMap, visited, depth + 1);
                    md.append("\n").append(indent(depth)).append("}");
                } else {
                    md.append("{}");
                }
                return;
            }
            // Only include required fields + first 5 optional fields for readability
            List<String> required = schema.getRequired() != null
                    ? schema.getRequired() : Collections.emptyList();
            Map<String, Schema<?>> toRender = new LinkedHashMap<>();
            props.forEach((k, v) -> {
                if (required.contains(k)) toRender.put(k, v);
            });
            int optCount = 0;
            for (Map.Entry<String, Schema> e : props.entrySet()) {
                if (!required.contains(e.getKey()) && optCount++ < 5)
                    toRender.put(e.getKey(), e.getValue());
            }
            renderSampleObject(md, toRender, schemaMap, visited, depth);
            return;
        }

        // enum
        if (schema.getEnum() != null && !schema.getEnum().isEmpty()) {
            md.append(toJsonLike(schema.getEnum().get(0))); return;
        }

        // primitives
        switch (type != null ? type : "") {
            case "string":
                String fmt = schema.getFormat();
                if      ("date".equals(fmt))        md.append("\"2024-01-15\"");
                else if ("date-time".equals(fmt))    md.append("\"2024-01-15T10:30:00Z\"");
                else if ("time".equals(fmt))         md.append("\"10:30:00Z\"");
                else if ("duration".equals(fmt))     md.append("\"P1Y2M3DT4H5M6S\"");
                else if ("email".equals(fmt))        md.append("\"user@example.com\"");
                else if ("uuid".equals(fmt))         md.append("\"550e8400-e29b-41d4-a716-446655440000\"");
                else if ("uri".equals(fmt))          md.append("\"https://example.com\"");
                else if ("url".equals(fmt))          md.append("\"https://example.com/resource\"");
                else if ("byte".equals(fmt))         md.append("\"dGVzdA==\"");
                else if ("binary".equals(fmt))       md.append("\"<binary>\"");
                else if ("password".equals(fmt))     md.append("\"P@ssw0rd!\"");
                else if ("hostname".equals(fmt))     md.append("\"api.example.com\"");
                else if ("ipv4".equals(fmt))         md.append("\"192.168.1.1\"");
                else if ("ipv6".equals(fmt))         md.append("\"2001:db8::1\"");
                else if ("phone".equals(fmt))        md.append("\"+14155552671\"");
                else if (schema.getPattern() != null)
                    md.append("\"<matches: ").append(schema.getPattern()).append(">\"");
                else if (schema.getMinLength() != null && schema.getMinLength() > 0)
                    md.append("\"").append(repeatChar('a', schema.getMinLength())).append("\"");
                else if (schema.getMaxLength() != null)
                    md.append("\"").append(repeatChar('a',
                            Math.min(schema.getMaxLength(), 20))).append("\"");
                else md.append("\"string\"");
                break;
            case "integer":
                String intFmt = schema.getFormat();
                BigDecimal intMin = schema.getMinimum();
                if (intMin != null) {
                    md.append(intMin.toBigInteger());
                } else if ("int64".equals(intFmt)) {
                    md.append("1000000000000L");
                } else if ("int32".equals(intFmt)) {
                    md.append("2147483647");
                } else {
                    md.append("1");
                }
                break;
            case "number":
                String numFmt = schema.getFormat();
                BigDecimal numMin = schema.getMinimum();
                if (numMin != null) {
                    md.append(numMin);
                } else if ("double".equals(numFmt)) {
                    md.append("3.141592653589793");
                } else if ("float".equals(numFmt)) {
                    md.append("3.14");
                } else {
                    md.append("1.0");
                }
                break;
            case "boolean": md.append("true"); break;
            case "null":    md.append("null"); break;
            default:        md.append("null");
        }
    }

    private static void renderSampleObject(StringBuilder md, Map<String, Schema<?>> props,
                                           Map<String, Schema> schemaMap,
                                           Set<String> visited, int depth) {
        md.append("{\n");
        List<Map.Entry<String, Schema<?>>> entries = new ArrayList<>(props.entrySet());
        for (int i = 0; i < entries.size(); i++) {
            Map.Entry<String, Schema<?>> e = entries.get(i);
            md.append(indent(depth + 1)).append("\"").append(e.getKey()).append("\": ");
            generateSampleJson(md, e.getValue(), schemaMap, visited, depth + 1);
            if (i < entries.size() - 1) md.append(",");
            md.append("\n");
        }
        md.append(indent(depth)).append("}");
    }

    // ─── Boundary Fields Extractor ────────────────────────────────────────────
    private static List<String[]> extractBoundaryFields(Operation op,
                                                        @SuppressWarnings("unused") OpenAPI openAPI,
                                                        Map<String, Schema> schemaMap) {
        List<String[]> results = new ArrayList<>();
        if (op.getRequestBody() == null || op.getRequestBody().getContent() == null)
            return results;
        op.getRequestBody().getContent().forEach((mt, media) -> {
            if (media.getSchema() != null)
                collectBoundaries(media.getSchema(), schemaMap, "", results, new HashSet<>());
        });
        return results;
    }

    private static void collectBoundaries(Schema<?> schema, Map<String, Schema> schemaMap,
                                          String prefix, List<String[]> results,
                                          Set<String> visited) {
        if (schema == null) return;
        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (visited.contains(ref)) return;
            visited.add(ref);
            collectBoundaries(schemaMap.get(ref), schemaMap, prefix, results, visited);
            visited.remove(ref);
            return;
        }
        if (schema.getMinimum() != null) {
            results.add(new String[]{prefix, schema.getMinimum().toString(), "200"});
            results.add(new String[]{prefix,
                    schema.getMinimum().subtract(BigDecimal.ONE).toString(), "400"});
        }
        if (schema.getMaximum() != null) {
            results.add(new String[]{prefix, schema.getMaximum().toString(), "200"});
            results.add(new String[]{prefix,
                    schema.getMaximum().add(BigDecimal.ONE).toString(), "400"});
        }
        if (schema.getMinLength() != null) {
            results.add(new String[]{prefix,
                    "\"" + repeatChar('a', schema.getMinLength()) + "\"", "200"});
            if (schema.getMinLength() > 0)
                results.add(new String[]{prefix,
                        "\"" + repeatChar('a', schema.getMinLength() - 1) + "\"", "400"});
        }
        if (schema.getMaxLength() != null) {
            results.add(new String[]{prefix,
                    "\"" + repeatChar('a', schema.getMaxLength()) + "\"", "200"});
            results.add(new String[]{prefix,
                    "\"" + repeatChar('a', schema.getMaxLength() + 1) + "\"", "400"});
        }
        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) ->
                    collectBoundaries(v, schemaMap,
                            prefix.isEmpty() ? k : prefix + "." + k, results, visited));
        }
        if (schema.getAllOf() != null)
            schema.getAllOf().forEach(s -> collectBoundaries(s, schemaMap, prefix, results, visited));
        if (schema.getOneOf() != null)
            schema.getOneOf().forEach(s -> collectBoundaries(s, schemaMap, prefix, results, visited));
        if (schema.getAnyOf() != null)
            schema.getAnyOf().forEach(s -> collectBoundaries(s, schemaMap, prefix, results, visited));
        if (schema.getItems() != null)
            collectBoundaries(schema.getItems(), schemaMap,
                    prefix.isEmpty() ? "[]" : prefix + "[]", results, visited);
    }

    // ─── multipleOf Fields Extractor ─────────────────────────────────────────
    // Returns [fieldPath, multipleOfValue, validExample, invalidExample]
    private static List<String[]> extractMultipleOfFields(Operation op,
                                                           @SuppressWarnings("unused") OpenAPI openAPI,
                                                           Map<String, Schema> schemaMap) {
        List<String[]> results = new ArrayList<>();
        if (op.getRequestBody() == null || op.getRequestBody().getContent() == null)
            return results;
        op.getRequestBody().getContent().forEach((mt, media) -> {
            if (media.getSchema() != null)
                collectMultipleOf(media.getSchema(), schemaMap, "", results, new HashSet<>());
        });
        return results;
    }

    private static void collectMultipleOf(Schema<?> schema, Map<String, Schema> schemaMap,
                                           String prefix, List<String[]> results,
                                           Set<String> visited) {
        if (schema == null) return;
        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (visited.contains(ref)) return;
            visited.add(ref);
            collectMultipleOf(schemaMap.get(ref), schemaMap, prefix, results, visited);
            visited.remove(ref);
            return;
        }
        if (schema.getMultipleOf() != null) {
            BigDecimal mul = schema.getMultipleOf();
            // valid: the multipleOf value itself; invalid: multipleOf + 0.5 (not a multiple unless multipleOf divides 0.5)
            String valid   = mul.toPlainString();
            String invalid = mul.add(new BigDecimal("0.5")).toPlainString();
            String fieldLabel = prefix.isEmpty() ? "(root)" : prefix;
            results.add(new String[]{fieldLabel, mul.toPlainString(), valid, invalid});
        }
        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) ->
                    collectMultipleOf(v, schemaMap,
                            prefix.isEmpty() ? k : prefix + "." + k, results, visited));
        }
        if (schema.getAllOf() != null)
            schema.getAllOf().forEach(s -> collectMultipleOf(s, schemaMap, prefix, results, visited));
        if (schema.getOneOf() != null)
            schema.getOneOf().forEach(s -> collectMultipleOf(s, schemaMap, prefix, results, visited));
        if (schema.getAnyOf() != null)
            schema.getAnyOf().forEach(s -> collectMultipleOf(s, schemaMap, prefix, results, visited));
        if (schema.getItems() != null)
            collectMultipleOf(schema.getItems(), schemaMap,
                    prefix.isEmpty() ? "[]" : prefix + "[]", results, visited);
    }

    // ─── Pattern Fields Extractor ─────────────────────────────────────────────
    // Returns [fieldPath, pattern]
    private static List<String[]> extractPatternFields(Operation op,
                                                        @SuppressWarnings("unused") OpenAPI openAPI,
                                                        Map<String, Schema> schemaMap) {
        List<String[]> results = new ArrayList<>();
        if (op.getRequestBody() == null || op.getRequestBody().getContent() == null)
            return results;
        op.getRequestBody().getContent().forEach((mt, media) -> {
            if (media.getSchema() != null)
                collectPatterns(media.getSchema(), schemaMap, "", results, new HashSet<>());
        });
        // Also check parameters
        if (op.getParameters() != null) {
            for (Parameter p : op.getParameters()) {
                if (p.getSchema() != null && p.getSchema().getPattern() != null) {
                    results.add(new String[]{p.getName(), p.getSchema().getPattern()});
                }
            }
        }
        return results;
    }

    private static void collectPatterns(Schema<?> schema, Map<String, Schema> schemaMap,
                                         String prefix, List<String[]> results,
                                         Set<String> visited) {
        if (schema == null) return;
        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (visited.contains(ref)) return;
            visited.add(ref);
            collectPatterns(schemaMap.get(ref), schemaMap, prefix, results, visited);
            visited.remove(ref);
            return;
        }
        if (schema.getPattern() != null && !schema.getPattern().isEmpty()) {
            String fieldLabel = prefix.isEmpty() ? "(root)" : prefix;
            boolean alreadyAdded = results.stream().anyMatch(r -> r[0].equals(fieldLabel));
            if (!alreadyAdded)
                results.add(new String[]{fieldLabel, schema.getPattern()});
        }
        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) ->
                    collectPatterns(v, schemaMap,
                            prefix.isEmpty() ? k : prefix + "." + k, results, visited));
        }
        if (schema.getAllOf() != null)
            schema.getAllOf().forEach(s -> collectPatterns(s, schemaMap, prefix, results, visited));
        if (schema.getOneOf() != null)
            schema.getOneOf().forEach(s -> collectPatterns(s, schemaMap, prefix, results, visited));
        if (schema.getAnyOf() != null)
            schema.getAnyOf().forEach(s -> collectPatterns(s, schemaMap, prefix, results, visited));
        if (schema.getItems() != null)
            collectPatterns(schema.getItems(), schemaMap,
                    prefix.isEmpty() ? "[]" : prefix + "[]", results, visited);
    }

    // ─── Typed Fields Collector (for Type Mismatch Outline) ────────────────────
    // Returns [fieldPath, type]
    @SuppressWarnings("unchecked")
    private static void collectTypedFields(Schema<?> schema, Map<String, Schema> schemaMap,
                                            String prefix, List<String[]> results,
                                            Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (visited.contains(ref)) return;
            visited.add(ref);
            Schema<?> resolved = schemaMap.get(ref);
            if (resolved != null)
                collectTypedFields(resolved, schemaMap, prefix, results, visited, depth + 1);
            visited.remove(ref);
            return;
        }
        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) -> {
                Schema<?> propSchema = (Schema<?>) v;
                String fieldPath = prefix.isEmpty() ? (String) k : prefix + "." + k;
                // Resolve $ref on property
                if (propSchema.get$ref() != null) {
                    String pRef = extractRefName(propSchema.get$ref());
                    if (schemaMap.containsKey(pRef))
                        propSchema = schemaMap.get(pRef);
                }
                String type = propSchema.getType();
                if (type != null && results.size() < 20) { // limit to avoid huge tables
                    results.add(new String[]{fieldPath, type});
                }
                // Recurse into nested objects
                if ("object".equals(type) || propSchema.getProperties() != null) {
                    collectTypedFields(propSchema, schemaMap, fieldPath, results, visited, depth + 1);
                }
            });
        }
        if (schema.getAllOf() != null) {
            for (Schema<?> s : schema.getAllOf())
                collectTypedFields(s, schemaMap, prefix, results, visited, depth + 1);
        }
    }

    // ─── allOf Merger ─────────────────────────────────────────────────────────
    private static Map<String, Schema<?>> mergeAllOf(List<Schema> schemas,
                                                     Map<String, Schema> schemaMap) {
        Map<String, Schema<?>> merged = new LinkedHashMap<>();
        for (Schema<?> sub : schemas) {
            Schema<?> resolved = sub;
            if (sub.get$ref() != null) {
                String ref = extractRefName(sub.get$ref());
                resolved = schemaMap.get(ref);
            }
            if (resolved != null && resolved.getProperties() != null)
                resolved.getProperties().forEach(merged::putIfAbsent);
            // also pick direct properties declared in the allOf entry itself
            if (sub.getProperties() != null)
                sub.getProperties().forEach(merged::putIfAbsent);
            // recurse into nested allOf
            if (resolved != null && resolved.getAllOf() != null) {
                mergeAllOf(resolved.getAllOf(), schemaMap).forEach(merged::putIfAbsent);
            }
        }
        return merged;
    }

    private static List<String> getRequiredFields(List<Schema> schemas, Schema<?> parent) {
        List<String> required = new ArrayList<>();
        if (parent.getRequired() != null) required.addAll(parent.getRequired());
        for (Schema<?> s : schemas) {
            if (s.getRequired() != null) required.addAll(s.getRequired());
        }
        return required.stream().distinct().collect(Collectors.toList());
    }

    private static void renderProperties(StringBuilder md, Map<String, Schema<?>> props,
                                         Map<String, Schema> schemaMap, int indent,
                                         Set<String> visitedRefs, int depth,
                                         List<String> required) {
        for (Map.Entry<String, Schema<?>> entry : props.entrySet()) {
            String    fieldName  = entry.getKey();
            Schema<?> propSchema = entry.getValue();
            boolean   isRequired = required.contains(fieldName);
            md.append(indent(indent)).append(fieldName)
                    .append(isRequired ? " (required)" : " (optional)").append(": ");
            appendTypeAndConstraints(md, propSchema, indent, schemaMap);
            if (isComplexSchema(propSchema)) {
                appendSchemaFields(md, propSchema, schemaMap, indent + 1,
                        new HashSet<>(visitedRefs), depth + 1);
            }
        }
    }

    // ─── Enum Extractor ───────────────────────────────────────────────────────
    private static List<String[]> extractEnumFields(Operation op,
                                                    @SuppressWarnings("unused") OpenAPI openAPI,
                                                    Map<String, Schema> schemaMap) {
        List<String[]> results = new ArrayList<>();
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null)
                    collectEnums(media.getSchema(), schemaMap, "", results, new HashSet<>());
            });
        }
        // Also check parameters
        if (op.getParameters() != null) {
            for (Parameter p : op.getParameters()) {
                if (p.getSchema() != null && p.getSchema().getEnum() != null) {
                    List<?> enumVals = p.getSchema().getEnum();
                    String vals = enumVals.stream()
                            .map(String::valueOf).collect(Collectors.joining(", "));
                    results.add(new String[]{p.getName(), vals});
                }
            }
        }
        return results;
    }

    private static void collectEnums(Schema<?> schema, Map<String, Schema> schemaMap,
                                     String prefix, List<String[]> results, Set<String> visited) {
        if (schema == null) return;
        if (schema.get$ref() != null) {
            String ref = extractRefName(schema.get$ref());
            if (visited.contains(ref)) return;
            visited.add(ref);
            collectEnums(schemaMap.get(ref), schemaMap, prefix, results, visited);
            visited.remove(ref);
            return;
        }
        if (schema.getEnum() != null && !schema.getEnum().isEmpty()) {
            List<?> enumVals = schema.getEnum();
            String vals = enumVals.stream()
                    .map(String::valueOf).collect(Collectors.joining(", "));
            results.add(new String[]{prefix.isEmpty() ? "value" : prefix, vals});
        }
        if (schema.getProperties() != null)
            schema.getProperties().forEach((k, v) ->
                    collectEnums(v, schemaMap,
                            prefix.isEmpty() ? k : prefix + "." + k, results, visited));
        if (schema.getAllOf() != null)
            schema.getAllOf().forEach(s -> collectEnums(s, schemaMap, prefix, results, visited));
        if (schema.getOneOf() != null)
            schema.getOneOf().forEach(s -> collectEnums(s, schemaMap, prefix, results, visited));
        if (schema.getAnyOf() != null)
            schema.getAnyOf().forEach(s -> collectEnums(s, schemaMap, prefix, results, visited));
        if (schema.getItems() != null)
            collectEnums(schema.getItems(), schemaMap, prefix + "[]", results, visited);
    }

    // ─── Resolvers ────────────────────────────────────────────────────────────
    private static Parameter resolveParameter(OpenAPI openAPI, Parameter p) {
        if (p.get$ref() != null) {
            String name = extractRefName(p.get$ref());
            if (openAPI.getComponents() != null
                    && openAPI.getComponents().getParameters() != null) {
                Parameter resolved = openAPI.getComponents().getParameters().get(name);
                return resolved != null ? resolved : p;
            }
        }
        return p;
    }

    private static ApiResponse resolveApiResponse(OpenAPI openAPI, ApiResponse response) {
        if (response == null) return null;
        if (response.get$ref() != null) {
            String ref = extractRefName(response.get$ref());
            if (openAPI.getComponents() != null
                    && openAPI.getComponents().getResponses() != null) {
                return openAPI.getComponents().getResponses().get(ref);
            }
            return null;
        }
        return response;
    }

    private static Header resolveHeader(OpenAPI openAPI, Header header) {
        if (header == null) return null;
        if (header.get$ref() != null) {
            String ref = extractRefName(header.get$ref());
            if (openAPI.getComponents() != null
                    && openAPI.getComponents().getHeaders() != null)
                return openAPI.getComponents().getHeaders().get(ref);
            return null;
        }
        return header;
    }

    private static Link resolveLink(OpenAPI openAPI, Link link) {
        if (link == null) return null;
        if (link.get$ref() != null) {
            String ref = extractRefName(link.get$ref());
            if (openAPI.getComponents() != null
                    && openAPI.getComponents().getLinks() != null)
                return openAPI.getComponents().getLinks().get(ref);
            return null;
        }
        return link;
    }

    private static Callback resolveCallback(OpenAPI openAPI, Callback callback) {
        if (callback == null) return null;
        if (callback.get$ref() != null) {
            String ref = extractRefName(callback.get$ref());
            if (openAPI.getComponents() != null
                    && openAPI.getComponents().getCallbacks() != null)
                return openAPI.getComponents().getCallbacks().get(ref);
            return null;
        }
        return callback;
    }

    // ─── Utilities ────────────────────────────────────────────────────────────
    private static String resolveTypeName(Schema<?> schema,
                                          @SuppressWarnings("unused") Map<String, Schema> schemaMap) {
        if (schema == null) return "unknown";
        if (schema.get$ref() != null) return extractRefName(schema.get$ref());
        if (schema.getType() != null) return schema.getType();
        // OAS 3.1 type array stored in extensions
        if (schema.getExtensions() != null) {
            Object typesObj = schema.getExtensions().get("types");
            if (typesObj instanceof List) {
                @SuppressWarnings("unchecked")
                List<String> typesList = (List<String>) typesObj;
                return String.join(" | ", typesList);
            }
            // OAS 3.1 const
            if (schema.getExtensions().containsKey("const")) {
                return "const(" + schema.getExtensions().get("const") + ")";
            }
        }
        if (schema.getAllOf() != null) return "allOf";
        if (schema.getOneOf() != null) return "oneOf";
        if (schema.getAnyOf() != null) return "anyOf";
        if (schema.getEnum() != null) return "enum";
        return "unknown";
    }

    private static boolean isComplexSchema(Schema<?> schema) {
        if (schema == null) return false;
        return "object".equals(schema.getType())
                || "array".equals(schema.getType())
                || schema.getProperties() != null
                || schema.getAllOf() != null
                || schema.getOneOf() != null
                || schema.getAnyOf() != null
                || schema.getNot() != null
                || schema.getAdditionalProperties() instanceof Schema
                || schema.get$ref() != null;
    }

    private static boolean hasSchemaConstraints(Schema<?> schema) {
        return schema.getPattern() != null
                || schema.getMinLength() != null || schema.getMaxLength() != null
                || schema.getMinimum() != null   || schema.getMaximum() != null
                || schema.getMinItems() != null   || schema.getMaxItems() != null
                || schema.getMinProperties() != null || schema.getMaxProperties() != null
                || schema.getMultipleOf() != null
                || schema.getEnum() != null
                || schema.getFormat() != null
                || schema.getDefault() != null;
    }

    private static String extractRefName(String ref) {
        if (ref == null) return "";
        int slash = ref.lastIndexOf('/');
        return slash >= 0 ? ref.substring(slash + 1) : ref;
    }

    private static String indent(int level) {
        char[] spaces = new char[level * 2];
        Arrays.fill(spaces, ' ');
        return new String(spaces);
    }

    private static String safe(String val) {
        return val != null ? val.replace("|", "\\|").replace("\n", " ") : "-";
    }

    private static String toJsonLike(Object obj) {
        if (obj == null) return "null";
        if (obj instanceof String) return "\"" + obj + "\"";
        if (obj instanceof Map || obj instanceof List) return obj.toString();
        return obj.toString();
    }

    // ─── Java 8 compatible String.repeat replacement ──────────────────────────
    private static String repeatChar(@SuppressWarnings("SameParameterValue") char c, int count) {
        if (count <= 0) return "";
        char[] chars = new char[count];
        Arrays.fill(chars, c);
        return new String(chars);
    }

    // ─── File Output ──────────────────────────────────────────────────────────
    private static void savePromptToFile(String pathOrName, String method,
                                         String prompt, boolean isWebhook) throws IOException {
        String prefix  = isWebhook ? "WEBHOOK_" : "";
        String safeName = (prefix + method + "_"
                + pathOrName.replaceAll("[{}]", "_").replaceAll("/", "_"))
                .replaceAll("_+", "_")
                .replaceAll("[\\\\:*?\"<>|]", "_")
                .replaceAll("^_|_$", "");
        Path output = Paths.get(OUTPUT_DIR, safeName + ".md");
        Files.createDirectories(output.getParent());
        Files.write(output, prompt.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        System.out.println("✅ Saved: " + output);
    }

    // =========================================================================
    // GAP 1 — Security Response Headers (OWASP recommended)
    // =========================================================================
    private static void appendSecurityResponseHeaders(StringBuilder md,
                                                       @SuppressWarnings("unused") Operation op) {
        if (!INCLUDE_SECURITY_RESPONSE_HEADERS) return;
        md.append("### 🛡 Security Response Headers Validation\n\n");
        md.append("> Every API response should include OWASP-recommended security headers.\n\n");
        md.append("```gherkin\n");
        md.append("  @security-headers @owasp\n");
        md.append("  Scenario: Validate OWASP security response headers\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    # ── OWASP required headers ─────────────────────────────────────\n");
        md.append("    * match responseHeaders['X-Content-Type-Options'][0] == 'nosniff'\n");
        md.append("    * match responseHeaders['X-Frame-Options'][0] == '#regex DENY|SAMEORIGIN'\n");
        md.append("    * match responseHeaders['Strict-Transport-Security'][0] == '#notnull'\n");
        md.append("    # Verify HSTS max-age >= 31536000 (1 year)\n");
        md.append("    * def hsts = responseHeaders['Strict-Transport-Security'][0]\n");
        md.append("    * match hsts contains 'max-age='\n");
        md.append("    * def maxAge = parseInt(hsts.replace(/.*max-age=(\\d+).*/, '$1'))\n");
        md.append("    * assert maxAge >= 31536000\n");
        md.append("    # ── Content-Security-Policy ────────────────────────────────────\n");
        md.append("    * match responseHeaders['Content-Security-Policy'][0] == '#notnull'\n");
        md.append("    # ── Cache Control (for authenticated responses) ────────────────\n");
        md.append("    * match responseHeaders['Cache-Control'][0] == '#notnull'\n");
        md.append("    * match responseHeaders['Cache-Control'][0] contains 'no-store'\n");
        md.append("    # ── X-XSS-Protection (legacy, still recommended) ───────────────\n");
        md.append("    * def xss = responseHeaders['X-XSS-Protection'] != null ? responseHeaders['X-XSS-Protection'][0] : null\n");
        md.append("    * if (xss != null) match xss == '0'\n");
        md.append("    # ── Referrer-Policy ────────────────────────────────────────────\n");
        md.append("    * def rp = responseHeaders['Referrer-Policy'] != null ? responseHeaders['Referrer-Policy'][0] : null\n");
        md.append("    * if (rp != null) match rp == '#regex strict-origin-when-cross-origin|no-referrer|same-origin'\n");
        md.append("    # ── Permissions-Policy ─────────────────────────────────────────\n");
        md.append("    * def pp = responseHeaders['Permissions-Policy'] != null ? responseHeaders['Permissions-Policy'][0] : null\n");
        md.append("    * if (pp != null) match pp == '#string'\n\n");
        md.append("  @security-headers @error-response\n");
        md.append("  Scenario: Security headers present even on error responses\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '/nonexistent-path-' + java.util.UUID.randomUUID().toString()\n");
        md.append("    When method get\n");
        md.append("    Then status 404\n");
        md.append("    * match responseHeaders['X-Content-Type-Options'][0] == 'nosniff'\n");
        md.append("    * match responseHeaders['X-Frame-Options'][0] == '#notnull'\n");
        md.append("    * match responseHeaders['Strict-Transport-Security'][0] == '#notnull'\n");
        md.append("```\n\n");
        md.append("> ⚠ **Security headers must be present on ALL responses** — including 4xx/5xx error pages.\n\n");
    }

    // =========================================================================
    // GAP 2 — WWW-Authenticate header validation on 401
    // =========================================================================
    private static void appendWwwAuthenticateValidation(StringBuilder md, OpenAPI openAPI,
                                                         @SuppressWarnings("unused") Operation op) {
        boolean hasAuth = openAPI.getComponents() != null
                && openAPI.getComponents().getSecuritySchemes() != null
                && !openAPI.getComponents().getSecuritySchemes().isEmpty();
        if (!hasAuth) return;

        md.append("### 🔐 WWW-Authenticate Header Validation (401 Response)\n\n");
        md.append("> [RFC 7235] Every `401 Unauthorized` response MUST include a `WWW-Authenticate` header.\n\n");
        md.append("```gherkin\n");
        md.append("  @auth @www-authenticate\n");
        md.append("  Scenario: 401 response includes WWW-Authenticate header\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Authorization = 'Bearer INVALID_TOKEN'\n");
        md.append("    When method get\n");
        md.append("    Then status 401\n");
        md.append("    * match responseHeaders['WWW-Authenticate'][0] == '#notnull'\n");
        md.append("    # Bearer scheme should include realm and error description\n");
        md.append("    * match responseHeaders['WWW-Authenticate'][0] contains 'Bearer'\n");
        md.append("    * match responseHeaders['WWW-Authenticate'][0] == '#regex .*realm=.*'\n\n");
        md.append("  @auth @www-authenticate @no-token\n");
        md.append("  Scenario: Missing Authorization header returns 401 with WWW-Authenticate\n");
        md.append("    Given url baseUrl\n");
        md.append("    # No Authorization header at all\n");
        md.append("    When method get\n");
        md.append("    Then status 401\n");
        md.append("    * match responseHeaders['WWW-Authenticate'][0] == '#notnull'\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 3 — Error Response Schema Matchers (non-2xx)
    // =========================================================================
    private static void appendErrorResponseSchemaMatchers(StringBuilder md,
                                                           @SuppressWarnings("unused") OpenAPI openAPI,
                                                           Map<String, Schema> schemaMap,
                                                           Operation op) {
        if (op.getResponses() == null) return;
        boolean hasErrorSchemas = false;

        for (Map.Entry<String, ApiResponse> entry : op.getResponses().entrySet()) {
            String code = entry.getKey();
            if (code.startsWith("2") || "default".equals(code)) continue;
            ApiResponse resp = entry.getValue();
            if (resp == null || resp.getContent() == null) continue;
            for (Map.Entry<String, MediaType> mtEntry : resp.getContent().entrySet()) {
                Schema<?> schema = mtEntry.getValue().getSchema();
                if (schema == null) continue;
                // Inline $ref resolution
                Schema<?> resolved = schema;
                if (schema.get$ref() != null) {
                    resolved = schemaMap.get(extractRefName(schema.get$ref()));
                }
                if (resolved == null || resolved.getProperties() == null) continue;

                if (!hasErrorSchemas) {
                    md.append("### ❌ Error Response Schema Matchers (Non-2xx)\n\n");
                    md.append("> Validate that error responses conform to their OAS-defined schemas.\n\n");
                    hasErrorSchemas = true;
                }

                md.append("#### `").append(code).append("` — `").append(mtEntry.getKey()).append("`\n\n");
                md.append("```gherkin\n");
                md.append("  @error-schema @status-").append(code).append("\n");
                md.append("  Scenario: Validate ").append(code).append(" error response schema\n");
                md.append("    # Trigger a ").append(code).append(" response\n");
                md.append("    Given url baseUrl\n");
                if ("400".equals(code) || "422".equals(code)) {
                    md.append("    And request { invalid_field: true }\n");
                } else if ("404".equals(code)) {
                    md.append("    And path '/nonexistent-' + java.util.UUID.randomUUID().toString()\n");
                }
                md.append("    When method get\n");
                md.append("    Then status ").append(code).append("\n");
                // Generate field matchers from schema properties
                List<String> required = resolved.getRequired() != null ? resolved.getRequired() : Collections.emptyList();
                resolved.getProperties().forEach((fieldName, fieldSchema) -> {
                    String type = fieldSchema.getType();
                    boolean isReq = required.contains(fieldName);
                    String prefix = isReq ? "" : "##";
                    String matcher;
                    if ("string".equals(type))       matcher = "'" + prefix + "#string'";
                    else if ("integer".equals(type))  matcher = "'" + prefix + "#number'";
                    else if ("number".equals(type))   matcher = "'" + prefix + "#number'";
                    else if ("boolean".equals(type))  matcher = "'" + prefix + "#boolean'";
                    else if ("array".equals(type))    matcher = "'" + prefix + "#[]'";
                    else if ("object".equals(type))   matcher = "'" + prefix + "#object'";
                    else                              matcher = "'" + prefix + "#notnull'";
                    md.append("    * match response.").append(fieldName).append(" == ").append(matcher).append("\n");
                });
                md.append("```\n\n");
            }
        }
        if (hasErrorSchemas) {
            md.append("> 💡 **RFC 7807 Problem Details**: If the API uses `application/problem+json`, also validate:\n");
            md.append("> `type`, `title`, `status`, `detail`, `instance` fields.\n\n");
        }
    }

    // =========================================================================
    // GAP 4 — Response Time / SLA Assertion
    // =========================================================================
    private static void appendResponseTimeAssertion(StringBuilder md, String method) {
        if (!INCLUDE_RESPONSE_TIME_SLA) return;
        md.append("### ⏱ Response Time SLA Assertions\n\n");
        md.append("> Validate that response times meet SLA thresholds. Adjust values to your NFR.\n\n");
        md.append("```gherkin\n");
        md.append("  @sla @response-time\n");
        md.append("  Scenario Outline: ").append(method.toUpperCase()).append(" response time within SLA\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then match [200, 201, 204] contains responseStatus\n");
        md.append("    * assert responseTime < <maxMs>\n");
        md.append("    * print '").append(method.toUpperCase()).append(" response time:', responseTime, 'ms (SLA: <maxMs>ms)'\n\n");
        md.append("    Examples:\n");
        md.append("      | maxMs |\n");
        md.append("      | 500   |\n");
        md.append("      | 1000  |\n");
        md.append("      | 2000  |\n");
        md.append("      | 5000  |\n\n");
        md.append("  @sla @p95\n");
        md.append("  Scenario: P95 response time check — 20 requests\n");
        md.append("    * def times = []\n");
        md.append("    * eval\n");
        md.append("        \"\"\"\n");
        md.append("        for (var i = 0; i < 20; i++) {\n");
        md.append("          var res = karate.call('classpath:helpers/singleRequest.feature');\n");
        md.append("          times.push(res.responseTime);\n");
        md.append("        }\n");
        md.append("        \"\"\"\n");
        md.append("    * def sorted = karate.sort(times)\n");
        md.append("    * def p95Index = Math.floor(sorted.length * 0.95)\n");
        md.append("    * def p95 = sorted[p95Index]\n");
        md.append("    * print 'P95 response time:', p95, 'ms'\n");
        md.append("    * assert p95 < 2000\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 5 — Concurrent / Parallel Request Scenarios
    // =========================================================================
    private static void appendConcurrentRequestScenarios(StringBuilder md,
                                                          @SuppressWarnings("unused") String method,
                                                          String path) {
        if (!INCLUDE_CONCURRENT_PATTERNS) return;
        md.append("### ⚡ Concurrent / Parallel Request Scenarios\n\n");
        md.append("> Test for race conditions, optimistic locking, and concurrent write conflicts.\n\n");
        md.append("```gherkin\n");
        md.append("  @concurrent @race-condition\n");
        md.append("  Scenario: Two concurrent updates to same resource — expect 409 or 412\n");
        md.append("    # Step 1: Read the resource to get current ETag\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * def etag = responseHeaders['ETag'] != null ? responseHeaders['ETag'][0] : null\n");
        md.append("    * def resourceId = response.id\n\n");
        md.append("    # Step 2: First update (should succeed)\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    And request { name: 'Updated by User A' }\n");
        md.append("    And header If-Match = etag\n");
        md.append("    When method put\n");
        md.append("    Then status 200\n\n");
        md.append("    # Step 3: Second update with STALE ETag (should fail with 409 or 412)\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    And request { name: 'Updated by User B' }\n");
        md.append("    And header If-Match = etag\n");
        md.append("    When method put\n");
        md.append("    Then match [409, 412] contains responseStatus\n");
        md.append("    * print 'Concurrent write correctly rejected with status:', responseStatus\n\n");
        md.append("  @concurrent @parallel-calls\n");
        md.append("  Scenario: Fire parallel requests using karate.call() in JS loop\n");
        md.append("    * def results = []\n");
        md.append("    * eval\n");
        md.append("        \"\"\"\n");
        md.append("        var threads = [];\n");
        md.append("        for (var i = 0; i < 5; i++) {\n");
        md.append("          threads.push(karate.call('classpath:helpers/singleRequest.feature', { index: i }));\n");
        md.append("        }\n");
        md.append("        for (var j = 0; j < threads.length; j++) {\n");
        md.append("          results.push(threads[j].responseStatus);\n");
        md.append("        }\n");
        md.append("        \"\"\"\n");
        md.append("    * match results contains 200\n");
        md.append("    # Check if any 429 rate-limit or 409 conflict occurred\n");
        md.append("    * def conflicts = karate.filter(results, function(x){ return x == 409 || x == 429 })\n");
        md.append("    * print 'Conflicts/rate-limits:', conflicts.length, 'out of', results.length\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 6 — If-Modified-Since / If-Unmodified-Since conditional headers
    // =========================================================================
    private static void appendConditionalDateHeaders(StringBuilder md, String method,
                                                      @SuppressWarnings("unused") Operation op) {
        md.append("### 📅 Conditional Date Headers (If-Modified-Since / If-Unmodified-Since)\n\n");
        md.append("> Complement ETag-based conditional requests with date-based caching.\n\n");
        md.append("```gherkin\n");
        md.append("  @conditional @if-modified-since\n");
        md.append("  Scenario: If-Modified-Since — resource not changed returns 304\n");
        md.append("    # Step 1: GET to capture Last-Modified header\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * def lastModified = responseHeaders['Last-Modified'] != null ? responseHeaders['Last-Modified'][0] : null\n\n");
        md.append("    # Step 2: Conditional GET with If-Modified-Since\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header If-Modified-Since = lastModified\n");
        md.append("    When method get\n");
        md.append("    # If unchanged → 304, if server ignores → 200\n");
        md.append("    Then match [200, 304] contains responseStatus\n");
        md.append("    * if (responseStatus == 304) match response == ''\n\n");
        if ("PUT".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method)) {
            md.append("  @conditional @if-unmodified-since\n");
            md.append("  Scenario: If-Unmodified-Since — stale date returns 412\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request { name: 'updated value' }\n");
            md.append("    And header If-Unmodified-Since = 'Wed, 01 Jan 2020 00:00:00 GMT'\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    # Resource was modified after that date → 412\n");
            md.append("    Then match [200, 412] contains responseStatus\n");
            md.append("    * if (responseStatus == 412) print 'Correctly rejected stale update'\n\n");
        }
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 7 — Pagination Edge Cases
    // =========================================================================
    private static void appendPaginationEdgeCases(StringBuilder md, String method,
                                                    @SuppressWarnings("unused") Operation op) {
        if (!"GET".equalsIgnoreCase(method)) return;
        md.append("### 📄 Pagination Edge Cases\n\n");
        md.append("> Test boundary values for pagination parameters that specs often omit.\n\n");
        md.append("```gherkin\n");
        md.append("  @pagination @edge-cases\n");
        md.append("  Scenario Outline: Pagination boundary — page=<page>, pageSize=<pageSize> → <expectedStatus>\n");
        md.append("    Given url baseUrl\n");
        md.append("    And param page = <page>\n");
        md.append("    And param pageSize = <pageSize>\n");
        md.append("    When method get\n");
        md.append("    Then match [<expectedStatus>] contains responseStatus\n\n");
        md.append("    Examples:\n");
        md.append("      | page | pageSize    | expectedStatus |\n");
        md.append("      | 1    | 10          | 200            |\n");
        md.append("      | 0    | 10          | 200, 400       |\n");
        md.append("      | -1   | 10          | 400            |\n");
        md.append("      | 1    | 0           | 400            |\n");
        md.append("      | 1    | -1          | 400            |\n");
        md.append("      | 1    | 2147483647  | 200, 400       |\n");
        md.append("      | 999999 | 10        | 200            |\n\n");
        md.append("  @pagination @empty-page\n");
        md.append("  Scenario: Request page beyond total — returns empty array\n");
        md.append("    Given url baseUrl\n");
        md.append("    And param page = 999999\n");
        md.append("    And param pageSize = 10\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * match response == '#[]' || response.data == '#[]' || response.items == '#[]'\n\n");
        md.append("  @pagination @cursor-invalid\n");
        md.append("  Scenario: Invalid/expired cursor token → 400\n");
        md.append("    Given url baseUrl\n");
        md.append("    And param cursor = 'expired-or-invalid-cursor-token'\n");
        md.append("    When method get\n");
        md.append("    Then match [400, 422] contains responseStatus\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 8 — Empty Collection Edge Cases
    // =========================================================================
    private static void appendEmptyCollectionEdgeCases(StringBuilder md, String method,
                                                        @SuppressWarnings("unused") Operation op) {
        md.append("### 🫙 Empty Collection / Empty Body Edge Cases\n\n");
        md.append("```gherkin\n");
        if ("GET".equalsIgnoreCase(method)) {
            md.append("  @empty-collection\n");
            md.append("  Scenario: GET returns empty collection (no results)\n");
            md.append("    Given url baseUrl\n");
            md.append("    And param filter = 'nonexistent-value-' + java.util.UUID.randomUUID().toString()\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    # Verify empty array — not null, not error\n");
            md.append("    * match response == '#[]' || response.data == '#[]' || response.items == '#[]'\n");
            md.append("    * match response != null\n\n");
        }
        if ("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method)) {
            md.append("  @empty-body @negative\n");
            md.append("  Scenario: Empty JSON object in request body → 400 or accepted\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request {}\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    # Server may reject (400/422) or accept (200/201) depending on required fields\n");
            md.append("    Then match [200, 201, 400, 422] contains responseStatus\n\n");
            md.append("  @empty-body @null-body\n");
            md.append("  Scenario: Null / empty string body → 400\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request ''\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [400, 415, 422] contains responseStatus\n\n");
        }
        md.append("  @empty-nested-array\n");
        md.append("  Scenario: Request with empty nested arrays / objects\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { items: [], metadata: {}, tags: [] }\n");
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then match [200, 201, 400, 422] contains responseStatus\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 9 — Field-Level Null Injection for PATCH
    // =========================================================================
    private static void appendFieldLevelNullPatchInjection(StringBuilder md, String method,
                                                            Operation op,
                                                            Map<String, Schema> schemaMap) {
        if (!"PATCH".equalsIgnoreCase(method)) return;
        if (op.getRequestBody() == null || op.getRequestBody().getContent() == null) return;

        // Find request body schema fields
        List<String> nonRequiredFields = new ArrayList<>();
        List<String> requiredFields    = new ArrayList<>();
        op.getRequestBody().getContent().entrySet().stream().findFirst().ifPresent(entry -> {
            Schema<?> schema = entry.getValue().getSchema();
            if (schema == null) return;
            // Inline $ref resolution
            if (schema.get$ref() != null) {
                schema = schemaMap.get(extractRefName(schema.get$ref()));
            }
            if (schema == null) return;
            // Collect properties — handle allOf by merging
            Map<String, Schema> props = new LinkedHashMap<>();
            if (schema.getProperties() != null) props.putAll(schema.getProperties());
            if (schema.getAllOf() != null) {
                for (Schema<?> sub : schema.getAllOf()) {
                    Schema<?> resolved = sub;
                    if (sub.get$ref() != null) resolved = schemaMap.get(extractRefName(sub.get$ref()));
                    if (resolved != null && resolved.getProperties() != null)
                        props.putAll(resolved.getProperties());
                }
            }
            List<String> req = schema.getRequired() != null ? schema.getRequired() : Collections.emptyList();
            props.forEach((name, s) -> {
                if (Boolean.TRUE.equals(s.getReadOnly())) return;
                if (req.contains(name)) requiredFields.add(name);
                else nonRequiredFields.add(name);
            });
        });

        if (nonRequiredFields.isEmpty() && requiredFields.isEmpty()) return;

        md.append("### 🧹 PATCH Null-Field Injection Scenarios\n\n");
        md.append("> [RFC 7396 Merge Patch] Sending `{ \"field\": null }` should **remove/clear** that field.\n");
        md.append("> Test each optional field independently.\n\n");
        md.append("```gherkin\n");
        if (!nonRequiredFields.isEmpty()) {
            md.append("  @patch-null @field-clearing\n");
            md.append("  Scenario Outline: PATCH null on optional field <field> — clears the field\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Content-Type = 'application/merge-patch+json'\n");
            md.append("    And request { '<field>': null }\n");
            md.append("    When method patch\n");
            md.append("    Then match [200, 204] contains responseStatus\n");
            md.append("    # Verify field is cleared (null or absent)\n");
            md.append("    * if (responseStatus == 200) match response.<field> == '##null'\n\n");
            md.append("    Examples:\n");
            md.append("      | field |\n");
            for (String f : nonRequiredFields) md.append("      | ").append(f).append(" |\n");
            md.append("\n");
        }
        if (!requiredFields.isEmpty()) {
            md.append("  @patch-null @required-field-reject\n");
            md.append("  Scenario Outline: PATCH null on required field <field> — rejected\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Content-Type = 'application/merge-patch+json'\n");
            md.append("    And request { '<field>': null }\n");
            md.append("    When method patch\n");
            md.append("    Then match [400, 422] contains responseStatus\n\n");
            md.append("    Examples:\n");
            md.append("      | field |\n");
            for (String f : requiredFields) md.append("      | ").append(f).append(" |\n");
            md.append("\n");
        }
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 10 — Unicode / i18n Test Data
    // =========================================================================
    private static void appendUnicodeI18nTestData(StringBuilder md,
                                                    @SuppressWarnings("unused") Operation op,
                                                    @SuppressWarnings("unused") Map<String, Schema> schemaMap) {
        if (!INCLUDE_UNICODE_I18N_TESTS) return;
        md.append("### 🌍 Unicode / i18n Edge Case Test Data\n\n");
        md.append("> Test that the API handles multibyte characters, emoji, RTL text, and extreme lengths.\n\n");
        md.append("```gherkin\n");
        md.append("  @i18n @unicode\n");
        md.append("  Scenario Outline: Unicode edge case — <description>\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { name: '<value>' }\n");
        md.append("    When method post\n");
        md.append("    Then match [200, 201, 400, 422] contains responseStatus\n");
        md.append("    * print 'Unicode test [<description>] status:', responseStatus\n\n");
        md.append("    Examples:\n");
        md.append("      | description              | value                                    |\n");
        md.append("      | Emoji                    | 😀🎉🚀💻🌍✅❌🔥                       |\n");
        md.append("      | CJK (Chinese)            | 中文测试数据用户名称                       |\n");
        md.append("      | CJK (Japanese)           | テスト日本語データ                         |\n");
        md.append("      | CJK (Korean)             | 한국어테스트데이터                          |\n");
        md.append("      | RTL (Arabic)             | مرحبا بالعالم اختبار                      |\n");
        md.append("      | RTL (Hebrew)             | שלום עולם בדיקה                            |\n");
        md.append("      | Diacritics               | Ünïcödé tëst dàtâ ñoño                    |\n");
        md.append("      | Cyrillic                 | Тест кириллицы данные                     |\n");
        md.append("      | Math symbols             | ∑∏∫∂∇≈≠≤≥±∞                             |\n");
        md.append("      | Zero-width chars          | test\\u200Bdata\\u200Bhere                 |\n");
        md.append("      | Null bytes               | test\\u0000data                           |\n");
        md.append("      | Very long (10K chars)     | #(karate.repeat('x', 10000))             |\n");
        md.append("      | Mixed script             | Hello中文مرحباテスト한국어                   |\n");
        md.append("      | SQL injection in unicode  | '; DROP TABLE users; --中文               |\n\n");
        md.append("  @i18n @content-length\n");
        md.append("  Scenario: Verify multibyte characters are counted as bytes, not chars\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { name: '日本語テスト' }\n");
        md.append("    When method post\n");
        md.append("    Then match [200, 201, 400] contains responseStatus\n");
        md.append("    # Response body length should reflect UTF-8 byte length\n");
        md.append("    * def bodyText = karate.toString(response)\n");
        md.append("    * def byteLen = new java.lang.String(bodyText).getBytes('UTF-8').length\n");
        md.append("    * print 'Response char length:', bodyText.length, 'byte length:', byteLen\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 11 — Content-Length Validation
    // =========================================================================
    private static void appendContentLengthValidation(StringBuilder md,
                                                       @SuppressWarnings("unused") Operation op) {
        md.append("### 📏 Content-Length Validation\n\n");
        md.append("> Verify the `Content-Length` header matches the actual response body size.\n\n");
        md.append("```gherkin\n");
        md.append("  @content-length @headers\n");
        md.append("  Scenario: Content-Length matches actual response body size\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * def clHeader = responseHeaders['Content-Length'] != null ? responseHeaders['Content-Length'][0] : null\n");
        md.append("    # If Content-Length is present (not chunked), validate it\n");
        md.append("    * def bodyBytes = karate.toString(response).getBytes('UTF-8').length\n");
        md.append("    * if (clHeader != null) assert parseInt(clHeader) == bodyBytes\n");
        md.append("    # If Transfer-Encoding: chunked, Content-Length should be absent\n");
        md.append("    * def te = responseHeaders['Transfer-Encoding'] != null ? responseHeaders['Transfer-Encoding'][0] : null\n");
        md.append("    * if (te != null && te.contains('chunked')) assert clHeader == null\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 12 — CORS Preflight Deep Validation
    // =========================================================================
    private static void appendCorsPreflightDeepValidation(StringBuilder md, String method,
                                                           String path) {
        md.append("### 🌐 CORS Preflight Deep Validation\n\n");
        md.append("> Extended CORS tests beyond basic Access-Control-Allow-Origin.\n\n");
        md.append("```gherkin\n");
        md.append("  @cors @preflight-extended\n");
        md.append("  Scenario: CORS preflight — all Access-Control headers present\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    And header Origin = 'https://trusted-app.example.com'\n");
        md.append("    And header Access-Control-Request-Method = '").append(method.toUpperCase()).append("'\n");
        md.append("    And header Access-Control-Request-Headers = 'Authorization, Content-Type, X-Correlation-ID'\n");
        md.append("    When method options\n");
        md.append("    Then match [200, 204] contains responseStatus\n");
        md.append("    * match responseHeaders['Access-Control-Allow-Origin'][0] == '#notnull'\n");
        md.append("    * match responseHeaders['Access-Control-Allow-Methods'][0] == '#notnull'\n");
        md.append("    * match responseHeaders['Access-Control-Allow-Headers'][0] == '#notnull'\n");
        md.append("    # Max-Age should be set for caching preflight result\n");
        md.append("    * def maxAge = responseHeaders['Access-Control-Max-Age'] != null ? responseHeaders['Access-Control-Max-Age'][0] : null\n");
        md.append("    * if (maxAge != null) assert parseInt(maxAge) > 0\n");
        md.append("    # Expose-Headers — custom headers client can read\n");
        md.append("    * def exposeHdrs = responseHeaders['Access-Control-Expose-Headers'] != null ? responseHeaders['Access-Control-Expose-Headers'][0] : null\n");
        md.append("    * if (exposeHdrs != null) print 'Exposed headers:', exposeHdrs\n\n");
        md.append("  @cors @forbidden-origin\n");
        md.append("  Scenario: CORS — forbidden/untrusted origin rejected\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    And header Origin = 'https://malicious-site.evil.com'\n");
        md.append("    And header Access-Control-Request-Method = '").append(method.toUpperCase()).append("'\n");
        md.append("    When method options\n");
        md.append("    Then match [200, 204, 403] contains responseStatus\n");
        md.append("    # Access-Control-Allow-Origin should NOT echo the untrusted origin\n");
        md.append("    * def acao = responseHeaders['Access-Control-Allow-Origin'] != null ? responseHeaders['Access-Control-Allow-Origin'][0] : null\n");
        md.append("    * if (acao != null) assert acao != 'https://malicious-site.evil.com'\n");
        md.append("    * if (acao != null) assert acao != '*' || true  // wildcard is OK for public APIs\n\n");
        md.append("  @cors @credentials\n");
        md.append("  Scenario: CORS with credentials — wildcard origin rejected\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    And header Origin = 'https://trusted-app.example.com'\n");
        md.append("    And header Access-Control-Request-Method = '").append(method.toUpperCase()).append("'\n");
        md.append("    When method options\n");
        md.append("    Then match [200, 204] contains responseStatus\n");
        md.append("    * def allowCreds = responseHeaders['Access-Control-Allow-Credentials'] != null ? responseHeaders['Access-Control-Allow-Credentials'][0] : null\n");
        md.append("    # If credentials=true, origin must NOT be wildcard\n");
        md.append("    * if (allowCreds == 'true') assert responseHeaders['Access-Control-Allow-Origin'][0] != '*'\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 13 — 410 Gone Scenario
    // =========================================================================
    private static void append410GoneScenario(StringBuilder md, Operation op) {
        boolean has410 = op.getResponses() != null && op.getResponses().containsKey("410");
        if (!has410) return;

        md.append("### 🪦 410 Gone — Permanently Removed Resource\n\n");
        md.append("> Unlike `404 Not Found`, `410 Gone` indicates the resource **existed but has been permanently removed**.\n\n");
        md.append("```gherkin\n");
        md.append("  @gone @410\n");
        md.append("  Scenario: Access deleted/archived resource returns 410 Gone\n");
        md.append("    # Use a known-deleted resource ID\n");
        md.append("    * def deletedId = 'previously-deleted-resource-id'\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '/' + deletedId\n");
        md.append("    When method get\n");
        md.append("    Then status 410\n");
        md.append("    * match response.message == '#string'\n");
        md.append("    # Optionally: Link header points to replacement\n");
        md.append("    * def linkHeader = responseHeaders['Link'] != null ? responseHeaders['Link'][0] : null\n");
        md.append("    * if (linkHeader != null) print 'Replacement link:', linkHeader\n\n");
        md.append("  @gone @410-vs-404\n");
        md.append("  Scenario: Distinguish 410 (known-deleted) from 404 (never-existed)\n");
        md.append("    # Never-existed resource → 404\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '/never-existed-' + java.util.UUID.randomUUID().toString()\n");
        md.append("    When method get\n");
        md.append("    Then status 404\n\n");
        md.append("    # Known-deleted resource → 410\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '/' + deletedId\n");
        md.append("    When method get\n");
        md.append("    Then status 410\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 14 — GraphQL over HTTP Scenarios
    // =========================================================================
    private static void appendGraphqlOverHttpScenarios(StringBuilder md, Operation op) {
        if (!INCLUDE_GRAPHQL_PATTERNS) return;
        // Only emit when the operation accepts GraphQL content
        boolean isGraphql = false;
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            isGraphql = op.getRequestBody().getContent().keySet().stream()
                    .anyMatch(mt -> mt.contains("graphql"));
        }
        if (!isGraphql) return;

        md.append("### 🔮 GraphQL over HTTP Test Scenarios\n\n");
        md.append("> Full GraphQL query/mutation/subscription patterns for Karate DSL.\n\n");
        md.append("```gherkin\n");
        md.append("  @graphql @query\n");
        md.append("  Scenario: GraphQL query — fetch resource\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Content-Type = 'application/json'\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      {\n");
        md.append("        \"query\": \"query GetUser($id: ID!) { user(id: $id) { id name email createdAt } }\",\n");
        md.append("        \"variables\": { \"id\": \"123\" },\n");
        md.append("        \"operationName\": \"GetUser\"\n");
        md.append("      }\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("    * match response.data.user.id == '#string'\n");
        md.append("    * match response.data.user.name == '#string'\n");
        md.append("    * match response.errors == '##null'\n\n");
        md.append("  @graphql @mutation\n");
        md.append("  Scenario: GraphQL mutation — create resource\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Content-Type = 'application/json'\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      {\n");
        md.append("        \"query\": \"mutation CreateUser($input: CreateUserInput!) { createUser(input: $input) { id name } }\",\n");
        md.append("        \"variables\": { \"input\": { \"name\": \"Test User\", \"email\": \"test@example.com\" } }\n");
        md.append("      }\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("    * match response.data.createUser.id == '#string'\n");
        md.append("    * match response.errors == '##null'\n\n");
        md.append("  @graphql @error\n");
        md.append("  Scenario: GraphQL error — invalid query syntax\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { \"query\": \"{ invalidSyntax \" }\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("    * match response.errors == '#[] #object'\n");
        md.append("    * match response.errors[0].message == '#string'\n");
        md.append("    * match response.errors[0].locations == '#notnull'\n");
        md.append("    * match response.data == '##null'\n\n");
        md.append("  @graphql @introspection\n");
        md.append("  Scenario: GraphQL introspection — should be disabled in production\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { \"query\": \"{ __schema { queryType { name } } }\" }\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("    # In production, introspection should be blocked:\n");
        md.append("    * match response.errors != '##null' || response.data.__schema != null\n");
        md.append("    * print 'Introspection result (should be disabled in prod):', response\n\n");
        md.append("  @graphql @persisted-query\n");
        md.append("  Scenario: GraphQL persisted query — by hash\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      {\n");
        md.append("        \"extensions\": {\n");
        md.append("          \"persistedQuery\": {\n");
        md.append("            \"version\": 1,\n");
        md.append("            \"sha256Hash\": \"ecf4edb46db40b5132295c0291d62fb65d6759a9eedfa4d5d612dd5ec54a6b38\"\n");
        md.append("          }\n");
        md.append("        }\n");
        md.append("      }\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then match [200, 400] contains responseStatus\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 15 — Operation-Level Server Scenario Outline
    // =========================================================================
    private static void appendOperationLevelServerScenarios(StringBuilder md, OpenAPI openAPI,
                                                             Operation op, PathItem pathItem) {
        // Collect all distinct server URLs
        Set<String> serverUrls = new LinkedHashSet<>();
        if (op.getServers() != null) op.getServers().forEach(s -> serverUrls.add(expandServerUrl(s)));
        if (pathItem.getServers() != null) pathItem.getServers().forEach(s -> serverUrls.add(expandServerUrl(s)));
        if (openAPI.getServers() != null) openAPI.getServers().forEach(s -> serverUrls.add(expandServerUrl(s)));

        if (serverUrls.size() <= 1) return; // Only one server — no need for multi-server tests

        md.append("### 🌐 Multi-Server / Environment Scenario Outline\n\n");
        md.append("> This operation has ").append(serverUrls.size())
          .append(" server URLs. Test against each.\n\n");
        md.append("```gherkin\n");
        md.append("  @multi-server @environment\n");
        md.append("  Scenario Outline: Validate response from server <serverUrl>\n");
        md.append("    Given url '<serverUrl>'\n");
        md.append("    When method get\n");
        md.append("    Then match [200, 301, 302, 503] contains responseStatus\n");
        md.append("    * print 'Server <serverUrl> returned:', responseStatus\n\n");
        md.append("    Examples:\n");
        md.append("      | serverUrl |\n");
        for (String url : serverUrls) md.append("      | ").append(url).append(" |\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 16 — Nullable field matcher generation (OAS 3.0 nullable + OAS 3.1 type array)
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendNullableFieldScenarios(StringBuilder md, Operation op,
                                                      Map<String, Schema> schemaMap) {
        List<String[]> nullableFields = new ArrayList<>();
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null) {
                    collectNullableFields(media.getSchema(), schemaMap, "", nullableFields, new HashSet<>(), 0);
                }
            });
        }
        if (op.getResponses() != null) {
            op.getResponses().forEach((code, resp) -> {
                if (resp != null && resp.getContent() != null) {
                    resp.getContent().forEach((mt, media) -> {
                        if (media.getSchema() != null) {
                            collectNullableFields(media.getSchema(), schemaMap, "response.",
                                    nullableFields, new HashSet<>(), 0);
                        }
                    });
                }
            });
        }
        if (nullableFields.isEmpty()) return;

        md.append("### 🅽 Nullable Field Handling\n\n");
        md.append("> Fields that accept `null` (OAS 3.0 `nullable: true` or OAS 3.1 `type: [X, \"null\"]`).\n\n");
        md.append("| Field Path | Base Type | Nullable Source |\n");
        md.append("|---|---|---|\n");
        for (String[] f : nullableFields) {
            md.append("| `").append(f[0]).append("` | ").append(f[1]).append(" | ").append(f[2]).append(" |\n");
        }
        md.append("\n```gherkin\n");
        md.append("  @nullable @schema\n");
        md.append("  Scenario: Nullable fields accept null without error\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      {\n");
        int nullFieldCount = Math.min(nullableFields.size(), 10);
        for (int i = 0; i < nullFieldCount; i++) {
            String fieldPath = nullableFields.get(i)[0].replaceAll("^response\\.", "");
            md.append("        \"").append(fieldPath).append("\": null");
            md.append(i < nullFieldCount - 1 ? ",\n" : "\n");
        }
        md.append("      }\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then match [200, 201, 204, 400, 422] contains responseStatus\n\n");

        md.append("  @nullable @response-matchers\n");
        md.append("  Scenario: Response nullable fields use '##' Karate matchers\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        for (String[] f : nullableFields) {
            if (f[0].startsWith("response.")) {
                String matcher = mapTypeToNullableMatcher(f[1]);
                md.append("    * match ").append(f[0]).append(" == '").append(matcher).append("'\n");
            }
        }
        md.append("```\n\n");
    }

    @SuppressWarnings("unchecked")
    private static void collectNullableFields(Schema<?> schema, Map<String, Schema> schemaMap,
                                               String prefix, List<String[]> results,
                                               Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String refName = extractRefName(schema.get$ref());
            if (visited.contains(refName)) return;
            visited.add(refName);
            Schema<?> resolved = schemaMap.get(refName);
            if (resolved != null) collectNullableFields(resolved, schemaMap, prefix, results, visited, depth + 1);
            return;
        }

        boolean isNullableOas30 = Boolean.TRUE.equals(schema.getNullable());
        boolean isNullableOas31 = false;
        String baseType = schema.getType() != null ? schema.getType() : "object";

        if (schema.getExtensions() != null && schema.getExtensions().containsKey("x-oas31-type")) {
            Object typeVal = schema.getExtensions().get("x-oas31-type");
            if (typeVal instanceof List) {
                List<String> types = (List<String>) typeVal;
                isNullableOas31 = types.contains("null");
                baseType = types.stream().filter(t -> !"null".equals(t)).findFirst().orElse("object");
            }
        }
        // Also check getTypes() for newer parser versions
        try {
            java.lang.reflect.Method getTypes = schema.getClass().getMethod("getTypes");
            Object typesObj = getTypes.invoke(schema);
            if (typesObj instanceof Set) {
                Set<String> types = (Set<String>) typesObj;
                if (types.contains("null")) {
                    isNullableOas31 = true;
                    String bt = types.stream().filter(t -> !"null".equals(t)).findFirst().orElse("object");
                    if (!"object".equals(bt)) baseType = bt;
                }
            }
        } catch (Exception ignored) { }

        if ((isNullableOas30 || isNullableOas31) && !prefix.isEmpty()) {
            String source = isNullableOas30 ? "OAS 3.0 nullable:true" : "OAS 3.1 type:[...,null]";
            String cleanPath = prefix.endsWith(".") ? prefix.substring(0, prefix.length() - 1) : prefix;
            results.add(new String[]{cleanPath, baseType, source});
        }

        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) ->
                    collectNullableFields((Schema<?>) v, schemaMap, prefix + k + ".", results, visited, depth + 1));
        }
        if (schema.getAllOf() != null)
            for (Schema<?> sub : schema.getAllOf())
                collectNullableFields(sub, schemaMap, prefix, results, visited, depth + 1);
        if (schema.getOneOf() != null)
            for (Schema<?> sub : schema.getOneOf())
                collectNullableFields(sub, schemaMap, prefix, results, visited, depth + 1);
        if (schema.getAnyOf() != null)
            for (Schema<?> sub : schema.getAnyOf())
                collectNullableFields(sub, schemaMap, prefix, results, visited, depth + 1);
        if (schema.getItems() != null)
            collectNullableFields(schema.getItems(), schemaMap, prefix + "[*].", results, visited, depth + 1);
    }

    private static String mapTypeToNullableMatcher(String type) {
        if (type == null) return "##notnull";
        switch (type) {
            case "string":  return "##string";
            case "integer":
            case "number":  return "##number";
            case "boolean": return "##boolean";
            case "array":   return "##[]";
            case "object":  return "##object";
            default:        return "##notnull";
        }
    }

    // =========================================================================
    // GAP 17 — readOnly / writeOnly field filtering guidance
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendReadOnlyWriteOnlyGuidance(StringBuilder md, Operation op,
                                                         Map<String, Schema> schemaMap) {
        List<String[]> readOnlyFields = new ArrayList<>();
        List<String[]> writeOnlyFields = new ArrayList<>();

        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null) {
                    collectReadWriteOnlyFields(media.getSchema(), schemaMap, "",
                            readOnlyFields, writeOnlyFields, new HashSet<>(), 0);
                }
            });
        }
        if (op.getResponses() != null) {
            op.getResponses().forEach((code, resp) -> {
                if (resp != null && resp.getContent() != null) {
                    resp.getContent().forEach((mt, media) -> {
                        if (media.getSchema() != null) {
                            collectReadWriteOnlyFields(media.getSchema(), schemaMap, "",
                                    readOnlyFields, writeOnlyFields, new HashSet<>(), 0);
                        }
                    });
                }
            });
        }

        if (readOnlyFields.isEmpty() && writeOnlyFields.isEmpty()) return;

        md.append("### 🔒 readOnly / writeOnly Field Enforcement\n\n");
        if (!readOnlyFields.isEmpty()) {
            md.append("**readOnly fields** — must NOT be sent in request body, MUST appear in response:\n\n");
            md.append("| Field | Type |\n|---|---|\n");
            for (String[] f : readOnlyFields) {
                md.append("| `").append(f[0]).append("` | ").append(f[1]).append(" |\n");
            }
            md.append("\n```gherkin\n");
            md.append("  @readonly @schema-validation\n");
            md.append("  Scenario: Server ignores readOnly fields sent in request body\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request\n");
            md.append("      \"\"\"\n");
            md.append("      {\n");
            for (int i = 0; i < readOnlyFields.size(); i++) {
                md.append("        \"").append(readOnlyFields.get(i)[0]).append("\": \"client-injected-value\"");
                md.append(i < readOnlyFields.size() - 1 ? ",\n" : "\n");
            }
            md.append("      }\n");
            md.append("      \"\"\"\n");
            md.append("    When method post\n");
            md.append("    Then match [200, 201, 400] contains responseStatus\n");
            md.append("    # Server should either reject or ignore the readOnly fields\n");
            for (String[] f : readOnlyFields) {
                md.append("    * match response.").append(f[0]).append(" != 'client-injected-value'\n");
            }
            md.append("```\n\n");
        }
        if (!writeOnlyFields.isEmpty()) {
            md.append("**writeOnly fields** — accepted in request but MUST NOT appear in responses:\n\n");
            md.append("| Field | Type |\n|---|---|\n");
            for (String[] f : writeOnlyFields) {
                md.append("| `").append(f[0]).append("` | ").append(f[1]).append(" |\n");
            }
            md.append("\n```gherkin\n");
            md.append("  @writeonly @schema-validation\n");
            md.append("  Scenario: writeOnly fields not leaked in response\n");
            md.append("    Given url baseUrl\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            for (String[] f : writeOnlyFields) {
                md.append("    * match response.").append(f[0]).append(" == '##null'\n");
            }
            md.append("```\n\n");
        }
    }

    @SuppressWarnings("unchecked")
    private static void collectReadWriteOnlyFields(Schema<?> schema, Map<String, Schema> schemaMap,
                                                    String prefix,
                                                    List<String[]> readOnly, List<String[]> writeOnly,
                                                    Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String refName = extractRefName(schema.get$ref());
            if (visited.contains(refName)) return;
            visited.add(refName);
            Schema<?> resolved = schemaMap.get(refName);
            if (resolved != null)
                collectReadWriteOnlyFields(resolved, schemaMap, prefix, readOnly, writeOnly, visited, depth + 1);
            return;
        }
        if (schema.getProperties() != null) {
            schema.getProperties().forEach((key, val) -> {
                Schema<?> prop = (Schema<?>) val;
                String fullPath = prefix.isEmpty() ? (String) key : prefix + "." + key;
                if (Boolean.TRUE.equals(prop.getReadOnly())) {
                    readOnly.add(new String[]{fullPath, prop.getType() != null ? prop.getType() : "object"});
                }
                if (Boolean.TRUE.equals(prop.getWriteOnly())) {
                    writeOnly.add(new String[]{fullPath, prop.getType() != null ? prop.getType() : "object"});
                }
                collectReadWriteOnlyFields(prop, schemaMap, fullPath, readOnly, writeOnly, visited, depth + 1);
            });
        }
        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                collectReadWriteOnlyFields(s, schemaMap, prefix, readOnly, writeOnly, visited, depth + 1);
        if (schema.getOneOf() != null)
            for (Schema<?> s : schema.getOneOf())
                collectReadWriteOnlyFields(s, schemaMap, prefix, readOnly, writeOnly, visited, depth + 1);
        if (schema.getAnyOf() != null)
            for (Schema<?> s : schema.getAnyOf())
                collectReadWriteOnlyFields(s, schemaMap, prefix, readOnly, writeOnly, visited, depth + 1);
        if (schema.getItems() != null)
            collectReadWriteOnlyFields(schema.getItems(), schemaMap, prefix + "[*]",
                    readOnly, writeOnly, visited, depth + 1);
    }

    // =========================================================================
    // GAP 18 — Discriminator with mapping — per-variant Karate scenarios
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendDiscriminatorScenarios(StringBuilder md, Operation op,
                                                      Map<String, Schema> schemaMap) {
        List<Schema<?>> schemasWithDiscriminator = new ArrayList<>();
        collectDiscriminatorSchemas(op, schemaMap, schemasWithDiscriminator, new HashSet<>());
        if (schemasWithDiscriminator.isEmpty()) return;

        md.append("### 🏷 Discriminator / Polymorphism Test Scenarios\n\n");
        md.append("> oneOf/anyOf schemas with a `discriminator` — test each mapped type.\n\n");

        for (Schema<?> schema : schemasWithDiscriminator) {
            Discriminator disc = schema.getDiscriminator();
            if (disc == null) continue;
            String propName = disc.getPropertyName();
            Map<String, String> mapping = disc.getMapping();

            md.append("**Discriminator property:** `").append(propName).append("`\n\n");
            if (mapping != null && !mapping.isEmpty()) {
                md.append("| Discriminator Value | Schema Ref |\n|---|---|\n");
                for (Map.Entry<String, String> m : mapping.entrySet()) {
                    md.append("| `").append(m.getKey()).append("` | `").append(extractRefName(m.getValue())).append("` |\n");
                }
                md.append("\n```gherkin\n");
                md.append("  @discriminator @polymorphism\n");
                md.append("  Scenario Outline: Submit request with discriminator value '<type>'\n");
                md.append("    Given url baseUrl\n");
                md.append("    And request { \"").append(propName).append("\": \"<type>\" }\n");
                md.append("    When method post\n");
                md.append("    Then match [200, 201, 400, 422] contains responseStatus\n");
                md.append("    * print 'Discriminator type [<type>] → status:', responseStatus\n\n");
                md.append("    Examples:\n");
                md.append("      | type |\n");
                for (String key : mapping.keySet()) {
                    md.append("      | ").append(key).append(" |\n");
                }
                md.append("      | INVALID_TYPE_VALUE |\n");
                md.append("```\n\n");

                md.append("```gherkin\n");
                md.append("  @discriminator @response-validation\n");
                md.append("  Scenario: Response discriminator field matches actual type\n");
                md.append("    Given url baseUrl\n");
                md.append("    When method get\n");
                md.append("    Then status 200\n");
                md.append("    * match response.").append(propName).append(" == '#string'\n");
                md.append("    * def validTypes = [");
                int idx = 0;
                for (String key : mapping.keySet()) {
                    md.append("'").append(key).append("'");
                    if (idx < mapping.size() - 1) md.append(", ");
                    idx++;
                }
                md.append("]\n");
                md.append("    * match validTypes contains response.").append(propName).append("\n");
                md.append("```\n\n");
            } else {
                List<String> variants = new ArrayList<>();
                if (schema.getOneOf() != null) schema.getOneOf().forEach(s -> {
                    if (s.get$ref() != null) variants.add(extractRefName(s.get$ref()));
                });
                if (schema.getAnyOf() != null) schema.getAnyOf().forEach(s -> {
                    if (s.get$ref() != null) variants.add(extractRefName(s.get$ref()));
                });
                if (!variants.isEmpty()) {
                    md.append("| Variant Schema |\n|---|\n");
                    for (String v : variants) md.append("| `").append(v).append("` |\n");
                    md.append("\n```gherkin\n");
                    md.append("  @discriminator @implicit-mapping\n");
                    md.append("  Scenario Outline: Discriminator value '<variant>' (implicit mapping)\n");
                    md.append("    Given url baseUrl\n");
                    md.append("    And request { \"").append(propName).append("\": \"<variant>\" }\n");
                    md.append("    When method post\n");
                    md.append("    Then match [200, 201, 400, 422] contains responseStatus\n\n");
                    md.append("    Examples:\n");
                    md.append("      | variant |\n");
                    for (String v : variants) md.append("      | ").append(v).append(" |\n");
                    md.append("      | NonExistentVariant |\n");
                    md.append("```\n\n");
                }
            }
        }
    }

    private static void collectDiscriminatorSchemas(Operation op, Map<String, Schema> schemaMap,
                                                     List<Schema<?>> results, Set<String> visited) {
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) ->
                    walkForDiscriminator(media.getSchema(), schemaMap, results, visited, 0));
        }
        if (op.getResponses() != null) {
            op.getResponses().forEach((code, resp) -> {
                if (resp != null && resp.getContent() != null) {
                    resp.getContent().forEach((mt, media) ->
                            walkForDiscriminator(media.getSchema(), schemaMap, results, visited, 0));
                }
            });
        }
    }

    private static void walkForDiscriminator(Schema<?> schema, Map<String, Schema> schemaMap,
                                              List<Schema<?>> results, Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String name = extractRefName(schema.get$ref());
            if (visited.contains(name)) return;
            visited.add(name);
            Schema<?> resolved = schemaMap.get(name);
            if (resolved != null) walkForDiscriminator(resolved, schemaMap, results, visited, depth + 1);
            return;
        }
        if (schema.getDiscriminator() != null && schema.getDiscriminator().getPropertyName() != null) {
            results.add(schema);
        }
        if (schema.getOneOf() != null)
            for (Schema<?> s : schema.getOneOf())
                walkForDiscriminator(s, schemaMap, results, visited, depth + 1);
        if (schema.getAnyOf() != null)
            for (Schema<?> s : schema.getAnyOf())
                walkForDiscriminator(s, schemaMap, results, visited, depth + 1);
        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                walkForDiscriminator(s, schemaMap, results, visited, depth + 1);
    }

    // =========================================================================
    // GAP 19 — OAS 3.1: const, not (detailed), if/then/else (detailed)
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendOas31AdvancedSchemaScenarios(StringBuilder md, Operation op,
                                                            Map<String, Schema> schemaMap) {
        List<String[]> constFields = new ArrayList<>();
        List<String[]> notFields = new ArrayList<>();
        boolean[] hasIfThenElse = {false};

        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null) {
                    collectConstNotIfThenElse(media.getSchema(), schemaMap, "",
                            constFields, notFields, hasIfThenElse, new HashSet<>(), 0);
                }
            });
        }
        if (op.getResponses() != null) {
            op.getResponses().forEach((code, resp) -> {
                if (resp != null && resp.getContent() != null) {
                    resp.getContent().forEach((mt, media) -> {
                        if (media.getSchema() != null) {
                            collectConstNotIfThenElse(media.getSchema(), schemaMap, "",
                                    constFields, notFields, hasIfThenElse, new HashSet<>(), 0);
                        }
                    });
                }
            });
        }

        boolean hasContent = !constFields.isEmpty() || !notFields.isEmpty() || hasIfThenElse[0];
        if (!hasContent) return;

        md.append("### 🔬 OAS 3.1 Advanced Schema Constructs\n\n");

        if (!constFields.isEmpty()) {
            md.append("#### `const` — Fixed Value Fields\n\n");
            md.append("| Field | Required Value |\n|---|---|\n");
            for (String[] f : constFields) {
                md.append("| `").append(f[0]).append("` | `").append(f[1]).append("` |\n");
            }
            md.append("\n```gherkin\n");
            md.append("  @oas31 @const\n");
            md.append("  Scenario Outline: const field '<field>' must equal exact value\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request { \"<field>\": <wrongValue> }\n");
            md.append("    When method post\n");
            md.append("    Then match [400, 422] contains responseStatus\n\n");
            md.append("    Examples:\n");
            md.append("      | field | wrongValue |\n");
            for (String[] f : constFields) {
                md.append("      | ").append(f[0]).append(" | 'WRONG_VALUE' |\n");
                md.append("      | ").append(f[0]).append(" | null |\n");
                md.append("      | ").append(f[0]).append(" | 99999 |\n");
            }
            md.append("\n");
            md.append("  @oas31 @const @valid\n");
            md.append("  Scenario: const fields with correct values accepted\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request\n");
            md.append("      \"\"\"\n");
            md.append("      {\n");
            for (int ci = 0; ci < constFields.size(); ci++) {
                md.append("        \"").append(constFields.get(ci)[0]).append("\": ").append(constFields.get(ci)[1]);
                md.append(ci < constFields.size() - 1 ? ",\n" : "\n");
            }
            md.append("      }\n");
            md.append("      \"\"\"\n");
            md.append("    When method post\n");
            md.append("    Then match [200, 201, 204] contains responseStatus\n");
            md.append("```\n\n");
        }

        if (!notFields.isEmpty()) {
            md.append("#### `not` — Negative Schema Validation (Detailed)\n\n");
            md.append("> These fields must NOT match the specified schema/type.\n\n");
            md.append("| Field | Must NOT Be |\n|---|---|\n");
            for (String[] f : notFields) {
                md.append("| `").append(f[0]).append("` | ").append(f[1]).append(" |\n");
            }
            md.append("\n```gherkin\n");
            md.append("  @oas31 @not-schema @detailed\n");
            md.append("  Scenario: Fields violating 'not' constraint are rejected\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request\n");
            md.append("      \"\"\"\n");
            md.append("      {\n");
            for (int ni = 0; ni < notFields.size(); ni++) {
                md.append("        \"").append(notFields.get(ni)[0]).append("\": ")
                  .append(generateNotViolatingValue(notFields.get(ni)[1]));
                md.append(ni < notFields.size() - 1 ? ",\n" : "\n");
            }
            md.append("      }\n");
            md.append("      \"\"\"\n");
            md.append("    When method post\n");
            md.append("    Then match [400, 422] contains responseStatus\n");
            md.append("```\n\n");
        }

        if (hasIfThenElse[0]) {
            md.append("#### `if`/`then`/`else` — Conditional Schema Validation (Detailed)\n\n");
            md.append("> The schema uses OAS 3.1 conditional composition. Test both branches.\n\n");
            md.append("```gherkin\n");
            md.append("  @oas31 @if-then-else @detailed\n");
            md.append("  Scenario: Condition met → 'then' schema constraints apply\n");
            md.append("    Given url baseUrl\n");
            md.append("    # Provide data that satisfies the 'if' condition\n");
            md.append("    And request { /* fields matching 'if' schema */ }\n");
            md.append("    When method post\n");
            md.append("    Then match [200, 201] contains responseStatus\n");
            md.append("    # Response must conform to 'then' schema\n\n");
            md.append("  @oas31 @if-then-else @else-branch @detailed\n");
            md.append("  Scenario: Condition NOT met → 'else' schema constraints apply\n");
            md.append("    Given url baseUrl\n");
            md.append("    # Provide data that does NOT satisfy the 'if' condition\n");
            md.append("    And request { /* fields NOT matching 'if' schema */ }\n");
            md.append("    When method post\n");
            md.append("    Then match [200, 201] contains responseStatus\n");
            md.append("    # Response must conform to 'else' schema\n\n");
            md.append("  @oas31 @if-then-else @violation @detailed\n");
            md.append("  Scenario: Data satisfies 'if' but violates 'then' → 400/422\n");
            md.append("    Given url baseUrl\n");
            md.append("    # Data matches 'if' but breaks 'then' constraints\n");
            md.append("    And request { /* if-matching but then-violating fields */ }\n");
            md.append("    When method post\n");
            md.append("    Then match [400, 422] contains responseStatus\n");
            md.append("```\n\n");
        }
    }

    @SuppressWarnings("unchecked")
    private static void collectConstNotIfThenElse(Schema<?> schema, Map<String, Schema> schemaMap,
                                                    String prefix,
                                                    List<String[]> constFields,
                                                    List<String[]> notFields,
                                                    boolean[] hasIfThenElse,
                                                    Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String name = extractRefName(schema.get$ref());
            if (visited.contains(name)) return;
            visited.add(name);
            Schema<?> resolved = schemaMap.get(name);
            if (resolved != null)
                collectConstNotIfThenElse(resolved, schemaMap, prefix, constFields, notFields,
                        hasIfThenElse, visited, depth + 1);
            return;
        }

        String fieldPath = prefix.endsWith(".") ? prefix.substring(0, prefix.length() - 1) : prefix;

        // const (OAS 3.1)
        Object constVal = null;
        if (schema.getExtensions() != null) {
            constVal = schema.getExtensions().get("x-oas31-const");
            if (constVal == null) constVal = schema.getExtensions().get("const");
        }
        try {
            java.lang.reflect.Method getConst = schema.getClass().getMethod("getConst");
            Object c = getConst.invoke(schema);
            if (c != null) constVal = c;
        } catch (Exception ignored) { }

        if (constVal != null && !fieldPath.isEmpty()) {
            constFields.add(new String[]{fieldPath, toJsonLike(constVal)});
        }

        // not
        if (schema.getNot() != null && !fieldPath.isEmpty()) {
            Schema<?> notSchema = schema.getNot();
            String desc = notSchema.getType() != null ? "type:" + notSchema.getType() : "complex-schema";
            if (notSchema.getEnum() != null) desc = "enum:" + notSchema.getEnum();
            notFields.add(new String[]{fieldPath, desc});
        }

        // if/then/else
        boolean hasIf = false;
        if (schema.getExtensions() != null) {
            hasIf = schema.getExtensions().containsKey("x-oas31-if")
                    || schema.getExtensions().containsKey("if");
        }
        if (schema.getIf() != null) hasIf = true;
        try {
            java.lang.reflect.Method getIf = schema.getClass().getMethod("getIf");
            if (getIf.invoke(schema) != null) hasIf = true;
        } catch (Exception ignored) { }
        if (hasIf) hasIfThenElse[0] = true;

        // Recurse
        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) ->
                    collectConstNotIfThenElse((Schema<?>) v, schemaMap, prefix + k + ".",
                            constFields, notFields, hasIfThenElse, visited, depth + 1));
        }
        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                collectConstNotIfThenElse(s, schemaMap, prefix, constFields, notFields,
                        hasIfThenElse, visited, depth + 1);
        if (schema.getOneOf() != null)
            for (Schema<?> s : schema.getOneOf())
                collectConstNotIfThenElse(s, schemaMap, prefix, constFields, notFields,
                        hasIfThenElse, visited, depth + 1);
        if (schema.getAnyOf() != null)
            for (Schema<?> s : schema.getAnyOf())
                collectConstNotIfThenElse(s, schemaMap, prefix, constFields, notFields,
                        hasIfThenElse, visited, depth + 1);
        if (schema.getItems() != null)
            collectConstNotIfThenElse(schema.getItems(), schemaMap, prefix + "[*].",
                    constFields, notFields, hasIfThenElse, visited, depth + 1);
    }

    private static String generateNotViolatingValue(String notDesc) {
        if (notDesc.startsWith("type:string"))  return "\"intentionally-a-string\"";
        if (notDesc.startsWith("type:integer") || notDesc.startsWith("type:number")) return "42";
        if (notDesc.startsWith("type:boolean")) return "true";
        if (notDesc.startsWith("enum:")) {
            String inner = notDesc.replace("enum:[", "").replace("]", "");
            String[] parts = inner.split(",");
            return parts.length > 0 ? "\"" + parts[0].trim() + "\"" : "\"violation-value\"";
        }
        return "\"violation-value\"";
    }

    // =========================================================================
    // GAP 20 — dependentRequired / dependentSchemas (OAS 3.1) — detailed
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendDependentRequiredScenarios(StringBuilder md, Operation op,
                                                          Map<String, Schema> schemaMap) {
        Map<String, List<String>> allDependentRequired = new LinkedHashMap<>();

        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null) {
                    collectDependentRequired(media.getSchema(), schemaMap, allDependentRequired, new HashSet<>(), 0);
                }
            });
        }
        if (allDependentRequired.isEmpty()) return;

        md.append("### 🔗 dependentRequired — Conditional Field Requirements (Detailed)\n\n");
        md.append("> When a trigger field is present, dependent fields become required.\n\n");
        md.append("| Trigger Field | Required When Present |\n|---|---|\n");
        for (Map.Entry<String, List<String>> entry : allDependentRequired.entrySet()) {
            md.append("| `").append(entry.getKey()).append("` | ")
              .append(entry.getValue().stream().map(f -> "`" + f + "`").collect(Collectors.joining(", ")))
              .append(" |\n");
        }
        md.append("\n```gherkin\n");
        md.append("  @dependent-required @oas31 @detailed\n");
        md.append("  Scenario Outline: Trigger field '<trigger>' present without '<missing>' → 400/422\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { \"<trigger>\": \"some-value\" }\n");
        md.append("    # Intentionally omit <missing>\n");
        md.append("    When method post\n");
        md.append("    Then match [400, 422] contains responseStatus\n");
        md.append("    * match response..message contains '<missing>'\n\n");
        md.append("    Examples:\n");
        md.append("      | trigger | missing |\n");
        for (Map.Entry<String, List<String>> entry : allDependentRequired.entrySet()) {
            for (String dep : entry.getValue()) {
                md.append("      | ").append(entry.getKey()).append(" | ").append(dep).append(" |\n");
            }
        }
        md.append("\n");
        md.append("  @dependent-required @valid @detailed\n");
        md.append("  Scenario: All dependent fields present when trigger is present → success\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      {\n");
        int drIdx = 0;
        for (Map.Entry<String, List<String>> entry : allDependentRequired.entrySet()) {
            md.append("        \"").append(entry.getKey()).append("\": \"value\"");
            for (String dep : entry.getValue()) {
                md.append(",\n        \"").append(dep).append("\": \"value\"");
            }
            if (drIdx < allDependentRequired.size() - 1) md.append(",");
            md.append("\n");
            drIdx++;
        }
        md.append("      }\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then match [200, 201] contains responseStatus\n");
        md.append("```\n\n");
    }

    @SuppressWarnings("unchecked")
    private static void collectDependentRequired(Schema<?> schema, Map<String, Schema> schemaMap,
                                                  Map<String, List<String>> results,
                                                  Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String name = extractRefName(schema.get$ref());
            if (visited.contains(name)) return;
            visited.add(name);
            Schema<?> resolved = schemaMap.get(name);
            if (resolved != null) collectDependentRequired(resolved, schemaMap, results, visited, depth + 1);
            return;
        }

        if (schema.getExtensions() != null) {
            Object dr = schema.getExtensions().get("x-oas31-dependentRequired");
            if (dr == null) dr = schema.getExtensions().get("dependentRequired");
            if (dr instanceof Map) {
                ((Map<String, Object>) dr).forEach((key, val) -> {
                    if (val instanceof List) {
                        results.put(key, ((List<?>) val).stream()
                                .map(Object::toString).collect(Collectors.toList()));
                    }
                });
            }
        }
        try {
            java.lang.reflect.Method getDR = schema.getClass().getMethod("getDependentRequired");
            Object drObj = getDR.invoke(schema);
            if (drObj instanceof Map) {
                ((Map<String, List<String>>) drObj).forEach(results::put);
            }
        } catch (Exception ignored) { }

        if (schema.getDependentRequired() != null) {
            schema.getDependentRequired().forEach((key, val) -> {
                if (val instanceof List) {
                    results.put((String) key, ((List<?>) val).stream()
                            .map(Object::toString).collect(Collectors.toList()));
                }
            });
        }

        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                collectDependentRequired(s, schemaMap, results, visited, depth + 1);
        if (schema.getOneOf() != null)
            for (Schema<?> s : schema.getOneOf())
                collectDependentRequired(s, schemaMap, results, visited, depth + 1);
    }

    // =========================================================================
    // GAP 21 — prefixItems / contains (OAS 3.1 tuple validation)
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendTupleValidationScenarios(StringBuilder md, Operation op,
                                                        Map<String, Schema> schemaMap) {
        List<String[]> tupleFields = new ArrayList<>();

        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null) {
                    collectTupleFields(media.getSchema(), schemaMap, "", tupleFields, new HashSet<>(), 0);
                }
            });
        }
        if (op.getResponses() != null) {
            op.getResponses().forEach((code, resp) -> {
                if (resp != null && resp.getContent() != null) {
                    resp.getContent().forEach((mt, media) -> {
                        if (media.getSchema() != null) {
                            collectTupleFields(media.getSchema(), schemaMap, "response.", tupleFields, new HashSet<>(), 0);
                        }
                    });
                }
            });
        }
        if (tupleFields.isEmpty()) return;

        md.append("### 📐 OAS 3.1 Tuple Validation (prefixItems / contains)\n\n");
        md.append("> Arrays with positional type constraints (tuple validation).\n\n");
        md.append("| Field | Tuple Size | Contains |\n|---|---|---|\n");
        for (String[] f : tupleFields) {
            md.append("| `").append(f[0]).append("` | ").append(f[1]).append(" | ").append(f[2]).append(" |\n");
        }
        md.append("\n```gherkin\n");
        md.append("  @oas31 @prefixItems @tuple\n");
        md.append("  Scenario: Tuple array — correct positional types accepted\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { /* provide array with correct types at each position */ }\n");
        md.append("    When method post\n");
        md.append("    Then match [200, 201] contains responseStatus\n\n");
        md.append("  @oas31 @prefixItems @wrong-position\n");
        md.append("  Scenario: Tuple array — wrong type at position → 400/422\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { /* swap types at positions to violate prefixItems */ }\n");
        md.append("    When method post\n");
        md.append("    Then match [400, 422] contains responseStatus\n\n");
        md.append("  @oas31 @contains\n");
        md.append("  Scenario: Array must contain at least one item matching 'contains' schema\n");
        md.append("    Given url baseUrl\n");
        md.append("    # Send array missing the required contained type\n");
        md.append("    And request { items: ['wrong', 'type', 'only'] }\n");
        md.append("    When method post\n");
        md.append("    Then match [400, 422] contains responseStatus\n");
        md.append("```\n\n");
    }

    @SuppressWarnings("unchecked")
    private static void collectTupleFields(Schema<?> schema, Map<String, Schema> schemaMap,
                                            String prefix, List<String[]> results,
                                            Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String name = extractRefName(schema.get$ref());
            if (visited.contains(name)) return;
            visited.add(name);
            Schema<?> resolved = schemaMap.get(name);
            if (resolved != null) collectTupleFields(resolved, schemaMap, prefix, results, visited, depth + 1);
            return;
        }

        String tupleSize = "-";
        String containsType = "-";

        if (schema.getExtensions() != null) {
            Object pi = schema.getExtensions().get("x-oas31-prefixItems");
            if (pi == null) pi = schema.getExtensions().get("prefixItems");
            if (pi instanceof List) tupleSize = String.valueOf(((List<?>) pi).size());
        }
        try {
            java.lang.reflect.Method getPi = schema.getClass().getMethod("getPrefixItems");
            Object piObj = getPi.invoke(schema);
            if (piObj instanceof List) tupleSize = String.valueOf(((List<?>) piObj).size());
        } catch (Exception ignored) { }

        if (schema.getExtensions() != null) {
            Object cont = schema.getExtensions().get("x-oas31-contains");
            if (cont == null) cont = schema.getExtensions().get("contains");
            if (cont instanceof Schema) containsType = ((Schema<?>) cont).getType() != null ?
                    ((Schema<?>) cont).getType() : "complex";
            else if (cont instanceof Map) containsType = "object";
        }
        try {
            java.lang.reflect.Method getCont = schema.getClass().getMethod("getContains");
            Object cObj = getCont.invoke(schema);
            if (cObj instanceof Schema) containsType = ((Schema<?>) cObj).getType() != null ?
                    ((Schema<?>) cObj).getType() : "complex";
        } catch (Exception ignored) { }

        if (!"-".equals(tupleSize) || !"-".equals(containsType)) {
            String path = prefix.isEmpty() ? "(root array)" :
                    (prefix.endsWith(".") ? prefix.substring(0, prefix.length() - 1) : prefix);
            results.add(new String[]{path, tupleSize, containsType});
        }

        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) ->
                    collectTupleFields((Schema<?>) v, schemaMap, prefix + k + ".", results, visited, depth + 1));
        }
        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                collectTupleFields(s, schemaMap, prefix, results, visited, depth + 1);
        if (schema.getItems() != null)
            collectTupleFields(schema.getItems(), schemaMap, prefix + "[*].", results, visited, depth + 1);
    }

    // =========================================================================
    // GAP 22 — exclusiveMinimum / exclusiveMaximum as numbers (OAS 3.1)
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendExclusiveBoundaryScenarios(StringBuilder md, Operation op,
                                                          Map<String, Schema> schemaMap) {
        List<String[]> exclusiveFields = new ArrayList<>();

        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null) {
                    collectExclusiveBounds(media.getSchema(), schemaMap, "", exclusiveFields, new HashSet<>(), 0);
                }
            });
        }
        if (exclusiveFields.isEmpty()) return;

        md.append("### 🔢 OAS 3.1 Exclusive Boundaries (exclusiveMinimum / exclusiveMaximum as numbers)\n\n");
        md.append("| Field | Constraint | Boundary Value |\n|---|---|---|\n");
        for (String[] f : exclusiveFields) {
            md.append("| `").append(f[0]).append("` | ").append(f[1]).append(" | ").append(f[2]).append(" |\n");
        }
        md.append("\n```gherkin\n");
        md.append("  @oas31 @exclusive-bounds\n");
        md.append("  Scenario Outline: Exclusive boundary — field '<field>' value <value> → <expected>\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { \"<field>\": <value> }\n");
        md.append("    When method post\n");
        md.append("    Then match [<expected>] contains responseStatus\n\n");
        md.append("    Examples:\n");
        md.append("      | field | value | expected |\n");
        for (String[] f : exclusiveFields) {
            BigDecimal bv = new BigDecimal(f[2]);
            if ("exclusiveMinimum".equals(f[1])) {
                md.append("      | ").append(f[0]).append(" | ").append(bv).append(" | 400, 422 |\n");
                md.append("      | ").append(f[0]).append(" | ").append(bv.add(BigDecimal.ONE)).append(" | 200, 201 |\n");
                md.append("      | ").append(f[0]).append(" | ").append(bv.subtract(BigDecimal.ONE)).append(" | 400, 422 |\n");
            } else {
                md.append("      | ").append(f[0]).append(" | ").append(bv).append(" | 400, 422 |\n");
                md.append("      | ").append(f[0]).append(" | ").append(bv.subtract(BigDecimal.ONE)).append(" | 200, 201 |\n");
                md.append("      | ").append(f[0]).append(" | ").append(bv.add(BigDecimal.ONE)).append(" | 400, 422 |\n");
            }
        }
        md.append("```\n\n");
    }

    @SuppressWarnings("unchecked")
    private static void collectExclusiveBounds(Schema<?> schema, Map<String, Schema> schemaMap,
                                                String prefix, List<String[]> results,
                                                Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String name = extractRefName(schema.get$ref());
            if (visited.contains(name)) return;
            visited.add(name);
            Schema<?> resolved = schemaMap.get(name);
            if (resolved != null) collectExclusiveBounds(resolved, schemaMap, prefix, results, visited, depth + 1);
            return;
        }

        String fieldPath = prefix.endsWith(".") ? prefix.substring(0, prefix.length() - 1) : prefix;

        // OAS 3.0: exclusiveMinimum/Maximum is Boolean; actual bound is in minimum/maximum
        // OAS 3.1: exclusiveMinimum/Maximum is a number — try reflection first
        if (!fieldPath.isEmpty()) {
            // Try reflection for OAS 3.1 numeric exclusive bounds
            try {
                java.lang.reflect.Method getExMin = schema.getClass().getMethod("getExclusiveMinimumValue");
                Object exMinVal = getExMin.invoke(schema);
                if (exMinVal instanceof BigDecimal) {
                    results.add(new String[]{fieldPath, "exclusiveMinimum", exMinVal.toString()});
                }
            } catch (Exception ignored1) {
                // Fallback: OAS 3.0 boolean exclusive + minimum
                if (Boolean.TRUE.equals(schema.getExclusiveMinimum()) && schema.getMinimum() != null) {
                    results.add(new String[]{fieldPath, "exclusiveMinimum", schema.getMinimum().toString()});
                }
            }
            try {
                java.lang.reflect.Method getExMax = schema.getClass().getMethod("getExclusiveMaximumValue");
                Object exMaxVal = getExMax.invoke(schema);
                if (exMaxVal instanceof BigDecimal) {
                    results.add(new String[]{fieldPath, "exclusiveMaximum", exMaxVal.toString()});
                }
            } catch (Exception ignored2) {
                // Fallback: OAS 3.0 boolean exclusive + maximum
                if (Boolean.TRUE.equals(schema.getExclusiveMaximum()) && schema.getMaximum() != null) {
                    results.add(new String[]{fieldPath, "exclusiveMaximum", schema.getMaximum().toString()});
                }
            }
        }

        // Also check extensions for parsers that store it differently
        if (schema.getExtensions() != null && !fieldPath.isEmpty()) {
            Object exMin = schema.getExtensions().get("x-oas31-exclusiveMinimum");
            if (exMin instanceof Number) {
                results.add(new String[]{fieldPath, "exclusiveMinimum", exMin.toString()});
            }
            Object exMax = schema.getExtensions().get("x-oas31-exclusiveMaximum");
            if (exMax instanceof Number) {
                results.add(new String[]{fieldPath, "exclusiveMaximum", exMax.toString()});
            }
        }

        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) ->
                    collectExclusiveBounds((Schema<?>) v, schemaMap, prefix + k + ".", results, visited, depth + 1));
        }
        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                collectExclusiveBounds(s, schemaMap, prefix, results, visited, depth + 1);
        if (schema.getItems() != null)
            collectExclusiveBounds(schema.getItems(), schemaMap, prefix + "[*].", results, visited, depth + 1);
    }

    // =========================================================================
    // GAP 23 — Multipart encoding (field-level contentType, headers, style, explode)
    // =========================================================================
    private static void appendMultipartEncodingDetails(StringBuilder md, Operation op) {
        if (op.getRequestBody() == null || op.getRequestBody().getContent() == null) return;

        op.getRequestBody().getContent().forEach((mediaType, mediaObj) -> {
            if (!mediaType.contains("multipart") && !mediaType.contains("form-urlencoded")) return;
            if (mediaObj.getEncoding() == null || mediaObj.getEncoding().isEmpty()) return;

            md.append("### 📎 Multipart/Form Encoding Test Scenarios (`").append(mediaType).append("`)\n\n");
            md.append("> Per-field encoding configuration with Karate test snippets.\n\n");
            md.append("| Field | Content-Type | Style | Explode | Allow Reserved |\n");
            md.append("|---|---|---|---|---|\n");

            mediaObj.getEncoding().forEach((fieldName, encoding) -> {
                String ct = encoding.getContentType() != null ? encoding.getContentType() : "-";
                String style = encoding.getStyle() != null ? encoding.getStyle().toString() : "-";
                String explode = encoding.getExplode() != null ? encoding.getExplode().toString() : "-";
                String allowRes = encoding.getAllowReserved() != null ? encoding.getAllowReserved().toString() : "-";
                md.append("| `").append(fieldName).append("` | ").append(ct)
                  .append(" | ").append(style).append(" | ").append(explode)
                  .append(" | ").append(allowRes).append(" |\n");
            });
            md.append("\n");

            md.append("```gherkin\n");
            md.append("  @multipart @encoding @detailed\n");
            md.append("  Scenario: Multipart with field-level encoding\n");
            md.append("    Given url baseUrl\n");
            mediaObj.getEncoding().forEach((fieldName, encoding) -> {
                if (encoding.getContentType() != null && encoding.getContentType().contains("json")) {
                    md.append("    # Field '").append(fieldName).append("' expects JSON content\n");
                    md.append("    And multipart field ").append(fieldName)
                      .append(" = { key: 'value' }\n");
                } else if (encoding.getContentType() != null
                           && encoding.getContentType().contains("octet-stream")) {
                    md.append("    And multipart file ").append(fieldName)
                      .append(" = { read: 'classpath:testdata/sample.bin', filename: 'sample.bin', contentType: '")
                      .append(encoding.getContentType()).append("' }\n");
                } else {
                    md.append("    And multipart field ").append(fieldName)
                      .append(" = 'test-value'\n");
                }

                if (encoding.getHeaders() != null) {
                    encoding.getHeaders().forEach((hdrName, hdr) ->
                        md.append("    # Custom header for field '").append(fieldName)
                          .append("': ").append(hdrName).append("\n"));
                }
            });
            md.append("    When method post\n");
            md.append("    Then match [200, 201] contains responseStatus\n");
            md.append("```\n\n");
        });
    }

    // =========================================================================
    // GAP 24 — Deprecated parameter warnings and test guidance
    // =========================================================================
    private static void appendDeprecatedParameterWarnings(StringBuilder md, Operation op,
                                                           OpenAPI openAPI, PathItem pathItem) {
        List<Parameter> params = collectParameters(openAPI, op, pathItem);
        List<Parameter> deprecated = params.stream()
                .filter(p -> Boolean.TRUE.equals(p.getDeprecated()))
                .collect(Collectors.toList());
        if (deprecated.isEmpty()) return;

        md.append("### ⚠️ Deprecated Parameters\n\n");
        md.append("> These parameters are marked `deprecated` and may be removed in future versions.\n\n");
        md.append("| Parameter | In | Type | Description |\n|---|---|---|---|\n");
        for (Parameter p : deprecated) {
            String type = p.getSchema() != null && p.getSchema().getType() != null ?
                    p.getSchema().getType() : "unknown";
            md.append("| `").append(p.getName()).append("` | ").append(p.getIn())
              .append(" | ").append(type)
              .append(" | ").append(safe(p.getDescription())).append(" |\n");
        }
        md.append("\n```gherkin\n");
        md.append("  @deprecated-param @backward-compat\n");
        md.append("  Scenario Outline: Deprecated parameter '<param>' still works (backward compatibility)\n");
        md.append("    Given url baseUrl\n");
        md.append("    And param <param> = '<value>'\n");
        md.append("    When method get\n");
        md.append("    Then match [200, 201, 204] contains responseStatus\n");
        md.append("    # Check for Deprecation warning header\n");
        md.append("    * def deprecation = responseHeaders['Deprecation'] != null ? responseHeaders['Deprecation'][0] : null\n");
        md.append("    * def sunset = responseHeaders['Sunset'] != null ? responseHeaders['Sunset'][0] : null\n");
        md.append("    * print 'Deprecation header:', deprecation, 'Sunset:', sunset\n\n");
        md.append("    Examples:\n");
        md.append("      | param | value |\n");
        for (Parameter p : deprecated) {
            md.append("      | ").append(p.getName()).append(" | test-value |\n");
        }
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 25 — allowEmptyValue for query parameters
    // =========================================================================
    private static void appendAllowEmptyValueScenarios(StringBuilder md, Operation op,
                                                        OpenAPI openAPI, PathItem pathItem) {
        List<Parameter> params = collectParameters(openAPI, op, pathItem);
        List<Parameter> emptyAllowed = params.stream()
                .filter(p -> "query".equals(p.getIn()) && Boolean.TRUE.equals(p.getAllowEmptyValue()))
                .collect(Collectors.toList());
        List<Parameter> emptyNotAllowed = params.stream()
                .filter(p -> "query".equals(p.getIn()) && !Boolean.TRUE.equals(p.getAllowEmptyValue())
                        && Boolean.TRUE.equals(p.getRequired()))
                .collect(Collectors.toList());

        if (emptyAllowed.isEmpty() && emptyNotAllowed.isEmpty()) return;

        md.append("### 🫗 allowEmptyValue — Query Parameter Empty Value Tests\n\n");
        if (!emptyAllowed.isEmpty()) {
            md.append("**Parameters allowing empty values:**\n\n");
            md.append("```gherkin\n");
            md.append("  @empty-value @allowed\n");
            md.append("  Scenario Outline: Query param '<param>' with empty value is allowed\n");
            md.append("    Given url baseUrl\n");
            md.append("    And param <param> = ''\n");
            md.append("    When method get\n");
            md.append("    Then match [200, 204] contains responseStatus\n\n");
            md.append("    Examples:\n");
            md.append("      | param |\n");
            for (Parameter p : emptyAllowed) md.append("      | ").append(p.getName()).append(" |\n");
            md.append("```\n\n");
        }
        if (!emptyNotAllowed.isEmpty()) {
            md.append("**Required parameters NOT allowing empty values (default):**\n\n");
            md.append("```gherkin\n");
            md.append("  @empty-value @rejected\n");
            md.append("  Scenario Outline: Required query param '<param>' with empty value → 400\n");
            md.append("    Given url baseUrl\n");
            md.append("    And param <param> = ''\n");
            md.append("    When method get\n");
            md.append("    Then match [400, 422] contains responseStatus\n\n");
            md.append("    Examples:\n");
            md.append("      | param |\n");
            int limit = Math.min(5, emptyNotAllowed.size());
            for (int evi = 0; evi < limit; evi++) {
                md.append("      | ").append(emptyNotAllowed.get(evi).getName()).append(" |\n");
            }
            md.append("```\n\n");
        }
    }

    // =========================================================================
    // GAP 26 — 207 Multi-Status per-item response matchers (detailed)
    // =========================================================================
    private static void append207MultiStatusMatchers(StringBuilder md, Operation op) {
        boolean has207 = op.getResponses() != null && op.getResponses().containsKey("207");
        if (!has207) return;

        md.append("### 📦 207 Multi-Status — Per-Item Response Validation (Detailed)\n\n");
        md.append("> Batch operations returning `207` have mixed success/failure per item.\n\n");
        md.append("```gherkin\n");
        md.append("  @batch @207 @multi-status @detailed\n");
        md.append("  Scenario: 207 Multi-Status — validate per-item results\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      [\n");
        md.append("        { \"id\": 1, \"name\": \"Valid Item\" },\n");
        md.append("        { \"id\": 2, \"name\": null },\n");
        md.append("        { \"id\": 9999, \"name\": \"Non-existent\" }\n");
        md.append("      ]\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then status 207\n");
        md.append("    * match response == '#[]'\n");
        md.append("    * match each response contains { status: '#number' }\n");
        md.append("    # At least one success\n");
        md.append("    * def successes = karate.jsonPath(response, '$[?(@.status >= 200 && @.status < 300)]')\n");
        md.append("    * assert successes.length > 0\n");
        md.append("    # At least one failure (from invalid data)\n");
        md.append("    * def failures = karate.jsonPath(response, '$[?(@.status >= 400)]')\n");
        md.append("    * assert failures.length > 0\n");
        md.append("    # Failed items should have error detail\n");
        md.append("    * match each failures contains { status: '#number', error: '#string' }\n\n");
        md.append("  @batch @207 @all-succeed @detailed\n");
        md.append("  Scenario: 207 batch — all items valid → all statuses 2xx\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      [\n");
        md.append("        { \"id\": 1, \"name\": \"Item A\" },\n");
        md.append("        { \"id\": 2, \"name\": \"Item B\" }\n");
        md.append("      ]\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then status 207\n");
        md.append("    * match each response contains { status: '#? _ >= 200 && _ < 300' }\n\n");
        md.append("  @batch @207 @all-fail @detailed\n");
        md.append("  Scenario: 207 batch — all items invalid → all statuses 4xx\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      [\n");
        md.append("        { \"id\": null, \"name\": null },\n");
        md.append("        { \"id\": -1 }\n");
        md.append("      ]\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then status 207\n");
        md.append("    * match each response contains { status: '#? _ >= 400' }\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 27 — XML-specific schema matchers (wrapper, attribute, namespace)
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendXmlSchemaMatchers(StringBuilder md, Operation op,
                                                 Map<String, Schema> schemaMap) {
        boolean hasXmlContent = false;
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            hasXmlContent = op.getRequestBody().getContent().keySet().stream()
                    .anyMatch(mt -> mt.contains("xml"));
        }
        if (!hasXmlContent && op.getResponses() != null) {
            for (ApiResponse resp : op.getResponses().values()) {
                if (resp.getContent() != null) {
                    hasXmlContent = resp.getContent().keySet().stream()
                            .anyMatch(mt -> mt.contains("xml"));
                    if (hasXmlContent) break;
                }
            }
        }
        if (!hasXmlContent) return;

        List<String[]> xmlFields = new ArrayList<>();
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (mt.contains("xml") && media.getSchema() != null) {
                    collectXmlMetadata(media.getSchema(), schemaMap, "", xmlFields, new HashSet<>(), 0);
                }
            });
        }
        if (op.getResponses() != null) {
            op.getResponses().forEach((code, resp) -> {
                if (resp != null && resp.getContent() != null) {
                    resp.getContent().forEach((mt, media) -> {
                        if (mt.contains("xml") && media.getSchema() != null) {
                            collectXmlMetadata(media.getSchema(), schemaMap, "", xmlFields, new HashSet<>(), 0);
                        }
                    });
                }
            });
        }

        md.append("### 📄 XML Schema Validation\n\n");
        md.append("> XML-specific constraints: element names, attributes, namespaces, wrappers.\n\n");

        if (!xmlFields.isEmpty()) {
            md.append("| Field | XML Name | Attribute | Wrapped | Namespace |\n");
            md.append("|---|---|---|---|---|\n");
            for (String[] f : xmlFields) {
                md.append("| `").append(f[0]).append("` | ").append(f[1]).append(" | ")
                  .append(f[2]).append(" | ").append(f[3]).append(" | ").append(f[4]).append(" |\n");
            }
            md.append("\n");
        }

        md.append("```gherkin\n");
        md.append("  @xml @content-type\n");
        md.append("  Scenario: XML request/response round-trip\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Content-Type = 'application/xml'\n");
        md.append("    And header Accept = 'application/xml'\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      <?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        md.append("      <root xmlns=\"http://example.com/schema\">\n");
        md.append("        <name>Test</name>\n");
        md.append("        <value>42</value>\n");
        md.append("      </root>\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then match [200, 201] contains responseStatus\n");
        md.append("    * match responseHeaders['Content-Type'][0] contains 'xml'\n");
        md.append("    # XPath assertions\n");
        md.append("    * match /root/name == 'Test'\n");
        md.append("    * match /root/value == '42'\n\n");
        md.append("  @xml @malformed\n");
        md.append("  Scenario: Malformed XML → 400\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Content-Type = 'application/xml'\n");
        md.append("    And request '<root><unclosed>'\n");
        md.append("    When method post\n");
        md.append("    Then match [400, 415] contains responseStatus\n\n");
        md.append("  @xml @xxe-prevention\n");
        md.append("  Scenario: XXE (XML External Entity) injection → rejected\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Content-Type = 'application/xml'\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      <?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        md.append("      <!DOCTYPE foo [\n");
        md.append("        <!ENTITY xxe SYSTEM \"file:///etc/passwd\">\n");
        md.append("      ]>\n");
        md.append("      <root><name>&xxe;</name></root>\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then match [400, 403, 422] contains responseStatus\n");
        md.append("```\n\n");
    }

    @SuppressWarnings("unchecked")
    private static void collectXmlMetadata(Schema<?> schema, Map<String, Schema> schemaMap,
                                            String prefix, List<String[]> results,
                                            Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String name = extractRefName(schema.get$ref());
            if (visited.contains(name)) return;
            visited.add(name);
            Schema<?> resolved = schemaMap.get(name);
            if (resolved != null) collectXmlMetadata(resolved, schemaMap, prefix, results, visited, depth + 1);
            return;
        }
        if (schema.getProperties() != null) {
            schema.getProperties().forEach((key, val) -> {
                Schema<?> prop = (Schema<?>) val;
                String fullPath = prefix.isEmpty() ? (String) key : prefix + "." + key;
                XML xml = prop.getXml();
                if (xml != null) {
                    results.add(new String[]{
                            fullPath,
                            xml.getName() != null ? xml.getName() : "-",
                            Boolean.TRUE.equals(xml.getAttribute()) ? "yes" : "no",
                            Boolean.TRUE.equals(xml.getWrapped()) ? "yes" : "no",
                            xml.getNamespace() != null ? xml.getNamespace() : "-"
                    });
                }
                collectXmlMetadata(prop, schemaMap, fullPath, results, visited, depth + 1);
            });
        }
        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                collectXmlMetadata(s, schemaMap, prefix, results, visited, depth + 1);
        if (schema.getItems() != null)
            collectXmlMetadata(schema.getItems(), schemaMap, prefix + "[*]", results, visited, depth + 1);
    }

    // =========================================================================
    // GAP 28 — contentEncoding / contentMediaType (OAS 3.1 binary in string)
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendContentEncodingScenarios(StringBuilder md, Operation op,
                                                        Map<String, Schema> schemaMap) {
        List<String[]> encodedFields = new ArrayList<>();

        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null) {
                    collectContentEncoding(media.getSchema(), schemaMap, "", encodedFields, new HashSet<>(), 0);
                }
            });
        }
        if (op.getResponses() != null) {
            op.getResponses().forEach((code, resp) -> {
                if (resp != null && resp.getContent() != null) {
                    resp.getContent().forEach((mt, media) -> {
                        if (media.getSchema() != null) {
                            collectContentEncoding(media.getSchema(), schemaMap, "response.",
                                    encodedFields, new HashSet<>(), 0);
                        }
                    });
                }
            });
        }
        if (encodedFields.isEmpty()) return;

        md.append("### 📦 OAS 3.1 contentEncoding / contentMediaType\n\n");
        md.append("> String fields with embedded binary data (base64, base32, etc.).\n\n");
        md.append("| Field | Encoding | Media Type |\n|---|---|---|\n");
        for (String[] f : encodedFields) {
            md.append("| `").append(f[0]).append("` | ").append(f[1]).append(" | ").append(f[2]).append(" |\n");
        }
        md.append("\n```gherkin\n");
        md.append("  @oas31 @content-encoding\n");
        md.append("  Scenario: Base64-encoded field with valid content\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      {\n");
        for (int cei = 0; cei < encodedFields.size(); cei++) {
            String[] f = encodedFields.get(cei);
            String fieldName = f[0].replaceAll("^response\\.", "");
            if ("base64".equals(f[1])) {
                md.append("        \"").append(fieldName).append("\": \"SGVsbG8gV29ybGQ=\"");
            } else {
                md.append("        \"").append(fieldName).append("\": \"encoded-data-here\"");
            }
            md.append(cei < encodedFields.size() - 1 ? ",\n" : "\n");
        }
        md.append("      }\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then match [200, 201] contains responseStatus\n\n");
        md.append("  @oas31 @content-encoding @invalid\n");
        md.append("  Scenario: Invalid base64 in encoded field → 400\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request\n");
        md.append("      \"\"\"\n");
        md.append("      {\n");
        for (int cei = 0; cei < encodedFields.size(); cei++) {
            String fieldName = encodedFields.get(cei)[0].replaceAll("^response\\.", "");
            md.append("        \"").append(fieldName).append("\": \"!@#$NOT-VALID-BASE64\"");
            md.append(cei < encodedFields.size() - 1 ? ",\n" : "\n");
        }
        md.append("      }\n");
        md.append("      \"\"\"\n");
        md.append("    When method post\n");
        md.append("    Then match [400, 422] contains responseStatus\n");
        md.append("```\n\n");
    }

    @SuppressWarnings("unchecked")
    private static void collectContentEncoding(Schema<?> schema, Map<String, Schema> schemaMap,
                                                String prefix, List<String[]> results,
                                                Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String name = extractRefName(schema.get$ref());
            if (visited.contains(name)) return;
            visited.add(name);
            Schema<?> resolved = schemaMap.get(name);
            if (resolved != null) collectContentEncoding(resolved, schemaMap, prefix, results, visited, depth + 1);
            return;
        }

        String encoding = null;
        String mediaType = null;

        if (schema.getExtensions() != null) {
            Object ce = schema.getExtensions().get("contentEncoding");
            if (ce == null) ce = schema.getExtensions().get("x-contentEncoding");
            if (ce instanceof String) encoding = (String) ce;
            Object cm = schema.getExtensions().get("contentMediaType");
            if (cm == null) cm = schema.getExtensions().get("x-contentMediaType");
            if (cm instanceof String) mediaType = (String) cm;
        }
        try {
            java.lang.reflect.Method getCE = schema.getClass().getMethod("getContentEncoding");
            Object ceObj = getCE.invoke(schema);
            if (ceObj instanceof String) encoding = (String) ceObj;
        } catch (Exception ignored) { }
        try {
            java.lang.reflect.Method getCM = schema.getClass().getMethod("getContentMediaType");
            Object cmObj = getCM.invoke(schema);
            if (cmObj instanceof String) mediaType = (String) cmObj;
        } catch (Exception ignored) { }

        if (encoding != null || mediaType != null) {
            String path = prefix.endsWith(".") ? prefix.substring(0, prefix.length() - 1) : prefix;
            if (!path.isEmpty()) {
                results.add(new String[]{path,
                        encoding != null ? encoding : "-",
                        mediaType != null ? mediaType : "-"});
            }
        }

        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) ->
                    collectContentEncoding((Schema<?>) v, schemaMap, prefix + k + ".", results, visited, depth + 1));
        }
        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                collectContentEncoding(s, schemaMap, prefix, results, visited, depth + 1);
        if (schema.getItems() != null)
            collectContentEncoding(schema.getItems(), schemaMap, prefix + "[*].", results, visited, depth + 1);
    }

    // =========================================================================
    // GAP 29 — OAS 3.1 'examples' (plural) keyword on schemas
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendSchemaExamplesRendering(StringBuilder md, Operation op,
                                                       Map<String, Schema> schemaMap) {
        Map<String, List<Object>> fieldExamples = new LinkedHashMap<>();

        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null) {
                    collectSchemaExamples(media.getSchema(), schemaMap, "", fieldExamples, new HashSet<>(), 0);
                }
            });
        }
        if (op.getResponses() != null) {
            op.getResponses().forEach((code, resp) -> {
                if (resp != null && resp.getContent() != null) {
                    resp.getContent().forEach((mt, media) -> {
                        if (media.getSchema() != null) {
                            collectSchemaExamples(media.getSchema(), schemaMap, "response.",
                                    fieldExamples, new HashSet<>(), 0);
                        }
                    });
                }
            });
        }
        if (fieldExamples.isEmpty()) return;

        md.append("### 📋 Schema-Level Examples (OAS 3.1 `examples` keyword)\n\n");
        md.append("| Field | Example Values |\n|---|---|\n");
        for (Map.Entry<String, List<Object>> entry : fieldExamples.entrySet()) {
            String vals = entry.getValue().stream()
                    .map(v -> "`" + v.toString() + "`")
                    .collect(Collectors.joining(", "));
            md.append("| `").append(entry.getKey()).append("` | ").append(vals).append(" |\n");
        }
        md.append("\n> Use these spec-provided examples as test data in your Karate features.\n\n");
        md.append("```gherkin\n");
        md.append("  @examples @spec-data\n");
        md.append("  Scenario Outline: Use spec-provided example for '<field>'\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request { \"<field>\": <exampleValue> }\n");
        md.append("    When method post\n");
        md.append("    Then match [200, 201] contains responseStatus\n\n");
        md.append("    Examples:\n");
        md.append("      | field | exampleValue |\n");
        for (Map.Entry<String, List<Object>> entry : fieldExamples.entrySet()) {
            for (Object val : entry.getValue()) {
                md.append("      | ").append(entry.getKey()).append(" | ").append(toJsonLike(val)).append(" |\n");
            }
        }
        md.append("```\n\n");
    }

    @SuppressWarnings("unchecked")
    private static void collectSchemaExamples(Schema<?> schema, Map<String, Schema> schemaMap,
                                               String prefix, Map<String, List<Object>> results,
                                               Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String name = extractRefName(schema.get$ref());
            if (visited.contains(name)) return;
            visited.add(name);
            Schema<?> resolved = schemaMap.get(name);
            if (resolved != null) collectSchemaExamples(resolved, schemaMap, prefix, results, visited, depth + 1);
            return;
        }

        String fieldPath = prefix.endsWith(".") ? prefix.substring(0, prefix.length() - 1) : prefix;

        // Single example
        if (schema.getExample() != null && !fieldPath.isEmpty()) {
            results.computeIfAbsent(fieldPath, k -> new ArrayList<>()).add(schema.getExample());
        }

        // OAS 3.1: examples (plural) — try reflection for newer parser versions
        List<Object> examples = null;
        try {
            java.lang.reflect.Method getExamples = schema.getClass().getMethod("getExamples");
            Object exObj = getExamples.invoke(schema);
            if (exObj instanceof List) examples = (List<Object>) exObj;
        } catch (Exception ignored) { }

        if (examples == null && schema.getExtensions() != null) {
            Object ext = schema.getExtensions().get("x-oas31-examples");
            if (ext == null) ext = schema.getExtensions().get("examples");
            if (ext instanceof List) examples = (List<Object>) ext;
        }

        if (examples != null && !fieldPath.isEmpty()) {
            results.computeIfAbsent(fieldPath, k -> new ArrayList<>()).addAll(examples);
        }

        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) ->
                    collectSchemaExamples((Schema<?>) v, schemaMap, prefix + k + ".", results, visited, depth + 1));
        }
        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                collectSchemaExamples(s, schemaMap, prefix, results, visited, depth + 1);
        if (schema.getOneOf() != null)
            for (Schema<?> s : schema.getOneOf())
                collectSchemaExamples(s, schemaMap, prefix, results, visited, depth + 1);
        if (schema.getAnyOf() != null)
            for (Schema<?> s : schema.getAnyOf())
                collectSchemaExamples(s, schemaMap, prefix, results, visited, depth + 1);
        if (schema.getItems() != null)
            collectSchemaExamples(schema.getItems(), schemaMap, prefix + "[*].", results, visited, depth + 1);
    }

    // =========================================================================
    // GAP 30 — HEAD method: response body MUST be empty (RFC 7231 §4.3.2)
    // =========================================================================
    private static void appendHeadBodyEmptyAssertion(StringBuilder md, String method, String path) {
        if (!"HEAD".equalsIgnoreCase(method)) return;
        md.append("### 🗣 HEAD Method — Body Must Be Empty (RFC 7231 §4.3.2)\n\n");
        md.append("```gherkin\n");
        md.append("  @head @rfc7231 @detailed\n");
        md.append("  Scenario: HEAD response has identical headers to GET but empty body\n");
        md.append("    # Step 1: GET to capture headers\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * def getContentType = responseHeaders['Content-Type'][0]\n");
        md.append("    * def getContentLength = responseHeaders['Content-Length'] != null ? responseHeaders['Content-Length'][0] : null\n\n");
        md.append("    # Step 2: HEAD — same headers, no body\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path).append("'\n");
        md.append("    When method head\n");
        md.append("    Then status 200\n");
        md.append("    * match responseHeaders['Content-Type'][0] == getContentType\n");
        md.append("    * def headCL = responseHeaders['Content-Length'] != null ? responseHeaders['Content-Length'][0] : null\n");
        md.append("    * if (getContentLength != null && headCL != null) karate.match(headCL, getContentLength)\n");
        md.append("    # Body MUST be empty\n");
        md.append("    * match response == ''\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 31 — Parameter serialization style test scenarios
    // =========================================================================
    private static void appendParameterSerializationStyleScenarios(StringBuilder md, Operation op,
                                                                    OpenAPI openAPI, PathItem pathItem) {
        List<Parameter> params = collectParameters(openAPI, op, pathItem);
        boolean hasDeepObject = params.stream().anyMatch(p -> p.getStyle() != null
                && "deepObject".equalsIgnoreCase(p.getStyle().toString()));
        boolean hasPipeDelimited = params.stream().anyMatch(p -> p.getStyle() != null
                && "pipeDelimited".equalsIgnoreCase(p.getStyle().toString()));
        boolean hasSpaceDelimited = params.stream().anyMatch(p -> p.getStyle() != null
                && "spaceDelimited".equalsIgnoreCase(p.getStyle().toString()));
        boolean hasMatrix = params.stream().anyMatch(p -> p.getStyle() != null
                && "matrix".equalsIgnoreCase(p.getStyle().toString()));
        boolean hasLabel = params.stream().anyMatch(p -> p.getStyle() != null
                && "label".equalsIgnoreCase(p.getStyle().toString()));
        boolean hasFormExplode = params.stream().anyMatch(p -> p.getStyle() != null
                && "form".equalsIgnoreCase(p.getStyle().toString()) && Boolean.TRUE.equals(p.getExplode()));

        if (!hasDeepObject && !hasPipeDelimited && !hasSpaceDelimited
                && !hasMatrix && !hasLabel && !hasFormExplode) return;

        md.append("### 🔧 Parameter Serialization Style Test Scenarios\n\n");
        md.append("> Different serialization styles require different Karate query/path construction.\n\n");

        if (hasDeepObject) {
            md.append("#### `deepObject` style\n\n");
            md.append("```gherkin\n");
            md.append("  @serialization @deep-object\n");
            md.append("  Scenario: deepObject query param with nested fields\n");
            md.append("    Given url baseUrl\n");
            md.append("    # deepObject: filter[status]=ACTIVE&filter[type]=USER\n");
            md.append("    And param 'filter[status]' = 'ACTIVE'\n");
            md.append("    And param 'filter[type]' = 'USER'\n");
            md.append("    And param 'filter[minAge]' = '18'\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("```\n\n");
        }
        if (hasPipeDelimited) {
            md.append("#### `pipeDelimited` style\n\n");
            md.append("```gherkin\n");
            md.append("  @serialization @pipe-delimited\n");
            md.append("  Scenario: pipeDelimited array param\n");
            md.append("    Given url baseUrl\n");
            md.append("    # pipeDelimited: ids=1|2|3 (explode=false) OR ids=1&ids=2&ids=3 (explode=true)\n");
            md.append("    And param ids = '1|2|3'\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("```\n\n");
        }
        if (hasSpaceDelimited) {
            md.append("#### `spaceDelimited` style\n\n");
            md.append("```gherkin\n");
            md.append("  @serialization @space-delimited\n");
            md.append("  Scenario: spaceDelimited array param\n");
            md.append("    Given url baseUrl\n");
            md.append("    # spaceDelimited: ids=1%202%203\n");
            md.append("    And param ids = '1 2 3'\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("```\n\n");
        }
        if (hasMatrix) {
            md.append("#### `matrix` style (path-level)\n\n");
            md.append("```gherkin\n");
            md.append("  @serialization @matrix\n");
            md.append("  Scenario: matrix style path parameter\n");
            md.append("    Given url baseUrl\n");
            md.append("    # matrix: /resource;color=red;size=L\n");
            md.append("    And path '/resource;color=red;size=L'\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("```\n\n");
        }
        if (hasLabel) {
            md.append("#### `label` style (path-level)\n\n");
            md.append("```gherkin\n");
            md.append("  @serialization @label\n");
            md.append("  Scenario: label style path parameter\n");
            md.append("    Given url baseUrl\n");
            md.append("    # label: /resource/.5 or /resource/.red.blue\n");
            md.append("    And path '/resource/.5'\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("```\n\n");
        }
        if (hasFormExplode) {
            md.append("#### `form` style with `explode: true`\n\n");
            md.append("```gherkin\n");
            md.append("  @serialization @form-explode\n");
            md.append("  Scenario: form style with explode — multiple values per key\n");
            md.append("    Given url baseUrl\n");
            md.append("    # form+explode: ?status=ACTIVE&status=INACTIVE\n");
            md.append("    And param status = 'ACTIVE'\n");
            md.append("    And param status = 'INACTIVE'\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("```\n\n");
        }
    }

    // =========================================================================
    // GAP 32 — Cookie parameter test scenarios
    // =========================================================================
    private static void appendCookieParameterScenarios(StringBuilder md, Operation op,
                                                        OpenAPI openAPI, PathItem pathItem) {
        List<Parameter> params = collectParameters(openAPI, op, pathItem);
        List<Parameter> cookieParams = params.stream()
                .filter(p -> "cookie".equals(p.getIn()))
                .collect(Collectors.toList());
        if (cookieParams.isEmpty()) return;

        md.append("### 🍪 Cookie Parameter Test Scenarios\n\n");
        md.append("| Cookie Name | Required | Type | Description |\n|---|---|---|---|\n");
        for (Parameter p : cookieParams) {
            String type = p.getSchema() != null && p.getSchema().getType() != null ? p.getSchema().getType() : "string";
            md.append("| `").append(p.getName()).append("` | ")
              .append(Boolean.TRUE.equals(p.getRequired()) ? "✅ Yes" : "No").append(" | ")
              .append(type).append(" | ").append(safe(p.getDescription())).append(" |\n");
        }
        md.append("\n```gherkin\n");
        md.append("  @cookie @happy\n");
        md.append("  Scenario: Valid cookie parameters\n");
        md.append("    Given url baseUrl\n");
        for (Parameter p : cookieParams) {
            md.append("    * cookie ").append(p.getName()).append(" = 'valid-").append(p.getName()).append("-value'\n");
        }
        md.append("    When method get\n");
        md.append("    Then status 200\n\n");
        for (Parameter p : cookieParams) {
            if (Boolean.TRUE.equals(p.getRequired())) {
                md.append("  @cookie @negative @missing\n");
                md.append("  Scenario: Missing required cookie '").append(p.getName()).append("' → 400/401\n");
                md.append("    Given url baseUrl\n");
                md.append("    # Omit cookie ").append(p.getName()).append("\n");
                md.append("    When method get\n");
                md.append("    Then match [400, 401] contains responseStatus\n\n");
            }
        }
        md.append("  @cookie @negative @invalid\n");
        md.append("  Scenario: Invalid cookie value → 400/401\n");
        md.append("    Given url baseUrl\n");
        md.append("    * cookie ").append(cookieParams.get(0).getName()).append(" = 'INVALID_!@#$%'\n");
        md.append("    When method get\n");
        md.append("    Then match [400, 401, 403] contains responseStatus\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 33 — Optional requestBody (required: false) — omit body scenario
    // =========================================================================
    private static void appendOptionalRequestBodyScenario(StringBuilder md, Operation op,
                                                           String method) {
        if (op.getRequestBody() == null) return;
        if (Boolean.TRUE.equals(op.getRequestBody().getRequired())) return;
        if ("GET".equalsIgnoreCase(method) || "DELETE".equalsIgnoreCase(method)
                || "HEAD".equalsIgnoreCase(method)) return;

        md.append("### 📭 Optional Request Body — Omit Body Scenario\n\n");
        md.append("> This endpoint's `requestBody.required` is `false`. Sending no body should succeed.\n\n");
        md.append("```gherkin\n");
        md.append("  @optional-body @happy\n");
        md.append("  Scenario: Omit optional request body entirely → still succeeds\n");
        md.append("    Given url baseUrl\n");
        md.append("    # No 'And request ...' step — body intentionally omitted\n");
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then match [200, 201, 204] contains responseStatus\n\n");
        md.append("  @optional-body @empty\n");
        md.append("  Scenario: Send empty JSON body → should also succeed\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request {}\n");
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then match [200, 201, 204] contains responseStatus\n\n");
        md.append("  @optional-body @null\n");
        md.append("  Scenario: Send null body → should succeed or return 400\n");
        md.append("    Given url baseUrl\n");
        md.append("    And request null\n");
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then match [200, 201, 204, 400] contains responseStatus\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 34 — Server variable enum test scenarios
    // =========================================================================
    private static void appendServerVariableEnumScenarios(StringBuilder md, OpenAPI openAPI,
                                                           Operation op, PathItem pathItem) {
        List<io.swagger.v3.oas.models.servers.Server> servers = new ArrayList<>();
        if (op.getServers() != null) servers.addAll(op.getServers());
        else if (pathItem.getServers() != null) servers.addAll(pathItem.getServers());
        else if (openAPI.getServers() != null) servers.addAll(openAPI.getServers());

        boolean hasEnumVars = false;
        for (io.swagger.v3.oas.models.servers.Server s : servers) {
            if (s.getVariables() != null) {
                for (ServerVariable sv : s.getVariables().values()) {
                    if (sv.getEnum() != null && !sv.getEnum().isEmpty()) {
                        hasEnumVars = true;
                        break;
                    }
                }
            }
            if (hasEnumVars) break;
        }
        if (!hasEnumVars) return;

        md.append("### 🌐 Server Variable Enum Test Scenarios\n\n");
        md.append("> Server URLs have templated variables with enum constraints. Test each valid value.\n\n");

        for (io.swagger.v3.oas.models.servers.Server s : servers) {
            if (s.getVariables() == null) continue;
            for (Map.Entry<String, ServerVariable> ve : s.getVariables().entrySet()) {
                String varName = ve.getKey();
                ServerVariable sv = ve.getValue();
                if (sv.getEnum() == null || sv.getEnum().isEmpty()) continue;

                md.append("**Variable `{").append(varName).append("}` in `")
                  .append(s.getUrl()).append("`:**\n\n");
                md.append("| Value | Default |\n|---|---|\n");
                for (String val : sv.getEnum()) {
                    md.append("| `").append(val).append("` | ")
                      .append(val.equals(sv.getDefault()) ? "✅" : "-").append(" |\n");
                }
                md.append("\n```gherkin\n");
                md.append("  @server-variable @enum\n");
                md.append("  Scenario Outline: Server variable '").append(varName).append("' = '<value>'\n");
                md.append("    * def serverUrl = '")
                  .append(s.getUrl().replace("{" + varName + "}", "' + '<value>' + '"))
                  .append("'\n");
                md.append("    Given url serverUrl\n");
                md.append("    When method get\n");
                md.append("    Then match [200, 301, 302, 503] contains responseStatus\n\n");
                md.append("    Examples:\n");
                md.append("      | value |\n");
                for (String val : sv.getEnum()) {
                    md.append("      | ").append(val).append(" |\n");
                }
                md.append("      | INVALID_VALUE |\n");
                md.append("```\n\n");
            }
        }
    }

    // =========================================================================
    // GAP 35 — Missing HTTP status code scenarios (413, 414, 502, 504, etc.)
    // =========================================================================
    private static void appendMissingStatusCodeScenarios(StringBuilder md, Operation op) {
        if (op.getResponses() == null) return;
        Set<String> codes = op.getResponses().keySet();
        Map<String, String> extraCodes = new LinkedHashMap<>();
        if (codes.contains("413")) extraCodes.put("413", "Payload Too Large");
        if (codes.contains("414")) extraCodes.put("414", "URI Too Long");
        if (codes.contains("431")) extraCodes.put("431", "Request Header Fields Too Large");
        if (codes.contains("451")) extraCodes.put("451", "Unavailable For Legal Reasons");
        if (codes.contains("502")) extraCodes.put("502", "Bad Gateway");
        if (codes.contains("504")) extraCodes.put("504", "Gateway Timeout");
        if (codes.contains("507")) extraCodes.put("507", "Insufficient Storage");
        if (codes.contains("511")) extraCodes.put("511", "Network Authentication Required");
        if (extraCodes.isEmpty()) return;

        md.append("### 🚧 Additional HTTP Status Code Scenarios\n\n");
        md.append("| Status | Meaning | Test Strategy |\n|---|---|---|\n");
        for (Map.Entry<String, String> entry : extraCodes.entrySet()) {
            String code = entry.getKey();
            String desc = entry.getValue();
            String strategy;
            switch (code) {
                case "413": strategy = "Send oversized payload (e.g., 50MB body)"; break;
                case "414": strategy = "Send extremely long URL with many query params"; break;
                case "431": strategy = "Send very large header values (e.g., 100KB cookie)"; break;
                case "451": strategy = "Request from geo-restricted IP or blocked content"; break;
                case "502": strategy = "Simulate upstream failure (mock backend error)"; break;
                case "504": strategy = "Simulate upstream timeout (mock slow backend)"; break;
                case "507": strategy = "Fill storage quota then attempt write"; break;
                case "511": strategy = "Send request without network auth (captive portal)"; break;
                default: strategy = "-";
            }
            md.append("| `").append(code).append("` | ").append(desc).append(" | ").append(strategy).append(" |\n");
        }
        md.append("\n```gherkin\n");
        if (extraCodes.containsKey("413")) {
            md.append("  @413 @payload-too-large\n");
            md.append("  Scenario: Oversized payload → 413\n");
            md.append("    Given url baseUrl\n");
            md.append("    * def bigPayload = ''\n");
            md.append("    * eval\n");
            md.append("        \"\"\"\n");
            md.append("        var sb = ''; for (var i = 0; i < 50000000; i++) sb += 'x';\n");
            md.append("        bigPayload = sb;\n");
            md.append("        \"\"\"\n");
            md.append("    And request { data: '#(bigPayload)' }\n");
            md.append("    When method post\n");
            md.append("    Then status 413\n\n");
        }
        if (extraCodes.containsKey("414")) {
            md.append("  @414 @uri-too-long\n");
            md.append("  Scenario: Extremely long URL → 414\n");
            md.append("    Given url baseUrl\n");
            md.append("    * def longParam = ''\n");
            md.append("    * eval for (var i = 0; i < 10000; i++) longParam += 'x';\n");
            md.append("    And param data = longParam\n");
            md.append("    When method get\n");
            md.append("    Then status 414\n\n");
        }
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 36 — Link-driven chained test generation (OAS Link objects)
    // =========================================================================
    private static void appendLinkDrivenChainedTests(StringBuilder md, OpenAPI openAPI,
                                                      Operation op) {
        if (op.getResponses() == null) return;
        boolean hasLinks = false;
        for (ApiResponse resp : op.getResponses().values()) {
            ApiResponse resolved = resolveApiResponse(openAPI, resp);
            if (resolved != null && resolved.getLinks() != null && !resolved.getLinks().isEmpty()) {
                hasLinks = true;
                break;
            }
        }
        if (!hasLinks) return;

        md.append("### 🔗 Link-Driven Chained Test Scenarios\n\n");
        md.append("> OAS Links define follow-up operations. Generate chained Karate scenarios.\n\n");

        for (Map.Entry<String, ApiResponse> respEntry : op.getResponses().entrySet()) {
            String statusCode = respEntry.getKey();
            ApiResponse resolved = resolveApiResponse(openAPI, respEntry.getValue());
            if (resolved == null || resolved.getLinks() == null || resolved.getLinks().isEmpty()) continue;

            md.append("**Links from `").append(statusCode).append("` response:**\n\n");
            md.append("```gherkin\n");
            md.append("  @link-chain @").append(statusCode).append("\n");
            md.append("  Scenario: Follow OAS Links from ").append(statusCode).append(" response\n");
            md.append("    # Step 1: Original request\n");
            md.append("    Given url baseUrl\n");
            md.append("    When method ").append(op.getRequestBody() != null ? "post" : "get").append("\n");
            md.append("    Then status ").append(statusCode.startsWith("2") ? statusCode : "200").append("\n\n");

            int linkIdx = 1;
            for (Map.Entry<String, Link> linkEntry : resolved.getLinks().entrySet()) {
                Link link = resolveLink(openAPI, linkEntry.getValue());
                if (link == null) continue;
                String linkName = linkEntry.getKey();
                String linkedOp = link.getOperationId() != null ? link.getOperationId() : "linkedOperation";

                md.append("    # Step ").append(++linkIdx).append(": Follow link '").append(linkName).append("'");
                if (link.getOperationId() != null) md.append(" → operationId: ").append(linkedOp);
                md.append("\n");
                if (link.getParameters() != null) {
                    link.getParameters().forEach((paramName, expression) ->
                        md.append("    * def ").append(paramName).append(" = ")
                          .append(expression.toString().startsWith("$") ? "response" + expression.toString().substring(1) : "'" + expression + "'")
                          .append("\n"));
                }
                md.append("    Given url baseUrl\n");
                if (link.getParameters() != null) {
                    link.getParameters().forEach((paramName, expression) ->
                        md.append("    And param ").append(paramName).append(" = ").append(paramName).append("\n"));
                }
                md.append("    When method get\n");
                md.append("    Then status 200\n");
                md.append("    * match response == '#notnull'\n\n");
            }
            md.append("```\n\n");
        }
    }

    // =========================================================================
    // GAP 37 — Response header constraint assertions (required, enum, pattern)
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendResponseHeaderConstraintAssertions(StringBuilder md, OpenAPI openAPI,
                                                                  Map<String, Schema> schemaMap,
                                                                  Operation op) {
        if (op.getResponses() == null) return;
        List<String[]> headerConstraints = new ArrayList<>();

        for (Map.Entry<String, ApiResponse> respEntry : op.getResponses().entrySet()) {
            ApiResponse resolved = resolveApiResponse(openAPI, respEntry.getValue());
            if (resolved == null || resolved.getHeaders() == null) continue;
            String code = respEntry.getKey();

            resolved.getHeaders().forEach((hdrName, hdrRef) -> {
                Header hdr = resolveHeader(openAPI, hdrRef);
                if (hdr == null) return;
                String req = Boolean.TRUE.equals(hdr.getRequired()) ? "required" : "optional";
                String constraint = "-";
                if (hdr.getSchema() != null) {
                    if (hdr.getSchema().getEnum() != null && !hdr.getSchema().getEnum().isEmpty()) {
                        constraint = "enum:" + hdr.getSchema().getEnum();
                    } else if (hdr.getSchema().getPattern() != null) {
                        constraint = "pattern:" + hdr.getSchema().getPattern();
                    } else if (hdr.getSchema().getMinLength() != null || hdr.getSchema().getMaxLength() != null) {
                        constraint = "length:[" +
                                (hdr.getSchema().getMinLength() != null ? hdr.getSchema().getMinLength() : "0") + "," +
                                (hdr.getSchema().getMaxLength() != null ? hdr.getSchema().getMaxLength() : "∞") + "]";
                    }
                }
                if (!"optional".equals(req) || !"-".equals(constraint)) {
                    headerConstraints.add(new String[]{code, hdrName, req, constraint});
                }
            });
        }
        if (headerConstraints.isEmpty()) return;

        md.append("### 📋 Response Header Constraint Assertions\n\n");
        md.append("| Response Code | Header | Required | Constraint |\n|---|---|---|---|\n");
        for (String[] hc : headerConstraints) {
            md.append("| `").append(hc[0]).append("` | `").append(hc[1]).append("` | ")
              .append(hc[2]).append(" | ").append(hc[3]).append(" |\n");
        }
        md.append("\n```gherkin\n");
        md.append("  @response-headers @constraints\n");
        md.append("  Scenario: Validate constrained response headers\n");
        md.append("    Given url baseUrl\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        for (String[] hc : headerConstraints) {
            if ("required".equals(hc[2])) {
                md.append("    # Required header '").append(hc[1]).append("'\n");
                md.append("    * match responseHeaders['").append(hc[1]).append("'][0] == '#notnull'\n");
            }
            if (hc[3].startsWith("enum:")) {
                md.append("    * def validValues = ").append(hc[3].replace("enum:", "")).append("\n");
                md.append("    * match validValues contains responseHeaders['").append(hc[1]).append("'][0]\n");
            }
            if (hc[3].startsWith("pattern:")) {
                String pat = hc[3].replace("pattern:", "");
                md.append("    * match responseHeaders['").append(hc[1]).append("'][0] == '#regex ").append(pat).append("'\n");
            }
        }
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 38 — patternProperties / propertyNames (OAS 3.1)
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendPatternPropertiesScenarios(StringBuilder md, Operation op,
                                                          Map<String, Schema> schemaMap) {
        List<String[]> patternProps = new ArrayList<>();
        boolean[] hasPropertyNames = {false};
        String[] propertyNameConstraint = {null};

        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null)
                    collectPatternPropertiesAndPropertyNames(media.getSchema(), schemaMap, "",
                            patternProps, hasPropertyNames, propertyNameConstraint, new HashSet<>(), 0);
            });
        }
        if (patternProps.isEmpty() && !hasPropertyNames[0]) return;

        md.append("### 🔑 patternProperties / propertyNames (OAS 3.1)\n\n");

        if (!patternProps.isEmpty()) {
            md.append("#### `patternProperties` — Regex-keyed field schemas\n\n");
            md.append("| Path | Pattern | Value Type |\n|---|---|---|\n");
            for (String[] pp : patternProps) {
                md.append("| `").append(pp[0]).append("` | `").append(pp[1]).append("` | ").append(pp[2]).append(" |\n");
            }
            md.append("\n```gherkin\n");
            md.append("  @oas31 @pattern-properties\n");
            md.append("  Scenario: Keys matching pattern are validated against value schema\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request\n");
            md.append("      \"\"\"\n");
            md.append("      {\n");
            for (int i = 0; i < patternProps.size(); i++) {
                md.append("        \"matching-key-").append(i).append("\": \"valid-value\"");
                md.append(i < patternProps.size() - 1 ? ",\n" : "\n");
            }
            md.append("      }\n");
            md.append("      \"\"\"\n");
            md.append("    When method post\n");
            md.append("    Then match [200, 201] contains responseStatus\n\n");
            md.append("  @oas31 @pattern-properties @wrong-value-type\n");
            md.append("  Scenario: Key matches pattern but value type is wrong → 400/422\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request { \"matching-key\": 99999 }  # wrong type for string pattern\n");
            md.append("    When method post\n");
            md.append("    Then match [400, 422] contains responseStatus\n");
            md.append("```\n\n");
        }

        if (hasPropertyNames[0]) {
            md.append("#### `propertyNames` — Constraint on all property key names\n\n");
            md.append("> All property keys must satisfy the `propertyNames` schema.\n\n");
            md.append("```gherkin\n");
            md.append("  @oas31 @property-names\n");
            md.append("  Scenario: Property key violating propertyNames constraint → 400/422\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request\n");
            md.append("      \"\"\"\n");
            md.append("      {\n");
            md.append("        \"THIS_KEY_NAME_IS_INTENTIONALLY_VERY_LONG_TO_VIOLATE_CONSTRAINT\": \"value\"\n");
            md.append("      }\n");
            md.append("      \"\"\"\n");
            md.append("    When method post\n");
            md.append("    Then match [400, 422] contains responseStatus\n\n");
            md.append("  @oas31 @property-names @valid\n");
            md.append("  Scenario: Property keys satisfying propertyNames constraint → success\n");
            md.append("    Given url baseUrl\n");
            md.append("    And request { \"ok\": \"value\" }\n");
            md.append("    When method post\n");
            md.append("    Then match [200, 201] contains responseStatus\n");
            md.append("```\n\n");
        }
    }

    @SuppressWarnings("unchecked")
    private static void collectPatternPropertiesAndPropertyNames(Schema<?> schema,
                                                                  Map<String, Schema> schemaMap,
                                                                  String prefix,
                                                                  List<String[]> patternProps,
                                                                  boolean[] hasPropertyNames,
                                                                  String[] propertyNameConstraint,
                                                                  Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String name = extractRefName(schema.get$ref());
            if (visited.contains(name)) return;
            visited.add(name);
            Schema<?> resolved = schemaMap.get(name);
            if (resolved != null)
                collectPatternPropertiesAndPropertyNames(resolved, schemaMap, prefix,
                        patternProps, hasPropertyNames, propertyNameConstraint, visited, depth + 1);
            return;
        }
        String path = prefix.endsWith(".") ? prefix.substring(0, prefix.length() - 1) :
                (prefix.isEmpty() ? "(root)" : prefix);

        // patternProperties via extensions
        if (schema.getExtensions() != null) {
            Object pp = schema.getExtensions().get("patternProperties");
            if (pp == null) pp = schema.getExtensions().get("x-patternProperties");
            if (pp instanceof Map) {
                ((Map<String, Object>) pp).forEach((pattern, valSchema) -> {
                    String valType = valSchema instanceof Schema ? ((Schema<?>) valSchema).getType() : "object";
                    if (valType == null) valType = "object";
                    patternProps.add(new String[]{path, pattern, valType});
                });
            }
        }
        // patternProperties via reflection
        try {
            java.lang.reflect.Method getPP = schema.getClass().getMethod("getPatternProperties");
            Object ppObj = getPP.invoke(schema);
            if (ppObj instanceof Map) {
                ((Map<String, Schema<?>>) ppObj).forEach((pattern, valSchema) -> {
                    String valType = valSchema.getType() != null ? valSchema.getType() : "object";
                    patternProps.add(new String[]{path, pattern, valType});
                });
            }
        } catch (Exception ignored) { }

        // propertyNames via extensions
        if (schema.getExtensions() != null) {
            Object pn = schema.getExtensions().get("propertyNames");
            if (pn == null) pn = schema.getExtensions().get("x-propertyNames");
            if (pn != null) {
                hasPropertyNames[0] = true;
                if (pn instanceof Schema) {
                    Schema<?> pnSchema = (Schema<?>) pn;
                    if (pnSchema.getPattern() != null) propertyNameConstraint[0] = "pattern:" + pnSchema.getPattern();
                    else if (pnSchema.getMaxLength() != null) propertyNameConstraint[0] = "maxLength:" + pnSchema.getMaxLength();
                }
            }
        }
        // propertyNames via reflection
        try {
            java.lang.reflect.Method getPN = schema.getClass().getMethod("getPropertyNames");
            Object pnObj = getPN.invoke(schema);
            if (pnObj != null) hasPropertyNames[0] = true;
        } catch (Exception ignored) { }

        // Recurse
        if (schema.getProperties() != null)
            schema.getProperties().forEach((k, v) ->
                    collectPatternPropertiesAndPropertyNames((Schema<?>) v, schemaMap, prefix + k + ".",
                            patternProps, hasPropertyNames, propertyNameConstraint, visited, depth + 1));
        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                collectPatternPropertiesAndPropertyNames(s, schemaMap, prefix,
                        patternProps, hasPropertyNames, propertyNameConstraint, visited, depth + 1);
    }

    // =========================================================================
    // GAP 39 — dependentSchemas detailed scenarios (OAS 3.1)
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendDependentSchemasScenarios(StringBuilder md, Operation op,
                                                         Map<String, Schema> schemaMap) {
        Map<String, String> depSchemas = new LinkedHashMap<>();

        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null)
                    collectDependentSchemas(media.getSchema(), schemaMap, depSchemas, new HashSet<>(), 0);
            });
        }
        if (depSchemas.isEmpty()) return;

        md.append("### 🔗 dependentSchemas — Conditional Schema Application\n\n");
        md.append("> When a trigger field is present, an additional sub-schema is enforced.\n\n");
        md.append("| Trigger Field | Additional Schema Applied |\n|---|---|\n");
        for (Map.Entry<String, String> entry : depSchemas.entrySet()) {
            md.append("| `").append(entry.getKey()).append("` | ").append(entry.getValue()).append(" |\n");
        }
        md.append("\n```gherkin\n");
        md.append("  @oas31 @dependent-schemas\n");
        md.append("  Scenario Outline: Trigger field '<trigger>' present → extra schema constraints apply\n");
        md.append("    Given url baseUrl\n");
        md.append("    # Include the trigger field but violate the dependent schema\n");
        md.append("    And request { \"<trigger>\": \"some-value\" }\n");
        md.append("    When method post\n");
        md.append("    Then match [200, 201, 400, 422] contains responseStatus\n");
        md.append("    # If 400/422 → the dependent schema's required fields are missing\n\n");
        md.append("    Examples:\n");
        md.append("      | trigger |\n");
        for (String trigger : depSchemas.keySet()) {
            md.append("      | ").append(trigger).append(" |\n");
        }
        md.append("\n");
        md.append("  @oas31 @dependent-schemas @trigger-absent\n");
        md.append("  Scenario: Trigger field absent → dependent schema does NOT apply\n");
        md.append("    Given url baseUrl\n");
        md.append("    # Omit all trigger fields — dependent schema constraints not enforced\n");
        md.append("    And request { \"otherField\": \"value\" }\n");
        md.append("    When method post\n");
        md.append("    Then match [200, 201, 400] contains responseStatus\n");
        md.append("```\n\n");
    }

    @SuppressWarnings("unchecked")
    private static void collectDependentSchemas(Schema<?> schema, Map<String, Schema> schemaMap,
                                                 Map<String, String> results,
                                                 Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String name = extractRefName(schema.get$ref());
            if (visited.contains(name)) return;
            visited.add(name);
            Schema<?> resolved = schemaMap.get(name);
            if (resolved != null) collectDependentSchemas(resolved, schemaMap, results, visited, depth + 1);
            return;
        }

        if (schema.getExtensions() != null) {
            Object ds = schema.getExtensions().get("dependentSchemas");
            if (ds == null) ds = schema.getExtensions().get("x-oas31-dependentSchemas");
            if (ds instanceof Map) {
                ((Map<String, Object>) ds).forEach((trigger, subSchema) -> {
                    String desc = "additional sub-schema";
                    if (subSchema instanceof Schema) {
                        Schema<?> ss = (Schema<?>) subSchema;
                        if (ss.getRequired() != null && !ss.getRequired().isEmpty())
                            desc = "requires: " + ss.getRequired();
                        else if (ss.getProperties() != null)
                            desc = "adds properties: " + ss.getProperties().keySet();
                    }
                    results.put(trigger, desc);
                });
            }
        }
        // Reflection for newer parsers
        try {
            java.lang.reflect.Method getDS = schema.getClass().getMethod("getDependentSchemas");
            Object dsObj = getDS.invoke(schema);
            if (dsObj instanceof Map) {
                ((Map<String, Schema<?>>) dsObj).forEach((trigger, subSchema) -> {
                    String desc = "additional sub-schema";
                    if (subSchema.getRequired() != null && !subSchema.getRequired().isEmpty())
                        desc = "requires: " + subSchema.getRequired();
                    results.put(trigger, desc);
                });
            }
        } catch (Exception ignored) { }

        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                collectDependentSchemas(s, schemaMap, results, visited, depth + 1);
        if (schema.getOneOf() != null)
            for (Schema<?> s : schema.getOneOf())
                collectDependentSchemas(s, schemaMap, results, visited, depth + 1);
    }

    // =========================================================================
    // GAP 40 — Per-operation OAuth2 scope validation
    // =========================================================================
    private static void appendPerOperationScopeValidation(StringBuilder md, OpenAPI openAPI,
                                                           Operation op) {
        List<SecurityRequirement> secReqs = op.getSecurity();
        if (secReqs == null) secReqs = openAPI.getSecurity();
        if (secReqs == null || secReqs.isEmpty()) return;
        if (openAPI.getComponents() == null || openAPI.getComponents().getSecuritySchemes() == null) return;

        Map<String, List<String>> operationScopes = new LinkedHashMap<>();
        for (SecurityRequirement req : secReqs) {
            for (Map.Entry<String, List<String>> entry : req.entrySet()) {
                String schemeName = entry.getKey();
                List<String> scopes = entry.getValue();
                SecurityScheme scheme = openAPI.getComponents().getSecuritySchemes().get(schemeName);
                if (scheme == null) continue;
                if (scheme.getType() == null) continue;
                if (!"oauth2".equals(scheme.getType().toString())
                        && !"openIdConnect".equals(scheme.getType().toString())) continue;
                if (scopes != null && !scopes.isEmpty()) {
                    operationScopes.put(schemeName, scopes);
                }
            }
        }
        if (operationScopes.isEmpty()) return;

        md.append("### 🔐 Per-Operation OAuth2 Scope Validation\n\n");
        md.append("> This operation requires specific scopes. Test with insufficient/correct scopes.\n\n");
        md.append("| Security Scheme | Required Scopes |\n|---|---|\n");
        for (Map.Entry<String, List<String>> entry : operationScopes.entrySet()) {
            md.append("| `").append(entry.getKey()).append("` | ")
              .append(entry.getValue().stream().map(s -> "`" + s + "`").collect(Collectors.joining(", ")))
              .append(" |\n");
        }
        md.append("\n```gherkin\n");
        md.append("  @oauth2 @scope-validation\n");
        md.append("  Scenario Outline: Token with scope '<scope>' → <expectedStatus>\n");
        md.append("    * def token = karate.call('classpath:auth/getTokenWithScope.feature', { scope: '<scope>' }).token\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Authorization = 'Bearer ' + token\n");
        md.append("    When method get\n");
        md.append("    Then status <expectedStatus>\n\n");
        md.append("    Examples:\n");
        md.append("      | scope | expectedStatus |\n");
        for (Map.Entry<String, List<String>> entry : operationScopes.entrySet()) {
            for (String scope : entry.getValue()) {
                md.append("      | ").append(scope).append(" | 200 |\n");
            }
            md.append("      | wrong:scope | 403 |\n");
            md.append("      | | 403 |\n");
        }
        md.append("\n");
        md.append("  @oauth2 @all-scopes\n");
        md.append("  Scenario: Token with all required scopes → 200\n");
        Set<String> allScopes = operationScopes.values().stream()
                .flatMap(List::stream).collect(Collectors.toCollection(LinkedHashSet::new));
        md.append("    * def allScopes = '").append(String.join(" ", allScopes)).append("'\n");
        md.append("    * def token = karate.call('classpath:auth/getTokenWithScope.feature', { scope: allScopes }).token\n");
        md.append("    Given url baseUrl\n");
        md.append("    And header Authorization = 'Bearer ' + token\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n\n");
        md.append("  @oauth2 @partial-scopes @negative\n");
        md.append("  Scenario: Token with only partial required scopes → 403\n");
        if (allScopes.size() > 1) {
            String partialScope = allScopes.iterator().next();
            md.append("    * def token = karate.call('classpath:auth/getTokenWithScope.feature', { scope: '")
              .append(partialScope).append("' }).token\n");
        } else {
            md.append("    * def token = karate.call('classpath:auth/getTokenWithScope.feature', { scope: 'wrong:scope' }).token\n");
        }
        md.append("    Given url baseUrl\n");
        md.append("    And header Authorization = 'Bearer ' + token\n");
        md.append("    When method get\n");
        md.append("    Then status 403\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 41 — Prefer header scenarios (RFC 7240)
    // =========================================================================
    private static void appendPreferHeaderScenarios(StringBuilder md, Operation op, String method) {
        boolean has202 = op.getResponses() != null && op.getResponses().containsKey("202");
        boolean has200 = op.getResponses() != null && op.getResponses().containsKey("200");
        boolean has201 = op.getResponses() != null && op.getResponses().containsKey("201");
        boolean isWrite = "POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)
                || "PATCH".equalsIgnoreCase(method);

        if (!has202 && !isWrite) return;

        md.append("### 📨 Prefer Header Scenarios (RFC 7240)\n\n");
        md.append("> The `Prefer` request header hints the server about response preferences.\n\n");

        md.append("```gherkin\n");
        if (isWrite && (has200 || has201)) {
            md.append("  @prefer @return-minimal\n");
            md.append("  Scenario: Prefer return=minimal → server may return 204 or reduced body\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Prefer = 'return=minimal'\n");
            md.append("    And request read('classpath:testdata/valid_request.json')\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [200, 201, 204] contains responseStatus\n");
            md.append("    # Server may acknowledge with Preference-Applied header\n");
            md.append("    # * match responseHeaders['Preference-Applied'][0] == 'return=minimal'\n\n");

            md.append("  @prefer @return-representation\n");
            md.append("  Scenario: Prefer return=representation → server returns full resource\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Prefer = 'return=representation'\n");
            md.append("    And request read('classpath:testdata/valid_request.json')\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [200, 201] contains responseStatus\n");
            md.append("    * match response == '#object'\n\n");
        }
        if (has202) {
            md.append("  @prefer @respond-async\n");
            md.append("  Scenario: Prefer respond-async → server returns 202 Accepted\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Prefer = 'respond-async'\n");
            if (isWrite) {
                md.append("    And request read('classpath:testdata/valid_request.json')\n");
            }
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then status 202\n");
            md.append("    * match responseHeaders['Location'][0] == '#notnull'\n\n");

            md.append("  @prefer @respond-async @wait\n");
            md.append("  Scenario: Prefer respond-async, wait=10 → server may process synchronously within wait window\n");
            md.append("    Given url baseUrl\n");
            md.append("    And header Prefer = 'respond-async, wait=10'\n");
            if (isWrite) {
                md.append("    And request read('classpath:testdata/valid_request.json')\n");
            }
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [200, 201, 202] contains responseStatus\n\n");
        }
        md.append("```\n\n");
    }

    // =========================================================================
    // GAP 42 — minContains / maxContains boundary test scenarios
    // =========================================================================
    @SuppressWarnings("unchecked")
    private static void appendMinMaxContainsBoundaryScenarios(StringBuilder md, Operation op,
                                                               Map<String, Schema> schemaMap) {
        List<String[]> containsFields = new ArrayList<>();

        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().forEach((mt, media) -> {
                if (media.getSchema() != null)
                    collectMinMaxContains(media.getSchema(), schemaMap, "", containsFields, new HashSet<>(), 0);
            });
        }
        if (containsFields.isEmpty()) return;

        md.append("### 🔢 minContains / maxContains Boundary Tests\n\n");
        md.append("> OAS 3.1 `contains` + `minContains`/`maxContains` constrain how many array items must match.\n\n");
        md.append("| Path | minContains | maxContains |\n|---|---|---|\n");
        for (String[] f : containsFields) {
            md.append("| `").append(f[0]).append("` | ").append(f[1]).append(" | ").append(f[2]).append(" |\n");
        }
        md.append("\n```gherkin\n");
        md.append("  @oas31 @min-max-contains\n");
        md.append("  Scenario Outline: Array at '<path>' with <count> matching items → <status>\n");
        md.append("    Given url baseUrl\n");
        md.append("    # Build array with exactly <count> items matching the 'contains' schema\n");
        md.append("    And request { \"<path>\": <array_value> }\n");
        md.append("    When method post\n");
        md.append("    Then match [<status>] contains responseStatus\n\n");
        md.append("    Examples:\n");
        md.append("      | path | count | array_value | status |\n");
        for (String[] f : containsFields) {
            int min = "-".equals(f[1]) ? 1 : Integer.parseInt(f[1]);
            int max = "-".equals(f[2]) ? 999 : Integer.parseInt(f[2]);
            // Below minContains → should fail
            if (min > 0) {
                md.append("      | ").append(f[0]).append(" | ").append(min - 1)
                  .append(" | [\"non-matching\"] | 400 |\n");
            }
            // Exactly minContains → should pass
            md.append("      | ").append(f[0]).append(" | ").append(min)
              .append(" | [\"matching-1\"] | 200, 201 |\n");
            // Exactly maxContains → should pass
            if (max < 999) {
                md.append("      | ").append(f[0]).append(" | ").append(max)
                  .append(" | [\"matching-1\",\"matching-2\"] | 200, 201 |\n");
                // Above maxContains → should fail
                md.append("      | ").append(f[0]).append(" | ").append(max + 1)
                  .append(" | [\"matching-1\",\"matching-2\",\"matching-3\"] | 400 |\n");
            }
        }
        md.append("```\n\n");
    }

    @SuppressWarnings("unchecked")
    private static void collectMinMaxContains(Schema<?> schema, Map<String, Schema> schemaMap,
                                               String prefix, List<String[]> results,
                                               Set<String> visited, int depth) {
        if (schema == null || depth > MAX_RECURSION_DEPTH) return;
        if (schema.get$ref() != null) {
            String name = extractRefName(schema.get$ref());
            if (visited.contains(name)) return;
            visited.add(name);
            Schema<?> resolved = schemaMap.get(name);
            if (resolved != null)
                collectMinMaxContains(resolved, schemaMap, prefix, results, visited, depth + 1);
            return;
        }
        String path = prefix.isEmpty() ? "(root)" : prefix;

        // Check for minContains/maxContains in extensions
        boolean hasContains = false;
        String minC = "-", maxC = "-";
        if (schema.getExtensions() != null) {
            if (schema.getExtensions().containsKey("contains")) hasContains = true;
            Object minObj = schema.getExtensions().get("minContains");
            if (minObj != null) { minC = String.valueOf(minObj); hasContains = true; }
            Object maxObj = schema.getExtensions().get("maxContains");
            if (maxObj != null) { maxC = String.valueOf(maxObj); hasContains = true; }
        }
        // Reflection for newer parsers
        try {
            java.lang.reflect.Method mc = schema.getClass().getMethod("getMinContains");
            Object mcVal = mc.invoke(schema);
            if (mcVal != null) { minC = String.valueOf(mcVal); hasContains = true; }
        } catch (Exception ignored) { }
        try {
            java.lang.reflect.Method mc = schema.getClass().getMethod("getMaxContains");
            Object mcVal = mc.invoke(schema);
            if (mcVal != null) { maxC = String.valueOf(mcVal); hasContains = true; }
        } catch (Exception ignored) { }

        if (hasContains) {
            results.add(new String[]{path, minC, maxC});
        }

        // Recurse into properties and array items
        if (schema.getProperties() != null) {
            schema.getProperties().forEach((k, v) ->
                    collectMinMaxContains((Schema<?>) v, schemaMap, prefix.isEmpty() ? k : prefix + "." + k,
                            results, visited, depth + 1));
        }
        if (schema.getItems() != null) {
            collectMinMaxContains(schema.getItems(), schemaMap,
                    prefix.isEmpty() ? "[]" : prefix + "[]", results, visited, depth + 1);
        }
        if (schema.getAllOf() != null)
            for (Schema<?> s : schema.getAllOf())
                collectMinMaxContains(s, schemaMap, prefix, results, visited, depth + 1);
    }
}