import io.swagger.v3.oas.models.*;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.parameters.*;
import io.swagger.v3.oas.models.responses.*;
import io.swagger.v3.oas.models.security.*;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Enterprise-grade Karate-Gatling Performance Test Prompt Generator.
 *
 * <p>Reads an OpenAPI v3 / v3.1 YAML specification and generates per-endpoint Markdown prompt
 * files that instruct an AI (e.g. GitHub Copilot / ChatGPT) to produce:
 *
 * <ul>
 *   <li>A Karate {@code .feature} file covering the endpoint (positive and/or negative)</li>
 *   <li>A Gatling {@code Simulation.scala} file wiring the feature via {@code KarateProtocol}</li>
 *   <li>A reusable OAuth2 / Bearer token-generator feature ({@code getToken.feature}) with
 *       configurable TTL caching and refresh logic</li>
 *   <li>CSV data feeder files for every detected request-body field</li>
 *   <li>{@code karate-config.js} environment template with dev/staging/perf/prod (optional)</li>
 *   <li>{@code pom.xml} / build snippet for the karate-gatling artifact</li>
 *   <li>Helper feature scaffolds: {@code pollJob.feature}, {@code cleanup.feature}</li>
 * </ul>
 *
 * <h3>Performance Scenario Types Covered</h3>
 * <ul>
 *   <li>Smoke / Baseline — 1 user, verify green path before load run</li>
 *   <li>Load — steady-state concurrent users matching production traffic</li>
 *   <li>Stress — ramp beyond capacity to find breaking point</li>
 *   <li>Spike — sudden burst then return to baseline</li>
 *   <li>Soak / Endurance — long-running constant load for memory/leak detection</li>
 *   <li>Scalability — step-wise ramp to observe linear vs sub-linear growth</li>
 *   <li>Throughput / Volume — maximise RPS with fixed user count</li>
 *   <li>Concurrency — many simultaneous requests on same resource (race conditions)</li>
 *   <li>Breakpoint — ramp until failure to find system limit</li>
 *   <li>Recovery — load → idle → reload to verify recovery SLA</li>
 *   <li>Negative-load — inject 4xx/5xx triggering payloads under load</li>
 *   <li>Auth Failure Load — invalid tokens under concurrency</li>
 *   <li>Boundary/Invalid Payload — edge-value and over-limit inputs</li>
 *   <li>Rate-Limit Trigger — high RPS to provoke 429</li>
 *   <li>Token Refresh Mid-Test — verify re-auth during soak</li>
 *   <li>JSON Patch / Merge Patch — RFC 6902 and RFC 7396 specific scenarios</li>
 *   <li>Discriminator Variant — per-variant polymorphic schema scenarios</li>
 *   <li>Binary Download — octet-stream / image / PDF response handling</li>
 *   <li>Think-time / Pacing — realistic user think-time between steps</li>
 *   <li>Form URL-Encoded — {@code application/x-www-form-urlencoded} with {@code form field} DSL</li>
 *   <li>Range / 206 Partial Content — byte range requests for large/binary GET endpoints</li>
 *   <li>Idempotency-Key — duplicate POST prevention via {@code Idempotency-Key} header</li>
 *   <li>Content-Negotiation — {@code Accept} header variants (JSON, XML, JSON:API, etc.)</li>
 *   <li>Optimistic Locking / 412 — stale ETag / {@code If-Match} pre-condition failure</li>
 *   <li>405 Method Not Allowed — wrong HTTP method rejection</li>
 *   <li>410 Gone — permanently deleted resource verification</li>
 *   <li>oneOf/anyOf Variants — per-composition-variant request body scenarios</li>
 *   <li>HEAD method — headers-only verification without body transfer</li>
 *   <li>OPTIONS / CORS pre-flight — allowed methods and CORS header validation</li>
 *   <li>TRACE method — security disabled verification</li>
 *   <li>Mutual TLS — client certificate authentication hints</li>
 *   <li>Security Headers — X-Content-Type-Options, HSTS, CSP, X-Frame-Options validation</li>
 *   <li>OIDC Discovery — well-known discovery endpoint token fetch</li>
 *   <li>WWW-Authenticate — RFC 7235 header validation on 401 responses</li>
 *   <li>Unicode / i18n — emoji, CJK, RTL, Cyrillic, zero-width, null-byte payloads</li>
 *   <li>Empty / Null body — empty JSON {}, null body, empty array [] edge cases</li>
 *   <li>Conditional Date Headers — If-Modified-Since → 304, If-Unmodified-Since → 412</li>
 *   <li>Pagination Negative — page=-1, pageSize=0, MAX_INT, expired cursor → 400</li>
 *   <li>Content-Length Validation — header vs body byte match, chunked encoding check</li>
 *   <li>Retry-After on 429 — validates Retry-After header on rate-limit response</li>
 *   <li>CORS Preflight Deep — Access-Control-Max-Age, forbidden origin, credentials check</li>
 *   <li>Empty Collection — GET filter returning zero results ([] not null)</li>
 *   <li>PATCH Null-Field Injection — RFC 7396 merge-patch null clearing per field</li>
 *   <li>Response Time SLA — per-scenario Scenario Outline with configurable ms thresholds</li>
 *   <li>Double-Delete Idempotency — in CRUD journey, second DELETE returns 404/410</li>
 * </ul>
 *
 * <h3>Feature Flags</h3>
 * All output artefacts are individually controlled by {@code GENERATE_*} flags.
 */
@SuppressWarnings({"rawtypes", "unchecked"})
public class KarateGatlingPromptBuilder2 {

    // ─── Input / Output ───────────────────────────────────────────────────────
    private static final String INPUT_YAML_PATH = "src/main/resources/openapi.yaml";
    private static final String OUTPUT_DIR      = "generated-gatling-prompts";

    // ─── Scenario Coverage ────────────────────────────────────────────────────
    /** Set false to also generate negative, boundary, auth-failure, rate-limit scenarios */
    private static final boolean POSITIVE_ONLY = false;

    // ─── Artefact Generation Flags ────────────────────────────────────────────
    private static final boolean GENERATE_KARATE_FEATURE      = true;
    private static final boolean GENERATE_GATLING_SIMULATION   = true;
    private static final boolean GENERATE_TOKEN_GENERATOR      = true;
    private static final boolean GENERATE_CSV_FEEDER           = true;
    private static final boolean GENERATE_KARATE_CONFIG_JS     = true;
    private static final boolean GENERATE_POM_SNIPPET          = true;
    private static final boolean GENERATE_GATLING_CONF         = true;
    /**
     * Set true to include chained CRUD journey (create→read→update→delete) scenario.
     * Useful for APIs that have multiple related endpoints.
     */
    private static final boolean GENERATE_CHAINED_JOURNEY      = true;
    /**
     * Set true to include pagination load scenario (page 1..N loop feeder).
     * Only emitted when GET parameters named page/limit/offset/cursor are present.
     */
    private static final boolean GENERATE_PAGINATION_SCENARIO  = true;
    /**
     * Set true to include file upload / multipart scenario when
     * request body contains multipart/form-data or application/octet-stream.
     */
    private static final boolean GENERATE_FILE_UPLOAD_SCENARIO = true;
    /**
     * Set true to include async / 202 polling scenario when 202 is in responses.
     */
    private static final boolean GENERATE_ASYNC_POLLING        = true;
    /**
     * Set true to scaffold pollJob.feature and cleanup.feature helper stubs.
     */
    private static final boolean GENERATE_HELPER_FEATURES      = true;
    /**
     * Set true to emit per-variant scenarios for schemas using discriminator.
     */
    private static final boolean GENERATE_DISCRIMINATOR_VARIANTS = true;
    /**
     * Set true to include a token-refresh mid-test scenario (for soak testing).
     */
    private static final boolean GENERATE_TOKEN_REFRESH_SCENARIO = true;
    /**
     * Set true to include a parallel multi-scenario setUp() example in the Gatling sim.
     */
    private static final boolean GENERATE_PARALLEL_SETUP_EXAMPLE = true;
    /**
     * Set true to generate x-www-form-urlencoded Karate scenario.
     */
    private static final boolean GENERATE_FORM_ENCODED_SCENARIO = true;
    /**
     * Set true to generate Range/206 partial content scenario for binary GET endpoints.
     */
    private static final boolean GENERATE_RANGE_SCENARIO = true;
    /**
     * Set true to generate Idempotency-Key scenario for POST endpoints.
     */
    private static final boolean GENERATE_IDEMPOTENCY_SCENARIO = true;
    /**
     * Set true to generate content-negotiation (Accept header) Scenario Outline.
     */
    private static final boolean GENERATE_CONNEG_SCENARIO = true;
    /**
     * Set true to generate optimistic-locking / 412 scenario for PUT/PATCH/DELETE.
     */
    private static final boolean GENERATE_OPTIMISTIC_LOCK_SCENARIO = true;
    /**
     * Set true to generate 405 Method Not Allowed negative scenario.
     */
    private static final boolean GENERATE_METHOD_NOT_ALLOWED_SCENARIO = true;
    /**
     * Set true to generate oneOf/anyOf per-variant scenarios from request body schema.
     */
    private static final boolean GENERATE_COMPOSITION_VARIANTS = true;

    // ─── Token TTL ────────────────────────────────────────────────────────────
    private static final int TOKEN_TTL_SECONDS = 3600;

    // ─── Gatling max duration cap (minutes) — prevents runaway CI jobs ────────
    private static final int GATLING_MAX_DURATION_MIN = 60;

    // ─── Parser ───────────────────────────────────────────────────────────────
    private static final int MAX_DEPTH = 8;

    // =========================================================================
    // ENTRY POINT
    // =========================================================================
    public static void main(String[] args) {
        try { run(); } catch (IOException e) { System.err.println("❌ " + e.getMessage()); }
    }

    private static void run() throws IOException {
        ParseOptions opts = new ParseOptions();
        opts.setResolve(true);
        opts.setResolveFully(true);

        SwaggerParseResult result = new OpenAPIV3Parser().readLocation(INPUT_YAML_PATH, null, opts);
        OpenAPI openAPI = result.getOpenAPI();

        if (openAPI == null || openAPI.getPaths() == null) {
            System.err.println("❌ Failed to parse OpenAPI YAML: " + result.getMessages());
            return;
        }

        Map<String, Schema> schemaMap = Optional.ofNullable(openAPI.getComponents())
                .map(Components::getSchemas)
                .orElse(Collections.emptyMap());

        int total = 0, errors = 0;
        for (Map.Entry<String, PathItem> pathEntry : openAPI.getPaths().entrySet()) {
            String path       = pathEntry.getKey();
            PathItem pathItem = pathEntry.getValue();
            for (Map.Entry<PathItem.HttpMethod, Operation> opEntry : pathItem.readOperationsMap().entrySet()) {
                String method = opEntry.getKey().name();
                Operation op  = opEntry.getValue();
                total++;
                try {
                    String prompt = buildPrompt(openAPI, schemaMap, path, method, op, pathItem);
                    savePrompt(path, method, prompt);
                } catch (Exception e) {
                    errors++;
                    System.err.println("⚠ Error [" + method + " " + path + "]: " + e.getMessage());
                }
            }
        }

        // OAS 3.1 — also process components/pathItems (reusable path items)
        if (openAPI.getComponents() != null) {
            try {
                java.lang.reflect.Method getPathItems = openAPI.getComponents().getClass().getMethod("getPathItems");
                Object piMap = getPathItems.invoke(openAPI.getComponents());
                if (piMap instanceof Map) {
                    @SuppressWarnings("unchecked") Map<String, PathItem> compPaths = (Map<String, PathItem>) piMap;
                    for (Map.Entry<String, PathItem> pathEntry : compPaths.entrySet()) {
                        String path       = "/components/pathItems/" + pathEntry.getKey();
                        PathItem pathItem = pathEntry.getValue();
                        for (Map.Entry<PathItem.HttpMethod, Operation> opEntry : pathItem.readOperationsMap().entrySet()) {
                            String method = opEntry.getKey().name();
                            Operation op  = opEntry.getValue();
                            total++;
                            try {
                                String prompt = buildPrompt(openAPI, schemaMap, path, method, op, pathItem);
                                savePrompt(path, method, prompt);
                            } catch (Exception e) {
                                errors++;
                                System.err.println("⚠ Error [components/pathItems " + method + " " + path + "]: " + e.getMessage());
                            }
                        }
                    }
                }
            } catch (Exception ignored) { /* OAS 3.0 — components has no pathItems */ }
        }

        System.out.println("\n✅ Done — " + (total - errors) + "/" + total + " prompts generated → " + OUTPUT_DIR + "/");
    }

    // =========================================================================
    // MASTER PROMPT BUILDER
    // =========================================================================
    private static String buildPrompt(OpenAPI openAPI, Map<String, Schema> schemaMap,
                                      String path, String method, Operation op,
                                      PathItem pathItem) {
        StringBuilder md = new StringBuilder(12288);

        appendPromptHeader(md, openAPI, path, method, op);
        appendEndpointSummary(md, openAPI, path, method, op, pathItem, schemaMap);
        appendPerformanceScenarioInstructions(md, method, op);

        if (GENERATE_KARATE_FEATURE)    appendKarateFeatureSection(md, openAPI, schemaMap, path, method, op);
        if (GENERATE_GATLING_SIMULATION) appendGatlingSimulationSection(md, openAPI, schemaMap, path, method, op);
        if (GENERATE_TOKEN_GENERATOR)   appendTokenGeneratorSection(md, openAPI);
        if (GENERATE_CSV_FEEDER)        appendCsvFeederSection(md, schemaMap, op, path, method);
        if (GENERATE_KARATE_CONFIG_JS)  appendKarateConfigJsSection(md, openAPI);
        if (GENERATE_POM_SNIPPET)       appendPomSnippetSection(md);
        if (GENERATE_GATLING_CONF)      appendGatlingConfSection(md);
        if (GENERATE_HELPER_FEATURES)   appendHelperFeaturesSection(md, path, method, op);

        appendFinalChecklist(md, path, method, op);
        return md.toString();
    }

    // =========================================================================
    // SECTION 1 — PROMPT HEADER
    // =========================================================================
    private static void appendPromptHeader(StringBuilder md, OpenAPI openAPI,
                                           String path, String method, Operation op) {
        String title      = op.getSummary() != null ? op.getSummary() : method.toUpperCase() + " " + path;
        String apiTitle   = openAPI.getInfo() != null && openAPI.getInfo().getTitle()   != null ? openAPI.getInfo().getTitle()   : "API";
        String apiVersion = openAPI.getInfo() != null && openAPI.getInfo().getVersion() != null ? openAPI.getInfo().getVersion() : "1.0";
        String oasVersion = openAPI.getOpenapi() != null ? openAPI.getOpenapi() : "3.0.x";
        String opId       = safeOpId(op, method, path);

        md.append("# Karate-Gatling Performance Test Prompt\n\n");
        md.append("> **API**: ").append(apiTitle).append("  |  **Version**: ").append(apiVersion)
          .append("  |  **OAS**: ").append(oasVersion).append("\n");
        md.append("> **Endpoint**: `").append(method.toUpperCase()).append(" ").append(path).append("`\n");
        md.append("> **Operation**: ").append(title).append("\n");
        md.append("> **Scenario Coverage**: ")
                .append(POSITIVE_ONLY ? "Positive scenarios only" : "Positive + Negative-load scenarios")
                .append("\n\n");

        // API-level metadata
        if (openAPI.getInfo() != null) {
            io.swagger.v3.oas.models.info.Info info = openAPI.getInfo();
            if (info.getContact() != null) {
                io.swagger.v3.oas.models.info.Contact c = info.getContact();
                md.append("> **Contact**: ").append(safe(c.getName()));
                if (c.getEmail() != null) md.append(" <").append(c.getEmail()).append(">");
                if (c.getUrl()   != null) md.append(" — ").append(c.getUrl());
                md.append("\n");
            }
            if (info.getLicense() != null) {
                io.swagger.v3.oas.models.info.License l = info.getLicense();
                md.append("> **License**: ").append(safe(l.getName()));
                if (l.getUrl() != null) md.append(" — ").append(l.getUrl());
                md.append("\n");
            }
            if (info.getTermsOfService() != null)
                md.append("> **Terms of Service**: ").append(info.getTermsOfService()).append("\n");
        }
        if (openAPI.getExternalDocs() != null && openAPI.getExternalDocs().getUrl() != null)
            md.append("> **API Docs**: [").append(safe(openAPI.getExternalDocs().getDescription()))
              .append("](").append(openAPI.getExternalDocs().getUrl()).append(")\n");
        md.append("\n");

        // OAS 3.1 notice
        if (oasVersion.startsWith("3.1"))
            md.append("> **OAS 3.1 Notice**: This spec uses OAS 3.1 features — `nullable` is expressed as `type: [string, null]`, `$schema`/`$id` may be present, and `components/pathItems` may exist.\n\n");

        md.append("> You are an expert **Karate DSL + Gatling** performance test engineer.\n");
        md.append("> Using the specification below, generate **complete, production-ready** artefacts:\n\n");

        // Artefact table
        md.append("| Artefact | Generate? | File Path |\n|---|---|---|\n");
        md.append("| Karate `.feature` | ").append(yn(GENERATE_KARATE_FEATURE))
                .append(" | `src/test/resources/perf/features/").append(opId).append(".feature` |\n");
        md.append("| Gatling `Simulation.scala` | ").append(yn(GENERATE_GATLING_SIMULATION))
                .append(" | `src/test/scala/perf/").append(capitalize(opId)).append("Simulation.scala` |\n");
        md.append("| Token generator feature | ").append(yn(GENERATE_TOKEN_GENERATOR))
                .append(" | `src/test/resources/auth/getToken.feature` |\n");
        md.append("| CSV feeder | ").append(yn(GENERATE_CSV_FEEDER))
                .append(" | `src/test/resources/data/").append(opId).append("_data.csv` |\n");
        md.append("| `karate-config.js` | ").append(yn(GENERATE_KARATE_CONFIG_JS))
                .append(" | `src/test/resources/karate-config.js` |\n");
        md.append("| `pom.xml` snippet | ").append(yn(GENERATE_POM_SNIPPET))
                .append(" | `pom.xml` |\n");
        md.append("| `gatling.conf` | ").append(yn(GENERATE_GATLING_CONF))
                .append(" | `src/test/resources/gatling.conf` |\n");
        md.append("| Helper features scaffold | ").append(yn(GENERATE_HELPER_FEATURES))
                .append(" | `src/test/resources/perf/helpers/` |\n");
        md.append("| Chained CRUD Journey | ").append(yn(GENERATE_CHAINED_JOURNEY))
                .append(" | embedded in `.feature` |\n");
        md.append("| Pagination Scenario | ").append(yn(GENERATE_PAGINATION_SCENARIO))
                .append(" | embedded in `.feature` |\n");
        md.append("| File Upload Scenario | ").append(yn(GENERATE_FILE_UPLOAD_SCENARIO))
                .append(" | embedded in `.feature` |\n");
        md.append("| Async/202 Polling | ").append(yn(GENERATE_ASYNC_POLLING))
                .append(" | embedded in `.feature` |\n");
        md.append("| Discriminator Variants | ").append(yn(GENERATE_DISCRIMINATOR_VARIANTS))
                .append(" | embedded in `.feature` |\n");
        md.append("| Token Refresh Mid-Test | ").append(yn(GENERATE_TOKEN_REFRESH_SCENARIO))
                .append(" | embedded in `.feature` |\n");
        md.append("| Parallel setUp() example | ").append(yn(GENERATE_PARALLEL_SETUP_EXAMPLE))
                .append(" | embedded in Simulation |\n");
        md.append("| Form URL-Encoded Scenario | ").append(yn(GENERATE_FORM_ENCODED_SCENARIO))
                .append(" | embedded in `.feature` |\n");
        md.append("| Range/206 Scenario | ").append(yn(GENERATE_RANGE_SCENARIO))
                .append(" | embedded in `.feature` |\n");
        md.append("| Idempotency-Key Scenario | ").append(yn(GENERATE_IDEMPOTENCY_SCENARIO))
                .append(" | embedded in `.feature` |\n");
        md.append("| Content-Negotiation Scenario | ").append(yn(GENERATE_CONNEG_SCENARIO))
                .append(" | embedded in `.feature` |\n");
        md.append("| Optimistic Lock / 412 Scenario | ").append(yn(GENERATE_OPTIMISTIC_LOCK_SCENARIO))
                .append(" | embedded in `.feature` |\n");
        md.append("| 405 Method Not Allowed | ").append(yn(GENERATE_METHOD_NOT_ALLOWED_SCENARIO))
                .append(" | embedded in `.feature` |\n");
        md.append("| oneOf/anyOf Composition Variants | ").append(yn(GENERATE_COMPOSITION_VARIANTS))
                .append(" | embedded in `.feature` |\n");
        md.append("\n");

        // Top-level tags table
        if (openAPI.getTags() != null && !openAPI.getTags().isEmpty()) {
            md.append("### API Tag Definitions\n\n");
            md.append("| Tag | Description | External Docs |\n|---|---|---|\n");
            for (Tag t : openAPI.getTags()) {
                String extDoc = (t.getExternalDocs() != null && t.getExternalDocs().getUrl() != null)
                        ? "[link](" + t.getExternalDocs().getUrl() + ")" : "—";
                md.append("| `").append(safe(t.getName())).append("` | ").append(safe(t.getDescription()))
                  .append(" | ").append(extDoc).append(" |\n");
            }
            md.append("\n");
        }

        md.append("---\n\n");
    }

    // =========================================================================
    // SECTION 2 — ENDPOINT SUMMARY
    // =========================================================================
    private static void appendEndpointSummary(StringBuilder md, OpenAPI openAPI,
                                               @SuppressWarnings("unused") String path,
                                               @SuppressWarnings("unused") String method,
                                               Operation op,
                                               PathItem pathItem, Map<String, Schema> schemaMap) {
        md.append("## Endpoint Specification\n\n");
        md.append("**Base URL**: `").append(resolveBaseUrl(openAPI)).append("`\n\n");

        if (op.getDescription() != null)
            md.append("**Description**: ").append(op.getDescription()).append("\n\n");

        if (op.getExternalDocs() != null && op.getExternalDocs().getUrl() != null)
            md.append("**ExternalDocs**: [").append(safe(op.getExternalDocs().getDescription()))
              .append("](").append(op.getExternalDocs().getUrl()).append(")\n\n");

        if (Boolean.TRUE.equals(op.getDeprecated()))
            md.append("> **DEPRECATED** — do not add to new load tests; track sunset date.\n\n");

        // Parameters — full table including enum, default, example
        List<Parameter> allParams = collectParameters(openAPI, op, pathItem);
        // Server variables hint — all servers (path-item overrides too)
        List<Server> effectiveServers = new ArrayList<>();
        if (op.getServers() != null && !op.getServers().isEmpty())              effectiveServers.addAll(op.getServers());
        else if (pathItem.getServers() != null && !pathItem.getServers().isEmpty()) effectiveServers.addAll(pathItem.getServers());
        else if (openAPI.getServers() != null)                                  effectiveServers.addAll(openAPI.getServers());
        if (effectiveServers.size() > 1) {
            md.append("### Server Overrides for This Operation\n\n");
            md.append("| URL | Description |\n|---|---|\n");
            for (Server srv : effectiveServers) {
                md.append("| `").append(safe(srv.getUrl())).append("` | ").append(safe(srv.getDescription())).append(" |\n");
                if (srv.getVariables() != null) srv.getVariables().forEach((k, v) ->
                        md.append("  - var `").append(k).append("` default=`").append(v.getDefault()).append("`\n"));
            }
            md.append("\n");
        } else if (!effectiveServers.isEmpty()) {
            Server srv = effectiveServers.get(0);
            if (srv.getVariables() != null && !srv.getVariables().isEmpty()) {
                md.append("> **Server Variables**: ");
                srv.getVariables().forEach((k, v) ->
                    md.append("`").append(k).append("` = `").append(v.getDefault()).append("` | "));
                md.append("\n\n");
            }
        }
        if (!allParams.isEmpty()) {
            md.append("### Parameters\n\n");
            md.append("| Name | In | Required | Type | Format | Style | Explode | Enum | Default | Example | Description |\n");
            md.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
            for (Parameter p : allParams) {
                // Parameter may use content map instead of schema (OAS 3.0+)
                Schema<?> s = new Schema<>();
                if (p.getSchema() != null) {
                    s = p.getSchema();
                } else if (p.getContent() != null && !p.getContent().isEmpty()) {
                    MediaType mt = p.getContent().values().iterator().next();
                    if (mt.getSchema() != null) s = mt.getSchema();
                }
                String enums   = s.getEnum()    != null ? s.getEnum().toString()    : "—";
                String defVal  = s.getDefault() != null ? s.getDefault().toString() : "—";
                String example = p.getExample() != null ? p.getExample().toString()
                               : (s.getExample() != null ? s.getExample().toString() : "—");
                String style   = p.getStyle()   != null ? p.getStyle().toString()   : "—";
                String explode = p.getExplode() != null ? p.getExplode().toString() : "—";
                md.append("| `").append(safe(p.getName())).append("` | `").append(safe(p.getIn()))
                  .append("` | ").append(Boolean.TRUE.equals(p.getRequired()) ? "**yes**" : "—")
                  .append(" | `").append(safe(s.getType())).append("` | `").append(safe(s.getFormat()))
                  .append("` | ").append(style).append(" | ").append(explode)
                  .append(" | ").append(enums).append(" | ").append(defVal)
                  .append(" | ").append(example).append(" | ").append(safe(p.getDescription())).append(" |\n");
                // Warn on deprecated parameter
                if (Boolean.TRUE.equals(p.getDeprecated()))
                    md.append("> ⚠ Parameter `").append(safe(p.getName())).append("` is **deprecated**.\n");
                // Warn on allowEmptyValue
                if (Boolean.TRUE.equals(p.getAllowEmptyValue()))
                    md.append("> ℹ Parameter `").append(safe(p.getName())).append("` allows empty value — test with empty string.\n");
            }
            md.append("\n");
        }

        // Request Body — resolve $ref in requestBody, show per media-type with schema + encoding + examples
        io.swagger.v3.oas.models.parameters.RequestBody requestBody = resolveRequestBody(openAPI, op.getRequestBody());
        if (requestBody != null && requestBody.getContent() != null) {
            md.append("### Request Body\n\n");
            boolean required = Boolean.TRUE.equals(requestBody.getRequired());
            md.append("> Required: ").append(required ? "Yes" : "No").append("\n\n");
            requestBody.getContent().forEach((mt, media) -> {
                md.append("**Content-Type**: `").append(mt).append("`\n\n");
                if (mt.contains("multipart/form-data")) {
                    md.append("> **Multipart Form-Data** — use Karate `multipart file` / `multipart field` DSL\n\n");
                } else if (mt.contains("application/x-www-form-urlencoded")) {
                    md.append("> **Form URL-Encoded** — use Karate `form field` DSL\n\n");
                } else if (mt.equals("application/json-patch+json")) {
                    md.append("> **JSON Patch (RFC 6902)** — body must be an array of patch operations: `[{\"op\":\"replace\",\"path\":\"/field\",\"value\":\"v\"}]`\n\n");
                } else if (mt.equals("application/merge-patch+json")) {
                    md.append("> **JSON Merge Patch (RFC 7396)** — send partial object; `null` fields are removed from the target\n\n");
                } else if (mt.contains("octet-stream") || mt.startsWith("image/") || mt.equals("application/pdf")) {
                    md.append("> **Binary** — use `configure charset = null` and Karate `bytes` keyword\n\n");
                }
                if (media.getSchema() != null) {
                    Schema<?> bodySchema = resolveRef(media.getSchema(), schemaMap);
                    if (bodySchema != null) {
                        if (bodySchema.getOneOf() != null && !bodySchema.getOneOf().isEmpty())
                            md.append("> Schema uses **`oneOf`** (").append(bodySchema.getOneOf().size()).append(" variants) — generate separate scenario per variant\n\n");
                        if (bodySchema.getAnyOf() != null && !bodySchema.getAnyOf().isEmpty())
                            md.append("> Schema uses **`anyOf`** (").append(bodySchema.getAnyOf().size()).append(" variants) — test each combination\n\n");
                        if (bodySchema.getNot() != null)
                            md.append("> Schema has **`not`** constraint — include negative test that triggers `not` violation\n\n");
                        if (bodySchema.getIf() != null)
                            md.append("> Schema has **`if/then/else`** — cover both `if=true` (then) and `if=false` (else) branches\n\n");
                        if (bodySchema.getDiscriminator() != null)
                            md.append("> Schema has **`discriminator`** on `").append(safe(bodySchema.getDiscriminator().getPropertyName()))
                              .append("` — see Discriminator Variants section\n\n");
                    }
                    md.append("```\n");
                    appendSchemaTree(md, media.getSchema(), schemaMap, 0, new HashSet<>());
                    md.append("```\n\n");
                    md.append("**Sample JSON**:\n\n```json\n");
                    appendSampleJson(md, media.getSchema(), schemaMap, new HashSet<>(), 0);
                    md.append("\n```\n\n");
                }
                // Encoding map (x-www-form-urlencoded / multipart)
                if (media.getEncoding() != null && !media.getEncoding().isEmpty()) {
                    md.append("**Encoding Map** (field-level serialization):\n\n");
                    md.append("| Field | Content-Type | Style | Explode | allowReserved |\n|---|---|---|---|---|\n");
                    media.getEncoding().forEach((field, enc) -> {
                        md.append("| `").append(field).append("` | ").append(safe(enc.getContentType()))
                          .append(" | ").append(safe(enc.getStyle())).append(" | ")
                          .append(enc.getExplode() != null ? enc.getExplode() : "—").append(" | ")
                          .append(enc.getAllowReserved() != null ? enc.getAllowReserved() : "—").append(" |\n");
                    });
                    md.append("\n");
                }
                // Named examples — inline + components/examples $ref resolution
                if (media.getExamples() != null && !media.getExamples().isEmpty()) {
                    md.append("**Spec Examples**:\n\n");
                    media.getExamples().forEach((name, ex) -> {
                        io.swagger.v3.oas.models.examples.Example resolved = resolveExample(openAPI, ex);
                        if (resolved != null && resolved.getValue() != null)
                            md.append("- `").append(name).append("`: `").append(resolved.getValue()).append("`\n");
                        else if (ex.get$ref() != null)
                            md.append("- `").append(name).append("`: (ref) `").append(ex.get$ref()).append("`\n");
                    });
                    md.append("\n");
                }
            });
        }

        // Responses — full table with response headers + content + links
        if (op.getResponses() != null) {
            md.append("### Responses\n\n");
            md.append("| Status | Description | Content-Type | Response Headers | Links |\n|---|---|---|---|---|\n");
            op.getResponses().forEach((code, apiResp) -> {
                ApiResponse r = resolveApiResponse(openAPI, apiResp);
                if (r == null) return;
                String ct   = r.getContent()  != null ? String.join(", ", r.getContent().keySet()) : "—";
                String hdrs = r.getHeaders()  != null ? String.join(", ", r.getHeaders().keySet()) : "—";
                String links = r.getLinks()   != null ? String.join(", ", r.getLinks().keySet())   : "—";
                md.append("| `").append(code).append("` | ").append(safe(r.getDescription()))
                  .append(" | `").append(ct).append("` | `").append(hdrs).append("` | ").append(links).append(" |\n");
            });
            md.append("\n");

            // Response detail sections for 2xx with binary content
            op.getResponses().entrySet().stream().filter(e -> e.getKey().startsWith("2")).findFirst().ifPresent(e -> {
                ApiResponse r = resolveApiResponse(openAPI, e.getValue());
                if (r != null && r.getContent() != null) {
                    r.getContent().forEach((mt, media) -> {
                        if (mt.contains("octet-stream") || mt.startsWith("image/") || mt.equals("application/pdf")) {
                            md.append("> **Binary Response** (`").append(mt).append("`) — use `configure charset = null` + `match response == '#notnull'` + check `Content-Disposition` header\n\n");
                        }
                    });
                    // Resolved response header details from components/headers
                    if (r.getHeaders() != null) {
                        boolean hasRef = r.getHeaders().values().stream().anyMatch(h -> h.get$ref() != null);
                        if (hasRef && openAPI.getComponents() != null && openAPI.getComponents().getHeaders() != null) {
                            md.append("**Resolved Response Headers**:\n\n");
                            md.append("| Header | Type | Required | Description |\n|---|---|---|---|\n");
                            r.getHeaders().forEach((hName, hRef) -> {
                                io.swagger.v3.oas.models.headers.Header resolved = hRef;
                                if (hRef.get$ref() != null) {
                                    String refName = hRef.get$ref().substring(hRef.get$ref().lastIndexOf('/') + 1);
                                    resolved = openAPI.getComponents().getHeaders().getOrDefault(refName, hRef);
                                }
                                Schema<?> hs = resolved.getSchema() != null ? resolved.getSchema() : new Schema<>();
                                md.append("| `").append(hName).append("` | ").append(safe(hs.getType()))
                                  .append(" | ").append(Boolean.TRUE.equals(resolved.getRequired()) ? "yes" : "—")
                                  .append(" | ").append(safe(resolved.getDescription())).append(" |\n");
                            });
                            md.append("\n");
                        }
                    }
                    // Links detail
                    if (r.getLinks() != null && !r.getLinks().isEmpty()) {
                        md.append("**Response Links** (follow-on operations):\n\n");
                        r.getLinks().forEach((lName, lRef) -> {
                            io.swagger.v3.oas.models.links.Link link = lRef;
                            if (lRef.get$ref() != null && openAPI.getComponents() != null
                                    && openAPI.getComponents().getLinks() != null) {
                                String ln = lRef.get$ref().substring(lRef.get$ref().lastIndexOf('/') + 1);
                                link = openAPI.getComponents().getLinks().getOrDefault(ln, lRef);
                            }
                            md.append("- **`").append(lName).append("`**: operationId=`").append(safe(link.getOperationId()))
                              .append("`, operationRef=`").append(safe(link.getOperationRef())).append("`\n");
                            if (link.getParameters() != null && !link.getParameters().isEmpty()) {
                                link.getParameters().forEach((pn, pv) ->
                                    md.append("  - param `").append(pn).append("` = `").append(pv).append("`\n"));
                            }
                        });
                        md.append("\n");
                    }
                }
            });

            if (op.getResponses().containsKey("202"))
                md.append("> **202 Accepted** — async operation. See Async/Polling scenario section.\n\n");
            if (op.getResponses().containsKey("204"))
                md.append("> **204 No Content** — DELETE/PUT success. Assert `responseStatus == 204` and `match response == ''` or `'#notnull'`.\n\n");
            if (op.getResponses().containsKey("206"))
                md.append("> **206 Partial Content** — range request. Include `Range: bytes=0-1023` header scenarios.\n\n");
            if (op.getResponses().containsKey("301") || op.getResponses().containsKey("302") || op.getResponses().containsKey("307") || op.getResponses().containsKey("308"))
                md.append("> **3xx Redirect** — Karate has `followRedirects=false` by default. Assert `Location` header.\n\n");
            if (op.getResponses().containsKey("412"))
                md.append("> **412 Precondition Failed** — Stale ETag or `If-Match` failure. See Optimistic Locking scenario.\n\n");
            if (op.getResponses().containsKey("428"))
                md.append("> **428 Precondition Required** — Server requires `If-Match` or `If-None-Match` header.\n\n");
            if (op.getResponses().containsKey("410"))
                md.append("> **410 Gone** — Resource permanently deleted. Verify GET returns `410` not `404`.\n\n");
            if (op.getResponses().containsKey("429"))
                md.append("> **429 Too Many Requests** — Rate limiting active. Check `Retry-After` / `X-RateLimit-*` headers.\n\n");
            if (op.getResponses().containsKey("503"))
                md.append("> **503 Service Unavailable** — Circuit breaker / maintenance. Verify `Retry-After` header.\n\n");
            if (op.getResponses().containsKey("default"))
                md.append("> **`default` response** — catch-all error shape defined. Use for all non-listed status codes.\n\n");

            // Per-status-code response body schema tree (all codes)
            boolean anyHasSchema = op.getResponses().values().stream().anyMatch(r -> {
                ApiResponse ar = resolveApiResponse(openAPI, r);
                return ar != null && ar.getContent() != null && ar.getContent().values().stream()
                        .anyMatch(m -> m.getSchema() != null);
            });
            if (anyHasSchema) {
                md.append("#### Response Body Schemas\n\n");
                op.getResponses().forEach((code, apiResp) -> {
                    ApiResponse r = resolveApiResponse(openAPI, apiResp);
                    if (r == null || r.getContent() == null) return;
                    r.getContent().entrySet().stream().findFirst().ifPresent(ct -> {
                        if (ct.getValue().getSchema() == null) return;
                        md.append("**`").append(code).append("` — `").append(ct.getKey()).append("`**:\n\n```\n");
                        appendSchemaTree(md, ct.getValue().getSchema(), schemaMap, 0, new HashSet<>());
                        md.append("```\n\n");
                        if (ct.getValue().getExamples() != null && !ct.getValue().getExamples().isEmpty()) {
                            ct.getValue().getExamples().forEach((exName, ex) -> {
                                io.swagger.v3.oas.models.examples.Example resolved = resolveExample(openAPI, ex);
                                if (resolved != null && resolved.getValue() != null)
                                    md.append("> Example `").append(exName).append("`: `").append(resolved.getValue()).append("`\n\n");
                            });
                        }
                    });
                });
            }
        }

        // x-extensions
        if (op.getExtensions() != null && !op.getExtensions().isEmpty()) {
            md.append("### Vendor Extensions (`x-*`)\n\n");
            op.getExtensions().forEach((k, v) ->
                    md.append("- `").append(k).append("`: `").append(v).append("`\n"));
            md.append("\n");
        }

        // Security — detect unsecured override
        boolean isUnsecured = op.getSecurity() != null && op.getSecurity().isEmpty();
        if (isUnsecured) {
            md.append("### Security\n\n");
            md.append("> **No Auth Required** (`security: []`) — this endpoint is explicitly unsecured. Do NOT inject Authorization header.\n\n");
        } else {
            List<SecurityRequirement> secReqs = op.getSecurity() != null ? op.getSecurity()
                    : (openAPI.getSecurity() != null ? openAPI.getSecurity() : Collections.emptyList());
            if (!secReqs.isEmpty()) {
                md.append("### Security\n\n");
                secReqs.forEach(req -> req.forEach((name, scopes) -> {
                    md.append("- **`").append(name).append("`**");
                    if (!scopes.isEmpty()) md.append(" — scopes: `").append(String.join(", ", scopes)).append("`");
                    md.append("\n");
                    if (openAPI.getComponents() != null && openAPI.getComponents().getSecuritySchemes() != null) {
                        SecurityScheme scheme = openAPI.getComponents().getSecuritySchemes().get(name);
                        if (scheme != null && scheme.getFlows() != null)
                            appendOAuthFlowSummary(md, scheme.getFlows());
                    }
                }));
                md.append("\n");
            }
        }

        // Callbacks
        if (op.getCallbacks() != null && !op.getCallbacks().isEmpty()) {
            md.append("### Callbacks\n\n");
            op.getCallbacks().forEach((name, cb) ->
                    md.append("- **`").append(name).append("`** — implement a listener endpoint to receive callback\n"));
            md.append("\n");
        }
    }

    private static void appendOAuthFlowSummary(StringBuilder md, OAuthFlows flows) {
        if (flows.getClientCredentials() != null && flows.getClientCredentials().getTokenUrl() != null)
            md.append("  - clientCredentials tokenUrl: `").append(flows.getClientCredentials().getTokenUrl()).append("`\n");
        if (flows.getAuthorizationCode() != null && flows.getAuthorizationCode().getTokenUrl() != null)
            md.append("  - authorizationCode tokenUrl: `").append(flows.getAuthorizationCode().getTokenUrl()).append("`\n");
        if (flows.getPassword() != null && flows.getPassword().getTokenUrl() != null)
            md.append("  - password tokenUrl: `").append(flows.getPassword().getTokenUrl()).append("`\n");
        if (flows.getImplicit() != null && flows.getImplicit().getAuthorizationUrl() != null)
            md.append("  - implicit authorizationUrl: `").append(flows.getImplicit().getAuthorizationUrl()).append("` (deprecated)\n");
    }

    // =========================================================================
    // SECTION 3 — PERFORMANCE SCENARIO INSTRUCTIONS
    // =========================================================================
    private static void appendPerformanceScenarioInstructions(StringBuilder md,
                                                               String method,
                                                               @SuppressWarnings("unused") Operation op) {
        md.append("## 🎯 Performance Scenario Instructions\n\n");
        md.append("> Generate **all** of the following scenario types.\n\n");

        md.append("### Scenario Matrix\n\n");
        md.append("| # | Scenario Type | Gatling Profile | Users | Duration | SLA (p95) |\n");
        md.append("|---|---|---|---|---|---|\n");
        md.append("| 1 | **Smoke / Baseline** | `atOnceUsers(1)` | 1 | 30 s | < 500 ms |\n");
        md.append("| 2 | **Load** | `rampUsers(50) during 2 min` | 50 | 10 min | < 1 s |\n");
        md.append("| 3 | **Stress** | `rampUsers(200) during 5 min` | 200 | 15 min | < 2 s |\n");
        md.append("| 4 | **Spike** | `atOnceUsers(100)` → nothingFor → `atOnceUsers(10)` | 100 | 5 min | < 3 s |\n");
        md.append("| 5 | **Soak / Endurance** | `constantUsersPerSec(20) during 30 min` | 20 | 30 min | < 1.5 s |\n");
        md.append("| 6 | **Scalability (Step)** | `incrementUsersPerSec(10).times(5) eachLevelLasting 2 min` | 10→50 | 10 min | linear |\n");
        md.append("| 7 | **Throughput / Volume** | `throttle(100 rps)` | 100 RPS | 5 min | max RPS |\n");
        md.append("| 8 | **Concurrency** | `atOnceUsers(50)` same resource | 50 | 1 min | no 409/5xx |\n");
        md.append("| 9 | **Breakpoint** | `rampUsersPerSec(1).to(500) during 30 min` | 1→500 | 30 min | find limit |\n");
        md.append("| 10 | **Ramp-Down / Recovery** | load → nothingFor(1 min) → ramp back | 50→0→50 | 15 min | recovery < 1 s |\n");
        md.append("| 11 | **CRUD Journey** | `rampUsers(20) during 1 min` | 20 | 5 min | all steps pass |\n");
        md.append("| 12 | **Headers Validation** | `atOnceUsers(5)` | 5 | 30 s | security headers |\n");
        md.append("| 13 | **Token Refresh** | `atOnceUsers(1)` | 1 | 30 s | re-auth success |\n");
        md.append("| 14 | **Content-Negotiation** | `rampUsers(10) during 1 min` | 10 | 2 min | correct 200/406 |\n");
        if (!POSITIVE_ONLY) {
            md.append("| 15 | **Negative-Load (Error Injection)** | `rampUsers(20) during 2 min` | 20 | 5 min | < 5% 5xx |\n");
            md.append("| 16 | **Auth Failure Load** | `constantUsersPerSec(10) during 2 min` | 10 | 2 min | all 401 |\n");
            md.append("| 17 | **Boundary / Invalid Payload** | `rampUsers(10) during 1 min` | 10 | 3 min | all 400/422 |\n");
            md.append("| 18 | **Rate-Limit / Throttle Test** | `constantUsersPerSec(200) during 1 min` | 200 | 1 min | 429 observed |\n");
            md.append("| 19 | **405 Method Not Allowed** | `rampUsers(5) during 30 s` | 5 | 1 min | all 405 |\n");
            md.append("| 20 | **412 Optimistic Lock** | `atOnceUsers(20)` | 20 | 1 min | stale ETag |\n");
        }
        md.append("\n");

        // Global Gatling assertions
        md.append("### Global Gatling Assertions\n\n");
        md.append("```scala\n");
        md.append("setUp(...).assertions(\n");
        md.append("  global.responseTime.percentile(50).lt(500),        // p50 < 500 ms\n");
        md.append("  global.responseTime.percentile(95).lt(2000),       // p95 < 2 s\n");
        md.append("  global.responseTime.percentile(99).lt(5000),       // p99 < 5 s\n");
        md.append("  global.responseTime.max.lt(10000),                  // max < 10 s\n");
        md.append("  global.responseTime.mean.lt(1000),                  // mean < 1 s\n");
        md.append("  global.successfulRequests.percent.gte(99.0),        // ≥ 99% success\n");
        md.append("  global.failedRequests.percent.lte(1.0),             // ≤ 1% failure\n");
        md.append("  global.requestsPerSec.gte(10.0)                     // ≥ 10 RPS\n");
        md.append(")\n```\n\n");

        // Per-request Karate assertions
        md.append("### Per-Request Karate Assertions\n\n");
        md.append("```gherkin\n");
        md.append("Then status 200\n");
        md.append("And match response == '#notnull'\n");
        md.append("And match responseHeaders['Content-Type'][0] contains 'application/json'\n");
        md.append("# Correlation ID echoed back\n");
        md.append("* def corrId = requestHeaders['X-Correlation-ID'][0]\n");
        md.append("# * match responseHeaders['X-Correlation-ID'][0] == corrId\n");
        md.append("```\n\n");

        if (!POSITIVE_ONLY) {
            md.append("### Negative-Load Payload Matrix\n\n");
            md.append("| # | Variant | Payload / Header | Expected Status |\n|---|---|---|---|\n");
            md.append("| 1 | Missing required fields | `{}` | 400 |\n");
            md.append("| 2 | Malformed JSON | `{ unclosed:` | 400 |\n");
            md.append("| 3 | Wrong Content-Type | `text/plain` | 415 |\n");
            md.append("| 4 | Expired/invalid Bearer | `Authorization: Bearer INVALID` | 401 |\n");
            md.append("| 5 | Forbidden scope | valid token, wrong scope | 403 |\n");
            md.append("| 6 | Non-existent resource | `/99999999` | 404 |\n");
            md.append("| 7 | Oversized payload (>10 MB) | large random string | 413 |\n");
            md.append("| 8 | SQL injection | `'; DROP TABLE x; --` | 400 |\n");
            md.append("| 9 | XSS payload | `<script>alert(1)</script>` | 400 |\n");
            md.append("| 10 | Duplicate creation | same `Idempotency-Key` twice | 409 |\n");
            md.append("| 11 | Rate limit trigger | 200+ req/s | 429 |\n");
            md.append("| 12 | No `Content-Type` header | omit header | 415/400 |\n");
            md.append("| 13 | Wrong HTTP method | e.g. GET on POST-only | 405 |\n");
            md.append("| 14 | Negative integer in quantity | `-1` for `quantity` | 400/422 |\n");
            md.append("\n");
        }

        // Think-time / pacing
        md.append("### Think-Time / Pacing\n\n");
        md.append("```scala\n");
        md.append(".pause(500.milliseconds, 2.seconds)    // uniform random think-time\n");
        md.append(".pace(5.seconds)                       // fixed pace for throughput test\n");
        md.append(".rendezVous(50)                        // synchronise 50 VUs at barrier\n");
        md.append("```\n\n");

        // HTTP method-specific notes
        md.append("### HTTP Method-Specific Notes (`").append(method.toUpperCase()).append("`)\n\n");
        switch (method.toUpperCase()) {
            case "GET":
                md.append("- **Cache-busting**: append `?_ts=#{System.currentTimeMillis()}` to defeat CDN cache.\n");
                md.append("- **Conditional GET**: send `If-None-Match: <etag>` → expect `304 Not Modified` under load.\n");
                md.append("- **Conditional GET If-Modified-Since**: send `If-Modified-Since: <date>` → `304` if unchanged.\n");
                md.append("- **Pagination load**: iterate pages 1..100 via CSV feeder column `page`.\n");
                md.append("- **Range request (206)**: send `Range: bytes=0-1023` for large/binary resources.\n");
                md.append("- **HEAD request**: verify headers without body overhead — use `method head`.\n");
                md.append("- **Content-Negotiation**: test with `Accept: application/xml` if API supports it.\n");
                md.append("- **GZIP response**: send `Accept-Encoding: gzip` — verify decompressed body.\n");
                break;
            case "POST":
                md.append("- **Unique data per VU**: use circular CSV feeder — each row maps to one virtual user.\n");
                md.append("- **Idempotency-Key**: same `Idempotency-Key` header twice → same `201` response, no duplicate.\n");
                md.append("- **Idempotency-Key scenario**: second POST with same key → `200` or `201` (not `409`).\n");
                md.append("- **Cleanup scenario**: after load run, DELETE all created records via cleanup.feature.\n");
                md.append("- **Multipart upload**: if body is `multipart/form-data`, see File Upload scenario.\n");
                md.append("- **`x-www-form-urlencoded`**: use Karate `form field` DSL — NOT `request`.\n");
                md.append("- **201 Location header**: assert `responseHeaders['Location'][0]` is a valid URL.\n");
                break;
            case "PUT":
                md.append("- **Pre-create resources** in `before{}` block before load scenarios start.\n");
                md.append("- **Optimistic locking (ETag)**: GET first → extract ETag → PUT with `If-Match: <etag>`; stale → `412`.\n");
                md.append("- **Full replacement semantics**: PUT replaces entire resource; missing fields set to default.\n");
                md.append("- **Concurrent writes**: test 409 / 412 rate under high concurrency.\n");
                md.append("- **Upsert (201 vs 200)**: if server creates resource on PUT to unknown ID → `201`.\n");
                break;
            case "PATCH":
                md.append("- **Pre-create resources** in `before{}` block before load scenarios start.\n");
                md.append("- **Optimistic locking**: include `If-Match: <etag>` header; stale ETag → `412`.\n");
                md.append("- **JSON Merge Patch (RFC 7396)**: `Content-Type: application/merge-patch+json` — `null` removes field.\n");
                md.append("- **JSON Patch (RFC 6902)**: `Content-Type: application/json-patch+json` — op array.\n");
                md.append("- **Partial update semantics**: only sent fields are modified.\n");
                md.append("- **Concurrent writes**: test 409 / 412 rate under high concurrency.\n");
                md.append("- **Test-then-set**: use `test` op in JSON Patch to conditionally apply changes.\n");
                break;
            case "DELETE":
                md.append("- **Pre-create N resources** then DELETE each one — prevent 404 failures during load.\n");
                md.append("- **Idempotent DELETE**: second call should return `404` or `204` — never `500`.\n");
                md.append("- **Soft-delete verification**: GET after DELETE should return `410 Gone` or empty body.\n");
                md.append("- **Bulk DELETE**: if endpoint supports body or query params for bulk deletion.\n");
                md.append("- **204 no body assertion**: `match response == ''` or `match response == '#notnull'` per API.\n");
                break;
            case "HEAD":
                md.append("- Verify response headers match those returned by GET, without transferring body.\n");
                md.append("- Use `method head` in Karate — assert `response == ''`.\n");
                md.append("- Assert `Content-Length` header matches actual GET body size.\n");
                md.append("- Useful for existence checks under load without body overhead.\n");
                break;
            case "OPTIONS":
                md.append("- Verify `Allow` header lists expected HTTP methods for this path.\n");
                md.append("- **CORS pre-flight**: send `Origin: https://app.example.com`, `Access-Control-Request-Method: POST`.\n");
                md.append("- Assert `Access-Control-Allow-Origin`, `Access-Control-Allow-Methods`, `Access-Control-Max-Age`.\n");
                md.append("- Status should be `200` or `204`.\n");
                break;
            case "TRACE":
                md.append("- **TRACE** should be disabled on production servers (security risk).\n");
                md.append("- If enabled: response body echoes the request — verify `Content-Type: message/http`.\n");
                md.append("- Negative test: verify server returns `405 Method Not Allowed` in prod.\n");
                break;
            default:
                md.append("- Use Karate `method ").append(method.toLowerCase()).append("` keyword.\n");
        }
        md.append("\n");
        // Content-negotiation matrix (applicable to all methods that have a response body)
        md.append("### Content-Negotiation Matrix\n\n");
        md.append("| Accept Header | Expected Status | Notes |\n|---|---|---|\n");
        md.append("| `application/json` | 200 | Default — always supported |\n");
        md.append("| `application/xml` | 200 / 406 | Only if API declares XML media type |\n");
        md.append("| `*/*` | 200 | Wildcard — server picks best format |\n");
        md.append("| `application/vnd.api+json` | 200 / 406 | JSON:API format if declared |\n");
        md.append("| `text/plain` | 406 | Should reject unsupported format |\n");
        md.append("| `application/octet-stream` | 200 / 406 | Binary endpoint only |\n");
        md.append("\n");
    }

    // =========================================================================
    // SECTION 4 — KARATE FEATURE FILE
    // =========================================================================
    private static void appendKarateFeatureSection(StringBuilder md, OpenAPI openAPI,
                                                    Map<String, Schema> schemaMap,
                                                    String path, String method, Operation op) {
        md.append("## 🥋 Karate Feature File\n\n");
        String opId     = safeOpId(op, method, path);
        String baseUrl  = resolveBaseUrl(openAPI);
        String tag      = op.getTags() != null && !op.getTags().isEmpty() ? op.getTags().get(0) : "perf";
        List<String> pathVars = extractPathVars(path);
        String pathExpr = buildKaratePath(path, pathVars);
        boolean hasBody = op.getRequestBody() != null && op.getRequestBody().getContent() != null;
        boolean isMultipart = hasBody && op.getRequestBody().getContent().keySet().stream()
                .anyMatch(k -> k.contains("multipart") || k.contains("octet-stream"));
        boolean has202 = op.getResponses() != null && op.getResponses().containsKey("202");
        boolean hasPagination = op.getParameters() != null && op.getParameters().stream()
                .anyMatch(p -> "query".equals(p.getIn()) && (
                        "page".equals(p.getName()) || "limit".equals(p.getName())
                     || "offset".equals(p.getName()) || "cursor".equals(p.getName())
                     || "pageSize".equals(p.getName()) || "pageNumber".equals(p.getName())));

        md.append("> File: `src/test/resources/perf/features/").append(opId).append(".feature`\n\n");
        md.append("```gherkin\n");
        md.append("# Generated by KarateGatlingPromptBuilder2\n");
        md.append("# Base URL: ").append(baseUrl).append("\n");
        md.append("@perf @").append(tag.replaceAll("\\s+", "-").toLowerCase()).append("\n");
        md.append("Feature: [PERF] ").append(method.toUpperCase()).append(" ").append(path)
                .append(" — ").append(op.getSummary() != null ? op.getSummary() : "Performance tests").append("\n\n");

        // Background
        md.append("  Background:\n");
        md.append("    * url baseUrl\n");
        appendAuthBackground(md, openAPI);
        md.append("    * header Content-Type = 'application/json'\n");
        md.append("    * header Accept = 'application/json'\n");
        md.append("    * header X-Correlation-ID = java.util.UUID.randomUUID().toString()\n");
        md.append("    * header X-Request-ID     = java.util.UUID.randomUUID().toString()\n");
        md.append("    * configure ssl            = true\n");
        md.append("    * configure connectTimeout = 5000\n");
        md.append("    * configure readTimeout    = 30000\n");
        for (String pv : pathVars)
            md.append("    * def ").append(pv).append(" = __gatlingSessionValue('").append(pv).append("')\n");
        md.append("\n");

        // 1. Smoke
        md.append("  # ── 1. Smoke ─────────────────────────────────────────────────────────────\n");
        md.append("  @smoke @perf-smoke\n");
        md.append("  Scenario: [SMOKE] ").append(method.toUpperCase()).append(" ").append(path)
                .append(" — single-user baseline\n");
        appendKarateStep(md, method, pathExpr, op, schemaMap, opId, "2xx", false, openAPI);
        md.append("\n");

        // 2. Load (data-driven)
        md.append("  # ── 2. Load — data-driven via CSV feeder ─────────────────────────────────\n");
        md.append("  @load @perf-load\n");
        md.append("  Scenario: [LOAD] ").append(method.toUpperCase()).append(" ").append(path)
                .append(" — concurrent users with feeder data\n");
        md.append("    # Feeder columns: ").append(buildCsvFeederHeader(schemaMap, op)).append("\n");
        appendKarateStep(md, method, pathExpr, op, schemaMap, opId, "2xx", false, openAPI);
        md.append("\n");

        // 3. Throughput
        md.append("  # ── 3. Throughput ────────────────────────────────────────────────────────\n");
        md.append("  @throughput @perf-throughput\n");
        md.append("  Scenario: [THROUGHPUT] ").append(method.toUpperCase()).append(" ").append(path)
                .append(" — maximum sustained RPS\n");
        appendKarateStep(md, method, pathExpr, op, schemaMap, opId, "2xx", false, openAPI);
        md.append("\n");

        // 4. Soak
        md.append("  # ── 4. Soak / Endurance ──────────────────────────────────────────────────\n");
        md.append("  @soak @perf-soak\n");
        md.append("  Scenario: [SOAK] ").append(method.toUpperCase()).append(" ").append(path)
                .append(" — long-running for memory/leak detection\n");
        appendKarateStep(md, method, pathExpr, op, schemaMap, opId, "2xx", false, openAPI);
        md.append("    * def elapsed = responseTime\n");
        md.append("    * assert elapsed < 3000\n");
        md.append("\n");

        // 5. Concurrency
        md.append("  # ── 5. Concurrency — simultaneous requests ────────────────────────────────\n");
        md.append("  @concurrency @perf-concurrency\n");
        md.append("  Scenario: [CONCURRENCY] Simultaneous requests — no data corruption\n");
        appendKarateStep(md, method, pathExpr, op, schemaMap, opId, "2xx", false, openAPI);
        md.append("    * match [200, 201, 204] contains responseStatus\n");
        md.append("\n");

        // 6. ETag / Conditional (GET)
        if ("GET".equalsIgnoreCase(method)) {
            md.append("  # ── 6. Conditional GET — ETag / If-None-Match ─────────────────────────\n");
            md.append("  @etag @conditional @perf-cache\n");
            md.append("  Scenario: [CACHE] Conditional GET with ETag — expect 304 on repeat\n");
            md.append("    # First request — get ETag\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * def etag = responseHeaders['ETag'] == null ? null : responseHeaders['ETag'][0]\n");
            md.append("    # Second request — conditional\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header If-None-Match = etag\n");
            md.append("    When method get\n");
            md.append("    Then match [200, 304] contains responseStatus\n");
            md.append("\n");
        }

        // Negative scenarios
        if (!POSITIVE_ONLY) {
            md.append("  # ── 7. Negative-Load — error injection ───────────────────────────────\n");
            md.append("  @negative @perf-negative\n");
            md.append("  Scenario: [NEGATIVE] Invalid payloads under load\n");
            appendKarateStep(md, method, pathExpr, op, schemaMap, opId, "4xx", true, openAPI);
            md.append("\n");

            md.append("  # ── 8. Auth Failure Load ─────────────────────────────────────────────\n");
            md.append("  @auth-failure @perf-auth\n");
            md.append("  Scenario: [AUTH-FAIL] Invalid token under load — expect 401\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Authorization = 'Bearer INVALID_TOKEN_PERF_TEST'\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then status 401\n");
            md.append("    And match response contains { message: '#string' }\n");
            md.append("    # RFC 7235: 401 must include WWW-Authenticate header\n");
            md.append("    * match responseHeaders['WWW-Authenticate'][0] == '#notnull'\n");
            md.append("\n");

            // Boundary tests with schema-constraint awareness
            md.append("  # ── 9. Boundary Payload Load ─────────────────────────────────────────\n");
            md.append("  @boundary @perf-boundary\n");
            md.append("  Scenario Outline: [BOUNDARY] <description> — expect <expectedStatus>\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And request <body>\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [<expectedStatus>] contains responseStatus\n");
            md.append("    Examples:\n");
            md.append("      | description                        | body                              | expectedStatus |\n");
            md.append("      | Empty payload                      | {}                                | 400, 422       |\n");
            md.append("      | Malformed JSON string              | { unclosed:                       | 400            |\n");
            md.append("      | Wrong Content-Type (text/plain)    | 'plain text body'                 | 415, 400       |\n");
            md.append("      | Oversized string field             | { name: '#(\"x\".repeat(100000))' } | 400, 413, 422  |\n");
            // Emit constraint-specific rows from request body schema
            io.swagger.v3.oas.models.parameters.RequestBody rb = resolveRequestBody(openAPI, op.getRequestBody());
            if (rb != null && rb.getContent() != null) {
                rb.getContent().entrySet().stream().findFirst().ifPresent(e -> {
                    Schema<?> s = resolveRef(e.getValue().getSchema(), schemaMap);
                    if (s != null) {
                        Map<String, Schema<?>> props = mergeAllOfProperties(s, schemaMap);
                        props.forEach((fname, fs) -> {
                            Schema<?> rs = resolveRef(fs, schemaMap);
                            if (rs == null) return;
                            if (rs.getMaxLength() != null) {
                                int overLen = Math.min(rs.getMaxLength() + 1, 256);
                                StringBuilder sb = new StringBuilder();
                                for (int xx = 0; xx < overLen; xx++) sb.append('x');
                                md.append("      | ").append(fname).append(" exceeds maxLength(").append(rs.getMaxLength())
                                  .append(") | { ").append(fname).append(": '").append(sb).append("' } | 400, 422 |\n");
                            }
                            if (rs.getMinLength() != null && rs.getMinLength() > 0)
                                md.append("      | ").append(fname).append(" below minLength(").append(rs.getMinLength())
                                  .append(") | { ").append(fname).append(": '' } | 400, 422 |\n");
                            if (rs.getMaximum() != null)
                                md.append("      | ").append(fname).append(" exceeds maximum(").append(rs.getMaximum())
                                  .append(") | { ").append(fname).append(": ").append(rs.getMaximum().longValue() + 1).append(" } | 400, 422 |\n");
                            if (rs.getMinimum() != null)
                                md.append("      | ").append(fname).append(" below minimum(").append(rs.getMinimum())
                                  .append(") | { ").append(fname).append(": ").append(rs.getMinimum().longValue() - 1).append(" } | 400, 422 |\n");
                            // exclusiveMinimum / exclusiveMaximum (OAS 3.1 boolean or number)
                            if (rs.getExclusiveMinimum() != null && rs.getExclusiveMinimum() && rs.getMinimum() != null)
                                md.append("      | ").append(fname).append(" equals exclusiveMinimum(").append(rs.getMinimum())
                                  .append(") | { ").append(fname).append(": ").append(rs.getMinimum()).append(" } | 400, 422 |\n");
                            if (rs.getExclusiveMaximum() != null && rs.getExclusiveMaximum() && rs.getMaximum() != null)
                                md.append("      | ").append(fname).append(" equals exclusiveMaximum(").append(rs.getMaximum())
                                  .append(") | { ").append(fname).append(": ").append(rs.getMaximum()).append(" } | 400, 422 |\n");
                            if (rs.getMultipleOf() != null)
                                md.append("      | ").append(fname).append(" not multiple of ").append(rs.getMultipleOf())
                                  .append(" | { ").append(fname).append(": ").append(rs.getMultipleOf().longValue() - 1).append(" } | 400, 422 |\n");
                            if (rs.getMaxItems() != null) {
                                StringBuilder sbItems = new StringBuilder();
                                for (int xx = 0; xx <= rs.getMaxItems(); xx++) { if (xx > 0) sbItems.append(","); sbItems.append("null"); }
                                md.append("      | ").append(fname).append(" exceeds maxItems(").append(rs.getMaxItems())
                                  .append(") | { ").append(fname).append(": [").append(sbItems).append("] } | 400, 422 |\n");
                            }
                            if (rs.getMinItems() != null && rs.getMinItems() > 0)
                                md.append("      | ").append(fname).append(" below minItems(").append(rs.getMinItems())
                                  .append(") | { ").append(fname).append(": [] } | 400, 422 |\n");
                            if (rs.getPattern() != null)
                                md.append("      | ").append(fname).append(" violates pattern `").append(rs.getPattern())
                                  .append("` | { ").append(fname).append(": 'INVALID!@#$%' } | 400, 422 |\n");
                            if (Boolean.TRUE.equals(rs.getUniqueItems()))
                                md.append("      | ").append(fname).append(" has duplicate items (uniqueItems)")
                                  .append(" | { ").append(fname).append(": ['dup','dup'] } | 400, 422 |\n");
                            // enum invalid value
                            if (rs.getEnum() != null && !rs.getEnum().isEmpty())
                                md.append("      | ").append(fname).append(" invalid enum value")
                                  .append(" | { ").append(fname).append(": 'TOTALLY_INVALID_ENUM_VALUE' } | 400, 422 |\n");
                            // Type mismatch: if string, send number; if number, send string
                            if ("string".equals(rs.getType()))
                                md.append("      | ").append(fname).append(" type mismatch (string→number)")
                                  .append(" | { ").append(fname).append(": 99999 } | 400, 422 |\n");
                            else if ("integer".equals(rs.getType()) || "number".equals(rs.getType()))
                                md.append("      | ").append(fname).append(" type mismatch (number→string)")
                                  .append(" | { ").append(fname).append(": 'not-a-number' } | 400, 422 |\n");
                        });
                        // additionalProperties: false → extra fields should be rejected
                        if (Boolean.FALSE.equals(s.getAdditionalProperties()) ||
                                (s.getAdditionalProperties() instanceof Boolean && !(Boolean) s.getAdditionalProperties())) {
                            md.append("      | Extra unknown field (additionalProperties:false) | { unknownExtraField99: 'x' } | 400, 422 |\n");
                        }
                    }
                });
            }
            md.append("\n");

            md.append("  # ── 10. Rate-Limit Trigger ───────────────────────────────────────────\n");
            md.append("  @rate-limit @perf-ratelimit\n");
            md.append("  Scenario: [RATE-LIMIT] Fire rapid requests — expect 429\n");
            md.append("    * def results = []\n");
            md.append("    * eval\n");
            md.append("        \"\"\"\n");
            md.append("        for (var i = 0; i < 20; i++) {\n");
            md.append("          var r = karate.call('classpath:perf/features/").append(opId).append(".feature@smoke');\n");
            md.append("          results.push(r.responseStatus);\n");
            md.append("        }\n");
            md.append("        \"\"\"\n");
            md.append("    * def has429 = results.filter(function(s){ return s == 429; }).length > 0\n");
            md.append("    * karate.log('Rate-limit triggered:', has429, 'statuses:', results)\n");
            md.append("    # Validate Retry-After and X-RateLimit-* headers on 429\n");
            md.append("    # * if (has429) match lastResponseHeaders['Retry-After'][0] == '#notnull'\n");
            md.append("    # * if (has429) match lastResponseHeaders['X-RateLimit-Remaining'][0] == '#string'\n");
            md.append("\n");
        }

        // JSON Patch scenario (PATCH operations or explicit json-patch content type)
        boolean hasJsonPatch = (op.getRequestBody() != null && op.getRequestBody().getContent() != null
                && op.getRequestBody().getContent().containsKey("application/json-patch+json"))
                || "PATCH".equalsIgnoreCase(method);
        boolean hasMergePatch = (op.getRequestBody() != null && op.getRequestBody().getContent() != null
                && op.getRequestBody().getContent().containsKey("application/merge-patch+json"));
        if (hasJsonPatch) {
            md.append("  # ── 10b. JSON Patch (RFC 6902) ───────────────────────────────────────\n");
            md.append("  @json-patch @perf-patch\n");
            md.append("  Scenario: [JSON-PATCH] RFC 6902 operation array under load\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Content-Type = 'application/json-patch+json'\n");
            md.append("    And request\n");
            md.append("    \"\"\"\n");
            md.append("    [\n");
            md.append("      { \"op\": \"replace\", \"path\": \"/status\", \"value\": \"active\" },\n");
            md.append("      { \"op\": \"add\",     \"path\": \"/tags/-\", \"value\": \"perf-test\" },\n");
            md.append("      { \"op\": \"remove\",  \"path\": \"/obsoleteField\" }\n");
            md.append("    ]\n");
            md.append("    \"\"\"\n");
            md.append("    When method patch\n");
            md.append("    Then match [200, 204] contains responseStatus\n");
            if (!POSITIVE_ONLY) {
                md.append("    # Negative: invalid op type\n");
                md.append("    # And request [{ \"op\": \"invalid\", \"path\": \"/x\", \"value\": 1 }]\n");
                md.append("    # Then match [400, 422] contains responseStatus\n");
            }
            md.append("\n");
        }
        if (hasMergePatch) {
            md.append("  # ── 10c. JSON Merge Patch (RFC 7396) ─────────────────────────────────\n");
            md.append("  @merge-patch @perf-patch\n");
            md.append("  Scenario Outline: [MERGE-PATCH] Partial update — <description>\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Content-Type = 'application/merge-patch+json'\n");
            md.append("    And request <body>\n");
            md.append("    When method patch\n");
            md.append("    Then match [200, 204] contains responseStatus\n");
            md.append("    Examples:\n");
            md.append("      | description                    | body                           |\n");
            md.append("      | Update single field            | { \"status\": \"active\" }          |\n");
            md.append("      | Null field = remove field      | { \"optionalField\": null }       |\n");
            md.append("      | Empty object = no-op           | {}                             |\n");
            md.append("\n");
        }

        // Binary file download scenario
        boolean hasBinaryResponse = op.getResponses() != null && op.getResponses().values().stream()
                .anyMatch(r -> { ApiResponse ar = resolveApiResponse(openAPI, r);
                    return ar != null && ar.getContent() != null && ar.getContent().keySet().stream()
                        .anyMatch(mt -> mt.contains("octet-stream") || mt.startsWith("image/") || mt.equals("application/pdf")); });
        if (hasBinaryResponse) {
            md.append("  # ── 10d. Binary File Download ────────────────────────────────────────\n");
            md.append("  @binary-download @perf-download\n");
            md.append("  Scenario: [BINARY-DOWNLOAD] File download under load\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Accept = 'application/octet-stream, image/*, application/pdf, */*'\n");
            md.append("    And configure charset = null\n");
            md.append("    When method get\n");
            md.append("    Then match [200, 206] contains responseStatus\n");
            md.append("    * match response == '#notnull'\n");
            md.append("    # Verify Content-Disposition header\n");
            md.append("    * match responseHeaders['Content-Type'][0] == '#notnull'\n");
            md.append("    # * match responseHeaders['Content-Disposition'][0] contains 'attachment'\n");
            md.append("    # * match responseHeaders['Content-Length'][0] == '#notnull'\n");
            md.append("    # Range request — 206\n");
            md.append("    # And header Range = 'bytes=0-1023'\n");
            md.append("    # Then status 206\n");
            md.append("\n");
        }

        // Discriminator variants
        if (GENERATE_DISCRIMINATOR_VARIANTS && op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().entrySet().stream().findFirst().ifPresent(e -> {
                Schema<?> bodySchema = resolveRef(e.getValue().getSchema(), schemaMap);
                if (bodySchema != null && bodySchema.getDiscriminator() != null) {
                    io.swagger.v3.oas.models.media.Discriminator disc = bodySchema.getDiscriminator();
                    md.append("  # ── 10e. Discriminator Variants ──────────────────────────────────\n");
                    String discProp = safe(disc.getPropertyName());
                    if (disc.getMapping() != null && !disc.getMapping().isEmpty()) {
                        disc.getMapping().forEach((variantName, schemaRef) -> {
                            md.append("  @variant @perf-variant-").append(variantName.toLowerCase().replaceAll("[^a-z0-9]", "-")).append("\n");
                            md.append("  Scenario: [VARIANT] Discriminator variant '").append(variantName).append("'\n");
                            md.append("    Given path ").append(pathExpr).append("\n");
                            md.append("    And request { ").append(discProp).append(": '").append(variantName).append("' }\n");
                            md.append("    When method ").append(method.toLowerCase()).append("\n");
                            md.append("    Then match [200, 201] contains responseStatus\n");
                            md.append("    And match response.").append(discProp).append(" == '").append(variantName).append("'\n\n");
                        });
                    } else {
                        md.append("  # No discriminator mapping defined — add variants manually for property '").append(discProp).append("'\n\n");
                    }
                }
            });
        }

        // Token refresh mid-test scenario
        if (GENERATE_TOKEN_REFRESH_SCENARIO) {
            md.append("  # ── 10f. Token Refresh Mid-Test ──────────────────────────────────────\n");
            md.append("  @token-refresh @perf-auth @soak\n");
            md.append("  Scenario: [TOKEN-REFRESH] Force token refresh and re-authenticate mid-test\n");
            md.append("    # Simulate token expiry: clear the token store cache\n");
            md.append("    * karate.set('__tokenStore', {})\n");
            md.append("    * def freshAuth = karate.call('classpath:auth/getToken.feature')\n");
            md.append("    * def newToken  = freshAuth.accessToken\n");
            md.append("    * match newToken == '#notnull'\n");
            md.append("    * header Authorization = 'Bearer ' + newToken\n");
            md.append("    # Now make API call with refreshed token\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            if (op.getRequestBody() != null)
                md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [200, 201, 204] contains responseStatus\n");
            md.append("    * karate.log('[TOKEN-REFRESH] refreshed token used, status:', responseStatus)\n");
            md.append("\n");
        }

        // Chained CRUD journey
        if (GENERATE_CHAINED_JOURNEY && ("POST".equalsIgnoreCase(method) || "GET".equalsIgnoreCase(method))) {
            String basePath = path.replaceAll("\\{[^}]+}", "").replaceAll("/$", "");
            md.append("  # ── 11. Chained CRUD Journey ─────────────────────────────────────────\n");
            md.append("  @journey @crud @perf-journey @parallel false\n");
            md.append("  Scenario: [JOURNEY] Create → Read → Update → Delete lifecycle\n");
            md.append("    # ── CREATE ──────────────────────────────────────────────────────────\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path '").append(basePath).append("'\n");
            if (hasBody)
                md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
            md.append("    When method post\n");
            md.append("    Then match [200, 201] contains responseStatus\n");
            md.append("    * def createdId = response.id != null ? response.id : (response.data != null ? response.data.id : null)\n");
            md.append("    * match createdId == '#notnull'\n\n");
            md.append("    # ── READ ─────────────────────────────────────────────────────────────\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path '").append(basePath).append("/' + createdId\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * match response.id == createdId\n\n");
            md.append("    # ── UPDATE (full replacement) ────────────────────────────────────────\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path '").append(basePath).append("/' + createdId\n");
            md.append("    And request read('classpath:data/").append(opId).append("_update.json')\n");
            md.append("    When method put\n");
            md.append("    Then match [200, 204] contains responseStatus\n\n");
            md.append("    # ── PATCH (partial update) ───────────────────────────────────────────\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path '").append(basePath).append("/' + createdId\n");
            md.append("    And header Content-Type = 'application/merge-patch+json'\n");
            md.append("    And request { \"status\": \"updated\" }\n");
            md.append("    When method patch\n");
            md.append("    Then match [200, 204] contains responseStatus\n\n");
            md.append("    # ── DELETE ───────────────────────────────────────────────────────────\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path '").append(basePath).append("/' + createdId\n");
            md.append("    When method delete\n");
            md.append("    Then match [200, 204] contains responseStatus\n\n");
            md.append("    # ── Verify deletion ──────────────────────────────────────────────────\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path '").append(basePath).append("/' + createdId\n");
            md.append("    When method get\n");
            md.append("    Then match [404, 410] contains responseStatus\n\n");
            md.append("    # ── Double DELETE — idempotency ─────────────────────────────────────\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path '").append(basePath).append("/' + createdId\n");
            md.append("    When method delete\n");
            md.append("    Then match [404, 410] contains responseStatus\n");
            md.append("    * karate.log('[JOURNEY] Double-delete idempotency check passed — status:', responseStatus)\n");
            md.append("\n");
        }

        // Pagination
        if (GENERATE_PAGINATION_SCENARIO && hasPagination && op.getParameters() != null) {
            md.append("  # ── 12. Pagination Load ──────────────────────────────────────────────\n");
            md.append("  @pagination @perf-pagination\n");
            md.append("  Scenario: [PAGINATION] Iterate pages under load — detect per-page degradation\n");
            md.append("    * def pageNum  = __gatlingSessionValue('page') || 1\n");
            md.append("    * def pageSize = __gatlingSessionValue('pageSize') || 20\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            op.getParameters().stream()
                    .filter(p -> "query".equals(p.getIn()) &&
                            (p.getName().matches("page|limit|offset|cursor|pageSize|pageNumber")))
                    .forEach(p -> md.append("    And param ").append(p.getName())
                            .append(" = __gatlingSessionValue('").append(p.getName()).append("') || 1\n"));
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    And match response == '#object'\n");
            md.append("    # * match response.totalCount == '#number'\n");
            md.append("    # * match response.data == '#[] #object'\n");
            md.append("    # Ensure response time does not degrade with page number\n");
            md.append("    * assert responseTime < 3000\n");
            md.append("\n");
        }

        // File upload
        if (GENERATE_FILE_UPLOAD_SCENARIO && isMultipart) {
            md.append("  # ── 13. Multipart / File Upload ──────────────────────────────────────\n");
            md.append("  @upload @perf-upload\n");
            md.append("  Scenario: [UPLOAD] Multipart file upload under load\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path ").append(pathExpr).append("\n");
            md.append("    And multipart file file = { read: 'classpath:data/test-upload.csv', filename: 'test.csv', contentType: 'text/csv' }\n");
            md.append("    And multipart field description = 'perf-test upload'\n");
            md.append("    And multipart field timestamp   = java.time.Instant.now().toString()\n");
            // Detect if any multipart field uses application/json (complex nested JSON part)
            boolean hasJsonPart = op.getRequestBody() != null && op.getRequestBody().getContent() != null
                    && op.getRequestBody().getContent().entrySet().stream().anyMatch(e ->
                        e.getKey().contains("multipart") && e.getValue().getEncoding() != null
                        && e.getValue().getEncoding().values().stream().anyMatch(enc ->
                            enc.getContentType() != null && enc.getContentType().contains("application/json")));
            if (hasJsonPart) {
                md.append("    # Nested JSON part in multipart — use application/json content type for that field\n");
                md.append("    And multipart field metadata = { read: 'classpath:data/").append(opId).append("_valid.json', contentType: 'application/json' }\n");
            }
            md.append("    When method post\n");
            md.append("    Then match [200, 201, 202] contains responseStatus\n");
            if (!POSITIVE_ONLY) {
                md.append("    # Negative: oversized file → 413\n");
                md.append("    # And multipart file file = { read: 'classpath:data/huge-file.bin', filename: 'big.bin', contentType: 'application/octet-stream' }\n");
                md.append("    # Then match [400, 413] contains responseStatus\n");
                md.append("    # Negative: wrong content-type in part\n");
                md.append("    # And multipart field file = 'not-a-file'\n");
                md.append("    # Then match [400, 415] contains responseStatus\n");
            }
            md.append("\n");
        }

        // Async / 202 polling
        if (GENERATE_ASYNC_POLLING && has202) {
            md.append("  # ── 14. Async 202 Polling ───────────────────────────────────────────\n");
            md.append("  @async @polling @perf-async\n");
            md.append("  Scenario: [ASYNC] Submit → poll until complete\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            if (hasBody) md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then status 202\n");
            md.append("    * def jobUrl = responseHeaders['Location'] == null ? null : responseHeaders['Location'][0]\n");
            md.append("    * def jobId  = response.jobId != null ? response.jobId : (response.id != null ? response.id : response.operationId)\n\n");
            md.append("    * def pollResult = null\n");
            md.append("    * def maxAttempts = 30\n");
            md.append("    * eval\n");
            md.append("        \"\"\"\n");
            md.append("        for (var i = 0; i < maxAttempts; i++) {\n");
            md.append("          java.lang.Thread.sleep(2000);\n");
            md.append("          var r = karate.call('classpath:perf/helpers/pollJob.feature', { jobUrl: jobUrl, jobId: jobId });\n");
            md.append("          if (r.status === 'COMPLETED' || r.status === 'FAILED') { pollResult = r; break; }\n");
            md.append("        }\n");
            md.append("        \"\"\"\n");
            md.append("    * match pollResult.status == 'COMPLETED'\n");
            md.append("    * match pollResult.result == '#notnull'\n");
            md.append("\n");
        }

        // Response header matchers
        md.append("  # ── 15. Response Header + Security Header Assertions ─────────────────\n");
        md.append("  @headers @perf-headers\n");
        md.append("  Scenario: [HEADERS] Validate security + correlation response headers\n");
        md.append("    * def corrId = java.util.UUID.randomUUID().toString()\n");
        md.append("    Given path ").append(pathExpr).append("\n");
        md.append("    And header X-Correlation-ID = corrId\n");
        if (op.getRequestBody() != null && !isMultipart)
            md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then match [200, 201, 204] contains responseStatus\n");
        md.append("    # Security headers\n");
        md.append("    * match responseHeaders['X-Content-Type-Options'][0]    == 'nosniff'\n");
        md.append("    * match responseHeaders['X-Frame-Options'][0]           == '#regex DENY|SAMEORIGIN'\n");
        md.append("    * match responseHeaders['Strict-Transport-Security'][0] == '#notnull'\n");
        md.append("    * match responseHeaders['Content-Security-Policy'][0]   == '#notnull'\n");
        md.append("    # Correlation ID echo — server must echo back the sent X-Correlation-ID\n");
        md.append("    # * match responseHeaders['X-Correlation-ID'][0] == corrId\n");
        md.append("    # Cache / rate-limit headers\n");
        md.append("    * match responseHeaders['Cache-Control'] == '#notnull'\n");
        md.append("    # * match responseHeaders['X-RateLimit-Remaining'][0] == '#string'\n");
        md.append("    # * match responseHeaders['X-RateLimit-Limit'][0]     == '#string'\n");
        md.append("    # * match responseHeaders['X-RateLimit-Reset'][0]     == '#string'\n");
        md.append("    # Content-Type must be present for non-204 responses\n");
        md.append("    # * match responseHeaders['Content-Type'][0] contains 'application/json'\n");
        md.append("\n");

        // ── 16. oneOf / anyOf per-variant scenarios ─────────────────────────────
        if (GENERATE_COMPOSITION_VARIANTS && op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().entrySet().stream().findFirst().ifPresent(ent -> {
                Schema<?> bodySchema = resolveRef(ent.getValue().getSchema(), schemaMap);
                if (bodySchema == null) return;
                List<Schema> variants = new ArrayList<>();
                String compositionType = "";
                if (bodySchema.getOneOf() != null && !bodySchema.getOneOf().isEmpty()) {
                    variants.addAll(bodySchema.getOneOf());
                    compositionType = "oneOf";
                } else if (bodySchema.getAnyOf() != null && !bodySchema.getAnyOf().isEmpty()) {
                    variants.addAll(bodySchema.getAnyOf());
                    compositionType = "anyOf";
                }
                if (!variants.isEmpty()) {
                    md.append("  # ── 16. ").append(compositionType.toUpperCase()).append(" Variant Scenarios ──────────────────────────────────\n");
                    for (int vi = 0; vi < variants.size(); vi++) {
                        Schema<?> variant = resolveRef(variants.get(vi), schemaMap);
                        String variantLabel = variant != null && variant.getTitle() != null
                                ? variant.getTitle().replaceAll("[^a-zA-Z0-9]", "-")
                                : (compositionType + "-variant-" + (vi + 1));
                        String variantTag = variantLabel.toLowerCase().replaceAll("-+", "-");
                        md.append("  @").append(variantTag).append(" @perf-variant\n");
                        md.append("  Scenario: [").append(compositionType.toUpperCase()).append("-VARIANT-").append(vi + 1)
                          .append("] ").append(variantLabel).append("\n");
                        md.append("    Given path ").append(pathExpr).append("\n");
                        md.append("    # Variant ").append(vi + 1).append(" of ").append(variants.size())
                          .append(" — title: ").append(variant != null && variant.getTitle() != null ? variant.getTitle() : "unnamed").append("\n");
                        if (variant != null) {
                            StringBuilder variantSample = new StringBuilder();
                            appendSampleJson(variantSample, variant, schemaMap, new HashSet<>(), 2);
                            md.append("    And request\n    \"\"\"\n    ").append(variantSample.toString().trim()).append("\n    \"\"\"\n");
                        } else {
                            md.append("    And request read('classpath:data/").append(opId).append("_variant").append(vi + 1).append(".json')\n");
                        }
                        md.append("    When method ").append(method.toLowerCase()).append("\n");
                        md.append("    Then match [200, 201] contains responseStatus\n\n");
                    }
                }
            });
        }

        // ── 17. x-www-form-urlencoded scenario ──────────────────────────────────
        boolean hasFormUrlEncoded = GENERATE_FORM_ENCODED_SCENARIO
                && op.getRequestBody() != null && op.getRequestBody().getContent() != null
                && op.getRequestBody().getContent().containsKey("application/x-www-form-urlencoded");
        if (hasFormUrlEncoded) {
            md.append("  # ── 17. Form URL-Encoded Scenario ────────────────────────────────────\n");
            md.append("  @form-encoded @perf-form\n");
            md.append("  Scenario: [FORM-ENCODED] Submit x-www-form-urlencoded body\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Content-Type = 'application/x-www-form-urlencoded'\n");
            io.swagger.v3.oas.models.parameters.RequestBody formRb = resolveRequestBody(openAPI, op.getRequestBody());
            if (formRb != null && formRb.getContent() != null) {
                MediaType formMedia = formRb.getContent().get("application/x-www-form-urlencoded");
                if (formMedia != null && formMedia.getSchema() != null) {
                    Schema<?> formSchema = resolveRef(formMedia.getSchema(), schemaMap);
                    if (formSchema != null && formSchema.getProperties() != null) {
                        formSchema.getProperties().forEach((fname, fSchema) -> {
                            Schema<?> rs = resolveRef(fSchema, schemaMap);
                            StringBuilder sv = new StringBuilder();
                            appendSampleJson(sv, rs, schemaMap, new HashSet<>(), 0);
                            md.append("    And form field ").append(fname).append(" = ")
                              .append(sv.toString().replace("\"", "'")).append("\n");
                        });
                    } else {
                        md.append("    And form field fieldName = 'fieldValue'\n");
                    }
                }
            }
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [200, 201] contains responseStatus\n");
            if (!POSITIVE_ONLY) {
                md.append("\n");
                md.append("  @form-encoded-negative\n");
                md.append("  Scenario: [FORM-ENCODED-NEG] Empty form body — expect 400\n");
                md.append("    Given path ").append(pathExpr).append("\n");
                md.append("    And header Content-Type = 'application/x-www-form-urlencoded'\n");
                md.append("    And request ''\n");
                md.append("    When method ").append(method.toLowerCase()).append("\n");
                md.append("    Then match [400, 422] contains responseStatus\n");
            }
            md.append("\n");
        }

        // ── 18. Range / 206 Partial Content scenario (GET with binary/large response) ─
        boolean has206 = op.getResponses() != null && op.getResponses().containsKey("206");
        if (GENERATE_RANGE_SCENARIO && "GET".equalsIgnoreCase(method) && (hasBinaryResponse || has206)) {
            md.append("  # ── 18. Range Request / 206 Partial Content ─────────────────────────\n");
            md.append("  @range @perf-range\n");
            md.append("  Scenario: [RANGE] HTTP Range request — partial content under load\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Range = 'bytes=0-1023'\n");
            md.append("    And configure charset = null\n");
            md.append("    When method get\n");
            md.append("    Then match [200, 206] contains responseStatus\n");
            md.append("    # If 206: verify Content-Range header\n");
            md.append("    * if (responseStatus == 206) karate.match(responseHeaders['Content-Range'][0], '#regex bytes \\\\d+-\\\\d+/\\\\d+')\n");
            if (!POSITIVE_ONLY) {
                md.append("\n");
                md.append("  @range-invalid\n");
                md.append("  Scenario: [RANGE-NEG] Invalid range — expect 416\n");
                md.append("    Given path ").append(pathExpr).append("\n");
                md.append("    And header Range = 'bytes=99999999-999999999'\n");
                md.append("    When method get\n");
                md.append("    Then match [416, 200] contains responseStatus\n");
            }
            md.append("\n");
        }

        // ── 19. Optimistic locking / 412 Precondition Failed ────────────────────
        boolean hasPrecondition = ("PUT".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method) || "DELETE".equalsIgnoreCase(method));
        if (GENERATE_OPTIMISTIC_LOCK_SCENARIO && hasPrecondition && !POSITIVE_ONLY) {
            md.append("  # ── 19. Optimistic Locking / 412 Precondition Failed ─────────────────\n");
            md.append("  @optimistic-lock @perf-412\n");
            md.append("  Scenario: [PRECONDITION] Stale ETag → 412 under concurrent load\n");
            md.append("    # Step 1: GET to obtain current ETag\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path ").append(pathExpr).append("\n");
            md.append("    When method get\n");
            md.append("    Then match [200, 404] contains responseStatus\n");
            md.append("    * def currentEtag = responseHeaders['ETag'] == null ? null : responseHeaders['ETag'][0]\n");
            md.append("    # Step 2: Send with stale/wrong ETag\n");
            md.append("    Given url baseUrl\n");
            md.append("    And path ").append(pathExpr).append("\n");
            md.append("    And header If-Match = '\"stale-etag-12345\"'\n");
            if (op.getRequestBody() != null)
                md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [412, 428] contains responseStatus\n");
            md.append("    And match response contains { message: '#string' }\n\n");
        }

        // ── 20. 405 Method Not Allowed ───────────────────────────────────────────
        if (GENERATE_METHOD_NOT_ALLOWED_SCENARIO && !POSITIVE_ONLY) {
            md.append("  # ── 20. 405 Method Not Allowed ──────────────────────────────────────\n");
            md.append("  @method-not-allowed @perf-405\n");
            md.append("  Scenario: [405] Wrong HTTP method — expect 405\n");
            // Pick a method that is NOT the current one
            String wrongMethod;
            switch (method.toUpperCase()) {
                case "GET":    wrongMethod = "delete"; break;
                case "POST":   wrongMethod = "delete"; break;
                case "PUT":    wrongMethod = "post";   break;
                case "PATCH":  wrongMethod = "delete"; break;
                case "DELETE": wrongMethod = "post";   break;
                default:       wrongMethod = "get";    break;
            }
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    When method ").append(wrongMethod).append("\n");
            md.append("    Then match [405, 404] contains responseStatus\n");
            md.append("    # Verify Allow header lists supported methods\n");
            md.append("    # * match responseHeaders['Allow'][0] contains '").append(method.toUpperCase()).append("'\n\n");
        }

        // ── 21. Idempotency-Key scenario (POST) ──────────────────────────────────
        if (GENERATE_IDEMPOTENCY_SCENARIO && "POST".equalsIgnoreCase(method)) {
            md.append("  # ── 21. Idempotency-Key ──────────────────────────────────────────────\n");
            md.append("  @idempotency @perf-idempotency\n");
            md.append("  Scenario: [IDEMPOTENCY] Same Idempotency-Key twice — no duplicate resource\n");
            md.append("    * def idempKey = java.util.UUID.randomUUID().toString()\n");
            md.append("    # First call\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Idempotency-Key = idempKey\n");
            if (op.getRequestBody() != null)
                md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
            md.append("    When method post\n");
            md.append("    Then match [200, 201] contains responseStatus\n");
            md.append("    * def firstResponseId = response.id\n\n");
            md.append("    # Second call with same key — must return same result, no new resource\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Idempotency-Key = idempKey\n");
            if (op.getRequestBody() != null)
                md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
            md.append("    When method post\n");
            md.append("    Then match [200, 201] contains responseStatus\n");
            md.append("    * def secondResponseId = response.id\n");
            md.append("    * match secondResponseId == firstResponseId\n\n");
        }

        // ── 22. 410 Gone (after delete) ──────────────────────────────────────────
        if ("GET".equalsIgnoreCase(method)) {
            md.append("  # ── 22. 410 Gone — Deleted Resource ──────────────────────────────────\n");
            md.append("  @gone @perf-410\n");
            md.append("  Scenario: [410-GONE] Accessing permanently deleted resource\n");
            md.append("    # Use an ID known to have been deleted (pre-populated in feeder)\n");
            md.append("    * def deletedId = __gatlingSessionValue('deletedId') || '00000000-gone-0000-0000-000000000000'\n");
            md.append("    Given path '").append(path.replaceAll("\\{[^}]+}", "' + deletedId + '")).append("'\n");
            md.append("    When method get\n");
            md.append("    Then match [404, 410] contains responseStatus\n\n");
        }

        // ── 22b. DELETE-specific scenarios ────────────────────────────────────────
        if ("DELETE".equalsIgnoreCase(method)) {
            md.append("  # ── 22b. Idempotent DELETE — second call returns 404/410 ────────────\n");
            md.append("  @idempotent-delete @perf-delete\n");
            md.append("  Scenario: [DELETE-IDEMPOTENT] Second DELETE on same resource → 404/410\n");
            md.append("    # First DELETE\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    When method delete\n");
            md.append("    Then match [200, 204, 404] contains responseStatus\n\n");
            md.append("    # Second DELETE — resource already gone\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    When method delete\n");
            md.append("    Then match [404, 410] contains responseStatus\n\n");

            md.append("  # ── 22c. Soft-delete verification — GET after DELETE ────────────────\n");
            md.append("  @soft-delete @perf-delete\n");
            md.append("  Scenario: [SOFT-DELETE] GET after DELETE returns 404 or 410\n");
            md.append("    # Delete the resource\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    When method delete\n");
            md.append("    Then match [200, 204, 404] contains responseStatus\n\n");
            md.append("    # Verify GET returns not-found\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    When method get\n");
            md.append("    Then match [404, 410] contains responseStatus\n\n");

            md.append("  # ── 22d. 410 Gone — Deleted resource check ────────────────────────\n");
            md.append("  @gone @perf-410\n");
            md.append("  Scenario: [410-GONE] Accessing permanently deleted resource\n");
            md.append("    * def deletedId = __gatlingSessionValue('deletedId') || '00000000-gone-0000-0000-000000000000'\n");
            md.append("    Given path '").append(path.replaceAll("\\{[^}]+}", "' + deletedId + '")).append("'\n");
            md.append("    When method delete\n");
            md.append("    Then match [404, 410] contains responseStatus\n\n");
        }

        // ── 23. Content-Negotiation scenario ─────────────────────────────────────
        if (GENERATE_CONNEG_SCENARIO) {
            md.append("  # ── 23. Content-Negotiation ──────────────────────────────────────────\n");
            md.append("  @content-negotiation @perf-conneg\n");
            md.append("  Scenario Outline: [CONNEG] Accept: <acceptType> — expect <expectedStatus>\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Accept = '<acceptType>'\n");
            if (op.getRequestBody() != null && !isMultipart)
                md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [<expectedStatus>] contains responseStatus\n");
            md.append("    Examples:\n");
            md.append("      | acceptType                  | expectedStatus |\n");
            md.append("      | application/json            | 200, 201, 204  |\n");
            md.append("      | */*                         | 200, 201, 204  |\n");
            // Detect if API declares XML
            boolean hasXml = op.getResponses() != null && op.getResponses().values().stream().anyMatch(r -> {
                ApiResponse ar = resolveApiResponse(openAPI, r);
                return ar != null && ar.getContent() != null && ar.getContent().containsKey("application/xml");
            });
            if (hasXml) md.append("      | application/xml             | 200, 201, 204  |\n");
            else        md.append("      | application/xml             | 406, 200       |\n");
            md.append("      | text/plain                  | 406, 415       |\n");
            md.append("      | application/unsupported+xyz | 406            |\n");
            md.append("\n");
        }

        // ── 24. HEAD scenario — headers without body ─────────────────────────
        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)) {
            md.append("  # ── 24. HEAD — headers-only verification ─────────────────────────────\n");
            md.append("  @head-check @perf-head\n");
            md.append("  Scenario: [HEAD] Verify headers without body transfer\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    When method head\n");
            md.append("    Then match [200, 204] contains responseStatus\n");
            md.append("    And match response == ''\n");
            md.append("    * match responseHeaders['Content-Type'] == '#notnull'\n");
            md.append("    # * match responseHeaders['Content-Length'][0] == '#notnull'\n");
            md.append("\n");
        }

        // ── 25. OPTIONS / CORS pre-flight ────────────────────────────────────
        if ("OPTIONS".equalsIgnoreCase(method)) {
            md.append("  # ── 25. OPTIONS / CORS Pre-flight ───────────────────────────────────\n");
            md.append("  @cors @options @perf-cors\n");
            md.append("  Scenario: [OPTIONS] CORS pre-flight — verify Allow and Access-Control headers\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Origin = 'https://app.example.com'\n");
            md.append("    And header Access-Control-Request-Method = '").append(method.toUpperCase()).append("'\n");
            md.append("    And header Access-Control-Request-Headers = 'Authorization, Content-Type'\n");
            md.append("    When method options\n");
            md.append("    Then match [200, 204] contains responseStatus\n");
            md.append("    * match responseHeaders['Allow'][0] == '#notnull'\n");
            md.append("    # * match responseHeaders['Access-Control-Allow-Origin'][0] == '#notnull'\n");
            md.append("    # * match responseHeaders['Access-Control-Allow-Methods'][0] == '#notnull'\n");
            md.append("    # * match responseHeaders['Access-Control-Max-Age'][0] == '#notnull'\n");
            md.append("\n");
        }

        // ── 26. TRACE — security guard (should be 405 in prod) ───────────────
        if ("TRACE".equalsIgnoreCase(method)) {
            md.append("  # ── 26. TRACE — security disabled check ──────────────────────────────\n");
            md.append("  @trace-security @perf-trace\n");
            md.append("  Scenario: [TRACE-SECURITY] TRACE must be disabled in production\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    When method trace\n");
            md.append("    # TRACE should be rejected in prod: expect 405\n");
            md.append("    Then match [405, 403, 501] contains responseStatus\n");
            md.append("    * karate.log('[SECURITY] TRACE method status:', responseStatus, '— must not be 200')\n");
            md.append("\n");
        }

        // ── 27. WWW-Authenticate header on 401 ────────────────────────────────
        if (!POSITIVE_ONLY) {
            md.append("  # ── 27. WWW-Authenticate Validation (RFC 7235) ──────────────────────\n");
            md.append("  @www-authenticate @perf-auth\n");
            md.append("  Scenario: [WWW-AUTH] 401 response includes WWW-Authenticate header\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Authorization = 'Bearer EXPIRED_OR_INVALID'\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then status 401\n");
            md.append("    * match responseHeaders['WWW-Authenticate'][0] == '#notnull'\n");
            md.append("    * match responseHeaders['WWW-Authenticate'][0] contains 'Bearer'\n");
            md.append("    # RFC 7235: realm must be present\n");
            md.append("    # * match responseHeaders['WWW-Authenticate'][0] == '#regex .*realm=.*'\n\n");
        }

        // ── 28. Unicode / i18n boundary payloads ──────────────────────────────
        if (!POSITIVE_ONLY && hasBody) {
            md.append("  # ── 28. Unicode / i18n Boundary Payloads ─────────────────────────────\n");
            md.append("  @i18n @unicode @perf-i18n\n");
            md.append("  Scenario Outline: [i18n] Unicode edge — <description>\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And request { name: '<value>' }\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [200, 201, 400, 422] contains responseStatus\n");
            md.append("    Examples:\n");
            md.append("      | description        | value                              |\n");
            md.append("      | Emoji              | \\uD83D\\uDE00\\uD83C\\uDF89\\uD83D\\uDE80 |\n");
            md.append("      | CJK Chinese        | 中文测试数据                         |\n");
            md.append("      | CJK Japanese       | テスト日本語データ                   |\n");
            md.append("      | RTL Arabic         | مرحبا بالعالم                       |\n");
            md.append("      | Cyrillic           | Тест кириллицы                     |\n");
            md.append("      | Diacritics         | Ünïcödé ñoño                       |\n");
            md.append("      | Zero-width chars   | test\\u200Bdata\\u200Bhere           |\n");
            md.append("      | Null byte          | test\\u0000data                     |\n");
            md.append("      | Very long 10K      | #(karate.repeat('x', 10000))       |\n");
            md.append("      | Mixed script       | Hello中文مرحباテスト                |\n");
            md.append("\n");
        }

        // ── 29. Empty / Null body edge cases ──────────────────────────────────
        if (!POSITIVE_ONLY && hasBody) {
            md.append("  # ── 29. Empty / Null Body Edge Cases ─────────────────────────────────\n");
            md.append("  @empty-body @perf-empty\n");
            md.append("  Scenario: [EMPTY-BODY] Empty JSON object → expect 400 or accepted\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And request {}\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [200, 201, 400, 422] contains responseStatus\n\n");
            md.append("  @null-body @perf-empty\n");
            md.append("  Scenario: [NULL-BODY] Empty string body → expect 400\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And request ''\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [400, 415, 422] contains responseStatus\n\n");
            md.append("  @empty-array @perf-empty\n");
            md.append("  Scenario: [EMPTY-ARRAY] Array body [] → expect 400 or accepted\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And request []\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [200, 201, 400, 422] contains responseStatus\n\n");
        }

        // ── 30. If-Modified-Since / If-Unmodified-Since ───────────────────────
        if ("GET".equalsIgnoreCase(method)) {
            md.append("  # ── 30. Conditional Date Headers (If-Modified-Since) ─────────────────\n");
            md.append("  @conditional-date @perf-cache\n");
            md.append("  Scenario: [IF-MODIFIED-SINCE] Date-based conditional GET → 304\n");
            md.append("    # First: GET to capture Last-Modified\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * def lastMod = responseHeaders['Last-Modified'] != null ? responseHeaders['Last-Modified'][0] : null\n");
            md.append("    # Second: conditional GET\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header If-Modified-Since = lastMod\n");
            md.append("    When method get\n");
            md.append("    Then match [200, 304] contains responseStatus\n");
            md.append("    * if (responseStatus == 304) match response == ''\n\n");
        }
        if ("PUT".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method)) {
            md.append("  # ── 30. If-Unmodified-Since → 412 ───────────────────────────────────\n");
            md.append("  @conditional-date @perf-412\n");
            md.append("  Scenario: [IF-UNMODIFIED-SINCE] Stale date → 412\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header If-Unmodified-Since = 'Wed, 01 Jan 2020 00:00:00 GMT'\n");
            if (op.getRequestBody() != null)
                md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
            md.append("    When method ").append(method.toLowerCase()).append("\n");
            md.append("    Then match [200, 412] contains responseStatus\n\n");
        }

        // ── 31. Pagination negative edge cases (GET only) ─────────────────────
        if (!POSITIVE_ONLY && hasPagination && "GET".equalsIgnoreCase(method)) {
            md.append("  # ── 31. Pagination Negative Edge Cases ───────────────────────────────\n");
            md.append("  @pagination-negative @perf-pagination\n");
            md.append("  Scenario Outline: [PAGINATION-NEG] page=<page>, pageSize=<pageSize> → <expected>\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And param page     = <page>\n");
            md.append("    And param pageSize = <pageSize>\n");
            md.append("    When method get\n");
            md.append("    Then match [<expected>] contains responseStatus\n");
            md.append("    Examples:\n");
            md.append("      | page   | pageSize    | expected   |\n");
            md.append("      | -1     | 10          | 400        |\n");
            md.append("      | 0      | 10          | 200, 400   |\n");
            md.append("      | 1      | 0           | 400        |\n");
            md.append("      | 1      | -1          | 400        |\n");
            md.append("      | 1      | 2147483647  | 200, 400   |\n");
            md.append("      | 999999 | 10          | 200        |\n\n");
            md.append("  @pagination-cursor-invalid\n");
            md.append("  Scenario: [PAGINATION-CURSOR] Expired/invalid cursor → 400\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And param cursor = 'expired-or-invalid-cursor-token'\n");
            md.append("    When method get\n");
            md.append("    Then match [400, 422] contains responseStatus\n\n");
        }

        // ── 32. Content-Length validation ──────────────────────────────────────
        md.append("  # ── 32. Content-Length Validation ─────────────────────────────────────\n");
        md.append("  @content-length @perf-headers\n");
        md.append("  Scenario: [CONTENT-LENGTH] Validate Content-Length matches body\n");
        md.append("    Given path ").append(pathExpr).append("\n");
        if (op.getRequestBody() != null && !isMultipart)
            md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then match [200, 201, 204] contains responseStatus\n");
        md.append("    * def cl = responseHeaders['Content-Length'] != null ? responseHeaders['Content-Length'][0] : null\n");
        md.append("    * def te = responseHeaders['Transfer-Encoding'] != null ? responseHeaders['Transfer-Encoding'][0] : null\n");
        md.append("    # Chunked → no Content-Length; otherwise Content-Length must match body\n");
        md.append("    * if (te != null && te.contains('chunked')) assert cl == null\n");
        md.append("    * if (cl != null) assert parseInt(cl) >= 0\n\n");

        // ── 33. Retry-After on 429 ───────────────────────────────────────────
        if (!POSITIVE_ONLY) {
            md.append("  # ── 33. Retry-After Header on 429 ────────────────────────────────────\n");
            md.append("  @retry-after @perf-ratelimit\n");
            md.append("  Scenario: [RETRY-AFTER] 429 response includes Retry-After header\n");
            md.append("    * def statusCodes = []\n");
            md.append("    * def retryHeader = null\n");
            md.append("    * eval\n");
            md.append("        \"\"\"\n");
            md.append("        for (var i = 0; i < 50; i++) {\n");
            md.append("          var r = karate.call('classpath:perf/features/").append(opId).append(".feature@smoke');\n");
            md.append("          statusCodes.push(r.responseStatus);\n");
            md.append("          if (r.responseStatus == 429 && r.responseHeaders['Retry-After'] != null) {\n");
            md.append("            retryHeader = r.responseHeaders['Retry-After'][0];\n");
            md.append("            break;\n");
            md.append("          }\n");
            md.append("        }\n");
            md.append("        \"\"\"\n");
            md.append("    * def has429 = statusCodes.filter(function(s){ return s == 429; }).length > 0\n");
            md.append("    * if (has429) match retryHeader == '#notnull'\n");
            md.append("    * if (has429) karate.log('Retry-After:', retryHeader)\n\n");
        }

        // ── 34. CORS preflight for non-OPTIONS methods ───────────────────────
        if (!"OPTIONS".equalsIgnoreCase(method)) {
            md.append("  # ── 34. CORS Preflight (cross-origin pre-flight for ").append(method.toUpperCase()).append(") ──\n");
            md.append("  @cors @perf-cors\n");
            md.append("  Scenario: [CORS] Preflight OPTIONS for ").append(method.toUpperCase()).append("\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Origin = 'https://trusted-app.example.com'\n");
            md.append("    And header Access-Control-Request-Method = '").append(method.toUpperCase()).append("'\n");
            md.append("    And header Access-Control-Request-Headers = 'Authorization, Content-Type'\n");
            md.append("    When method options\n");
            md.append("    Then match [200, 204] contains responseStatus\n");
            md.append("    * match responseHeaders['Access-Control-Allow-Origin'][0] == '#notnull'\n");
            md.append("    * match responseHeaders['Access-Control-Allow-Methods'][0] == '#notnull'\n");
            md.append("    * def maxAge = responseHeaders['Access-Control-Max-Age'] != null ? responseHeaders['Access-Control-Max-Age'][0] : null\n");
            md.append("    * if (maxAge != null) assert parseInt(maxAge) > 0\n\n");
        }

        // ── 35. Empty collection (GET) ───────────────────────────────────────
        if ("GET".equalsIgnoreCase(method)) {
            md.append("  # ── 35. Empty Collection Response ─────────────────────────────────────\n");
            md.append("  @empty-collection @perf-edge\n");
            md.append("  Scenario: [EMPTY-COLLECTION] Filter returning zero results\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And param filter = 'nonexistent-' + java.util.UUID.randomUUID().toString()\n");
            md.append("    When method get\n");
            md.append("    Then status 200\n");
            md.append("    * match response == '#[]' || response.data == '#[]' || response.items == '#[]'\n\n");
        }

        // ── 36. PATCH null-field injection (RFC 7396 merge-patch) ─────────────
        if ("PATCH".equalsIgnoreCase(method) && hasBody) {
            md.append("  # ── 36. PATCH Null-Field Injection ───────────────────────────────────\n");
            md.append("  @patch-null @perf-patch-null\n");
            md.append("  Scenario Outline: [PATCH-NULL] Send null for <field> → clears or rejects\n");
            md.append("    Given path ").append(pathExpr).append("\n");
            md.append("    And header Content-Type = 'application/merge-patch+json'\n");
            md.append("    And request { '<field>': null }\n");
            md.append("    When method patch\n");
            md.append("    Then match [200, 204, 400, 422] contains responseStatus\n");
            md.append("    Examples:\n");
            md.append("      | field |\n");
            // Extract field names from request body schema
            io.swagger.v3.oas.models.parameters.RequestBody patchRb = resolveRequestBody(openAPI, op.getRequestBody());
            if (patchRb != null && patchRb.getContent() != null) {
                patchRb.getContent().entrySet().stream().findFirst().ifPresent(e -> {
                    Schema<?> patchSchema = resolveRef(e.getValue().getSchema(), schemaMap);
                    if (patchSchema != null && patchSchema.getProperties() != null) {
                        patchSchema.getProperties().keySet().forEach(fname ->
                            md.append("      | ").append(fname).append(" |\n"));
                    }
                });
            }
            if (md.charAt(md.length() - 1) != '\n') md.append("\n");
            md.append("\n");
        }

        // ── 37. Response time SLA assertion per scenario ─────────────────────
        md.append("  # ── 37. Response Time SLA Assertion ──────────────────────────────────\n");
        md.append("  @sla @response-time @perf-sla\n");
        md.append("  Scenario Outline: [SLA] ").append(method.toUpperCase()).append(" response time < <maxMs>ms\n");
        md.append("    Given path ").append(pathExpr).append("\n");
        if (op.getRequestBody() != null && !isMultipart)
            md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
        md.append("    When method ").append(method.toLowerCase()).append("\n");
        md.append("    Then match [200, 201, 204] contains responseStatus\n");
        md.append("    * assert responseTime < <maxMs>\n");
        md.append("    Examples:\n");
        md.append("      | maxMs |\n");
        md.append("      | 500   |\n");
        md.append("      | 1000  |\n");
        md.append("      | 2000  |\n");
        md.append("      | 5000  |\n\n");

        // Close feature file block
        md.append("```\n\n");
    }

    /** Emit scheme-aware Background auth block */
    private static void appendAuthBackground(StringBuilder md, OpenAPI openAPI) {
        String tokenSetup = "    * def __auth    = karate.callSingle('classpath:auth/getToken.feature')\n"
                          + "    * def accessToken = __auth.accessToken\n";
        String authLine   = "    * header Authorization = 'Bearer ' + accessToken\n";

        if (openAPI.getComponents() != null && openAPI.getComponents().getSecuritySchemes() != null
                && !openAPI.getComponents().getSecuritySchemes().isEmpty()) {
            SecurityScheme s = openAPI.getComponents().getSecuritySchemes().values().iterator().next();
            if (s != null) {
                String t = s.getType() != null ? s.getType().toString() : "";
                switch (t) {
                    case "oauth2": case "openIdConnect": break; // default Bearer
                    case "http": {
                        String hs = s.getScheme() != null ? s.getScheme().toLowerCase() : "bearer";
                        switch (hs) {
                            case "basic":
                                tokenSetup = "    # HTTP Basic auth\n";
                                authLine   = "    * def __b64 = java.util.Base64.getEncoder()"
                                           + ".encodeToString((basicUser+':'+basicPassword).getBytes('UTF-8'))\n"
                                           + "    * header Authorization = 'Basic ' + __b64\n";
                                break;
                            case "digest":
                                tokenSetup = "    # HTTP Digest — Karate auto-handles\n";
                                authLine   = "    * configure credentials = { username: basicUser, password: basicPassword }\n";
                                break;
                            default: break;
                        }
                        break;
                    }
                    case "apiKey": {
                        String in  = s.getIn()   != null ? s.getIn().toString()   : "header";
                        String key = s.getName() != null ? s.getName()             : "X-API-Key";
                        tokenSetup = "    # API Key from karate-config.js\n";
                        switch (in) {
                            case "query":  authLine = "    * param  " + key + " = apiKey\n"; break;
                            case "cookie": authLine = "    * cookie " + key + " = apiKey\n"; break;
                            default:       authLine = "    * header " + key + " = apiKey\n"; break;
                        }
                        break;
                    }
                    default: break;
                }
            }
        }
        md.append("    # ── Auth (auto-detected from securitySchemes) ──────────────────────\n");
        md.append(tokenSetup);
        md.append(authLine);
    }

    private static void appendKarateStep(StringBuilder md, String method, String pathExpr,
                                          Operation op, Map<String, Schema> schemaMap,
                                          String opId, String expectedStatus, boolean negative,
                                          OpenAPI openAPI) {
        md.append("    Given path ").append(pathExpr).append("\n");

        // Header params
        if (op.getParameters() != null) {
            op.getParameters().stream()
                    .filter(p -> "header".equals(p.getIn()))
                    .forEach(p -> md.append("    And header ").append(p.getName())
                            .append(" = __gatlingSessionValue('").append(p.getName()).append("')\n"));
        }
        // Cookie params
        if (op.getParameters() != null) {
            op.getParameters().stream()
                    .filter(p -> "cookie".equals(p.getIn()))
                    .forEach(p -> md.append("    And cookie ").append(p.getName())
                            .append(" = __gatlingSessionValue('").append(p.getName()).append("')\n"));
        }
        // Query params
        if (op.getParameters() != null) {
            op.getParameters().stream()
                    .filter(p -> "query".equals(p.getIn()))
                    .forEach(p -> md.append("    And param ").append(p.getName())
                            .append(" = __gatlingSessionValue('").append(p.getName()).append("')\n"));
        }

        // Request body
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            boolean isMultipart = op.getRequestBody().getContent().keySet().stream()
                    .anyMatch(k -> k.contains("multipart") || k.contains("octet-stream"));
            if (negative) {
                md.append("    # Negative: send intentionally invalid body\n");
                md.append("    And request {}\n");
            } else if (isMultipart) {
                md.append("    # Multipart — override Content-Type\n");
                md.append("    And multipart file file = { read: 'classpath:data/test-upload.csv', filename: 'test.csv', contentType: 'text/csv' }\n");
            } else {
                md.append("    And request read('classpath:data/").append(opId).append("_valid.json')\n");
                // Inline feeder variant as comment
                op.getRequestBody().getContent().entrySet().stream().findFirst().ifPresent(e -> {
                    if (e.getValue().getSchema() != null) {
                        String inline = buildInlineRequest(e.getValue().getSchema(), schemaMap);
                        if (!"{}".equals(inline))
                            md.append("    # OR feeder-inline: And request ").append(inline).append("\n");
                    }
                });
            }
        }

        md.append("    When method ").append(method.toLowerCase()).append("\n");

        // Binary response detection — set charset null and binary matcher
        boolean isBinaryResp = op.getResponses() != null && op.getResponses().values().stream().anyMatch(r -> {
            ApiResponse ar = resolveApiResponse(openAPI, r);
            return ar != null && ar.getContent() != null && ar.getContent().keySet().stream()
                    .anyMatch(mt -> mt.contains("octet-stream") || mt.startsWith("image/") || mt.equals("application/pdf"));
        });

        if ("2xx".equals(expectedStatus)) {
            String status = "200";
            if (op.getResponses() != null) {
                status = op.getResponses().keySet().stream()
                        .filter(c -> c.startsWith("2")).min(Comparator.naturalOrder()).orElse("200");
            }
            md.append("    Then status ").append(status).append("\n");
            if (isBinaryResp) {
                md.append("    And configure charset = null\n");
                md.append("    And match response == '#notnull'\n");
                md.append("    # * match responseHeaders['Content-Disposition'][0] contains 'attachment'\n");
            } else {
                md.append("    And match response == '#notnull'\n");
                appendDetailedResponseMatchers(md, openAPI, op, schemaMap);
            }
        } else {
            md.append("    Then match [400, 401, 403, 404, 409, 415, 422] contains responseStatus\n");
            md.append("    And match response contains { message: '#string' }\n");
        }
    }

    /** Delegate to binary-aware response matcher — kept for compatibility */
    private static void appendDetailedResponseMatchers(StringBuilder md, OpenAPI openAPI,
                                                        Operation op, Map<String, Schema> schemaMap) {
        appendDetailedResponseMatchersBinaryAware(md, op, schemaMap, openAPI);
    }

    /** Convert a Schema to a Karate fuzzy matcher string — OAS 3.0 and 3.1 aware */
    private static String schemaToMatcher(Schema<?> s, boolean required) {
        if (s == null) return required ? "'#notnull'" : "'#ignore'";

        // OAS 3.1: nullable via type: [string, null] array
        boolean nullable = Boolean.TRUE.equals(s.getNullable()) || isOas31Nullable(s);
        String opt = !required ? "?" : "";

        if (s.getEnum() != null && !s.getEnum().isEmpty()) {
            List<?> en = s.getEnum();
            if (en.size() == 1) {
                Object v = en.get(0);
                return (v instanceof String) ? "'" + v + "'" : String.valueOf(v);
            }
            // Build precise JS membership check for Karate fuzzy matcher
            StringBuilder enumExpr = new StringBuilder("'#? ");
            for (int i = 0; i < en.size(); i++) {
                if (i > 0) enumExpr.append(" || ");
                Object v = en.get(i);
                if (v instanceof String) enumExpr.append("_ == \"").append(v).append("\"");
                else enumExpr.append("_ == ").append(v);
            }
            enumExpr.append("'");
            return enumExpr.toString();
        }
        // OAS 3.1 const keyword — swagger-parser may expose as getConst() or getExtensions
        if (s.getExtensions() != null && s.getExtensions().containsKey("const")) {
            Object cv = s.getExtensions().get("const");
            return (cv instanceof String) ? "'" + cv + "'" : String.valueOf(cv);
        }

        // additionalProperties: Schema (typed map) — match each value
        if (s.getAdditionalProperties() instanceof Schema) {
            return "'#object'"; // field-by-field: use match each response.* == <valueSchema matcher>
        }

        String t = resolveEffectiveType(s);
        switch (t) {
            case "integer": {
                String fmt = s.getFormat() != null ? s.getFormat() : "";
                if ("int32".equals(fmt)) return nullable ? "'#? _ == null || (typeof _ == \"number\" && _ >= -2147483648 && _ <= 2147483647)'" : "'#number'";
                if ("int64".equals(fmt)) return "'#number'"; // int64 exceeds JS precision — just verify number
                return nullable ? "'#number?'" : "'#number'" + opt;
            }
            case "number": {
                String fmt = s.getFormat() != null ? s.getFormat() : "";
                if ("float".equals(fmt) || "double".equals(fmt)) return nullable ? "'#number?'" : "'#number'" + opt;
                return nullable ? "'#number?'" : "'#number'" + opt;
            }
            case "boolean": return nullable ? "'#boolean?'" : "'#boolean'" + opt;
            case "array": {
                if (s.getItems() != null) {
                    String itemMatcher = schemaToMatcher(s.getItems(), true);
                    // strip surrounding quotes for inline usage
                    String inner = itemMatcher.startsWith("'") && itemMatcher.endsWith("'")
                            ? itemMatcher.substring(1, itemMatcher.length() - 1) : itemMatcher;
                    return "'#[] " + inner + "'";
                }
                return "'#[] #notnull'";
            }
            case "null":    return "null";
            case "object": {
                // check if/then — use then-branch matcher if present
                if (s.getIf() != null && s.getThen() != null) return "'#object'";
                return "'#object'";
            }
            case "string": {
                String fmt = s.getFormat() != null ? s.getFormat() : "";
                switch (fmt) {
                    case "date":      return nullable ? "'#string?'" : "'#? /^\\\\d{4}-\\\\d{2}-\\\\d{2}$/.test(_)'";
                    case "date-time": return nullable ? "'#string?'" : "'#? /^\\\\d{4}-\\\\d{2}-\\\\d{2}T/.test(_)'";
                    case "time":      return "'#? /^\\\\d{2}:\\\\d{2}(:\\\\d{2})?/.test(_)'";
                    case "duration":  return "'#? _.startsWith(\"P\")'";
                    case "uuid":      return "'#? /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(_)'";
                    case "email":     return "'#? _.contains(\"@\") && _.contains(\".\")'";
                    case "uri":
                    case "url":       return "'#? _.startsWith(\"http\")'";
                    case "byte":      return "'#? /^[A-Za-z0-9+/]+=*$/.test(_)'";
                    case "binary":    return "'#notnull'";
                    case "password":  return nullable ? "'#string?'" : "'#string'";
                    case "ipv4":      return "'#? /^(\\\\d{1,3}\\\\.){3}\\\\d{1,3}$/.test(_)'";
                    case "ipv6":      return "'#string'";
                    case "hostname":  return "'#? /^[a-zA-Z0-9.-]+$/.test(_)'";
                    default:
                        if (s.getPattern() != null)
                            return "'#? /" + s.getPattern().replace("/", "\\/") + "/.test(_)'";
                        if (s.getMinLength() != null && s.getMaxLength() != null)
                            return "'#? _.length >= " + s.getMinLength() + " && _.length <= " + s.getMaxLength() + "'";
                        if (s.getMinLength() != null && s.getMinLength() > 0)
                            return "'#? _.length >= " + s.getMinLength() + "'";
                        if (s.getMaxLength() != null)
                            return "'#? _.length <= " + s.getMaxLength() + "'";
                        return nullable ? "'#string?'" : "'#string'" + opt;
                }
            }
            default: return required ? "'#notnull'" : "'#ignore'";
        }
    }

    /**
     * Detect OAS 3.1 nullable expressed as type: ["string","null"] or type: ["integer","null"] etc.
     * Also handles legacy x-nullable extension (some Swagger 2.0 -> OAS3 converters use this).
     */
    private static boolean isOas31Nullable(Schema<?> s) {
        if (s == null) return false;
        // x-nullable vendor extension (Swagger 2.0 → OAS3 conversions)
        if (s.getExtensions() != null) {
            Object xn = s.getExtensions().get("x-nullable");
            if (Boolean.TRUE.equals(xn)) return true;
        }
        // swagger-parser v3 maps the JSON array type to getTypes() in OAS 3.1
        try {
            java.lang.reflect.Method getTypes = s.getClass().getMethod("getTypes");
            Object types = getTypes.invoke(s);
            if (types instanceof java.util.Set) {
                return ((java.util.Set<?>) types).contains("null");
            }
        } catch (Exception ignored) { /* OAS 3.0 — no getTypes() */ }
        return false;
    }

    /** Resolve the effective type for a schema, handling OAS 3.1 type arrays */
    private static String resolveEffectiveType(Schema<?> s) {
        if (s == null) return "object";
        if (s.getType() != null && !s.getType().equals("null")) return s.getType();
        // OAS 3.1 type array — return non-null type
        try {
            java.lang.reflect.Method getTypes = s.getClass().getMethod("getTypes");
            Object types = getTypes.invoke(s);
            if (types instanceof java.util.Set) {
                java.util.Set<?> typeSet = (java.util.Set<?>) types;
                for (Object t : typeSet) {
                    if (!"null".equals(t)) return t.toString();
                }
            }
        } catch (Exception ignored) { }
        if (s.getProperties() != null) return "object";
        if (s.getItems() != null) return "array";
        return "object";
    }

    private static void appendMatchBlock(StringBuilder md, Schema<?> schema,
                                          Map<String, Schema> schemaMap) {
        Map<String, Schema<?>> props = mergeAllOfProperties(schema, schemaMap);
        List<String> req = schema.getRequired() != null ? schema.getRequired() : Collections.emptyList();
        props.forEach((k, v) -> {
            if (!Boolean.TRUE.equals(v.getWriteOnly())) {
                md.append("      ").append(k).append(": ")
                  .append(schemaToMatcher(resolveRef(v, schemaMap), req.contains(k))).append(",\n");
            }
        });
    }

    private static Map<String, Schema<?>> mergeAllOfProperties(Schema<?> schema,
                                                                 Map<String, Schema> schemaMap) {
        Map<String, Schema<?>> result = new LinkedHashMap<>();
        if (schema == null) return result;
        if (schema.getProperties() != null) schema.getProperties().forEach(result::put);
        if (schema.getAllOf() != null) {
            for (Schema<?> sub : schema.getAllOf()) {
                Schema<?> res = resolveRef(sub, schemaMap);
                if (res != null) {
                    if (res.getProperties() != null) res.getProperties().forEach(result::putIfAbsent);
                    // Recurse into nested allOf
                    if (res.getAllOf() != null) {
                        mergeAllOfProperties(res, schemaMap).forEach(result::putIfAbsent);
                    }
                }
            }
        }
        // Also merge oneOf/anyOf first variant properties as optional hints
        if (schema.getOneOf() != null && !schema.getOneOf().isEmpty()) {
            Schema<?> firstVariant = resolveRef(schema.getOneOf().get(0), schemaMap);
            if (firstVariant != null) mergeAllOfProperties(firstVariant, schemaMap).forEach(result::putIfAbsent);
        }
        if (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()) {
            Schema<?> firstVariant = resolveRef(schema.getAnyOf().get(0), schemaMap);
            if (firstVariant != null) mergeAllOfProperties(firstVariant, schemaMap).forEach(result::putIfAbsent);
        }
        return result;
    }

    // =========================================================================
    // SECTION 5 — GATLING SIMULATION SCALA
    // =========================================================================
    private static void appendGatlingSimulationSection(StringBuilder md, OpenAPI openAPI,
                                                        @SuppressWarnings("unused") Map<String, Schema> schemaMap,
                                                        String path, String method, Operation op) {
        String opId    = safeOpId(op, method, path);
        String simName = capitalize(opId) + "Simulation";
        String featCP  = "perf/features/" + opId + ".feature";
        String csvFile = opId + "_data.csv";
        String baseUrl = resolveBaseUrl(openAPI);

        md.append("## ⚡ Gatling Simulation (Scala)\n\n");
        md.append("> File: `src/test/scala/perf/").append(simName).append(".scala`\n\n");
        md.append("```scala\n");
        md.append("package perf\n\n");
        md.append("import com.intuit.karate.gatling.PreDef._\n");
        md.append("import io.gatling.core.Predef._\n");
        md.append("import io.gatling.http.Predef._\n");
        md.append("import scala.concurrent.duration._\n\n");

        md.append("class ").append(simName).append(" extends Simulation {\n\n");

        // System property helpers
        md.append("  // ── System-property overrides ────────────────────────────────────────\n");
        md.append("  private def prop(key: String, default: String): String =\n");
        md.append("    Option(System.getProperty(key)).getOrElse(default)\n\n");
        md.append("  val profile      = prop(\"perf.profile\", \"smoke\")\n");
        md.append("  val targetRps    = prop(\"perf.targetRps\", \"50\").toDouble\n");
        md.append("  val rampSeconds  = prop(\"perf.rampSeconds\", \"60\").toInt\n");
        md.append("  val steadySecs   = prop(\"perf.steadySecs\",  \"300\").toInt\n");
        md.append("  val maxUsers     = prop(\"perf.maxUsers\",    \"200\").toInt\n\n");

        // HTTP Protocol
        md.append("  // ── HTTP Protocol ────────────────────────────────────────────────────\n");
        md.append("  val httpProtocol = http\n");
        md.append("    .baseUrl(\"").append(baseUrl).append("\")\n");
        md.append("    .acceptHeader(\"application/json\")\n");
        md.append("    .contentTypeHeader(\"application/json\")\n");
        md.append("    .acceptEncodingHeader(\"gzip, deflate, br\")\n");
        md.append("    .userAgentHeader(\"KarateGatlingPerfTest/1.0\")\n");
        md.append("    .header(\"X-Correlation-ID\", _ => java.util.UUID.randomUUID().toString)\n");
        md.append("    .disableFollowRedirect\n");
        md.append("    .disableCaching\n\n");

        // Karate Protocol
        md.append("  // ── Karate Protocol ──────────────────────────────────────────────────\n");
        md.append("  val karateProtocol = karateProtocol(\n");
        md.append("    \"").append(path).append("\" -> {\n");
        md.append("      method(\"").append(method.toLowerCase()).append("\")\n");
        md.append("    }\n");
        md.append("  )\n\n");

        // Feeders
        md.append("  // ── Feeders ───────────────────────────────────────────────────────────\n");
        md.append("  val circularFeeder = csv(\"data/").append(csvFile).append("\").circular()\n");
        md.append("  val randomFeeder   = csv(\"data/").append(csvFile).append("\").random()\n\n");

        // Scenario builders — one per tag, each with its own builder
        md.append("  // ── Scenario Builders ────────────────────────────────────────────────\n");
        String[][] scenDefs = {
            {"smokeScn",          "SMOKE",          "@smoke"},
            {"loadScn",           "LOAD",           "@load"},
            {"stressScn",         "STRESS",         "@load"},
            {"spikeScn",          "SPIKE",          "@load"},
            {"soakScn",           "SOAK",           "@soak"},
            {"scalabilityScn",    "SCALABILITY",    "@load"},
            {"throughputScn",     "THROUGHPUT",     "@throughput"},
            {"concurrencyScn",    "CONCURRENCY",    "@concurrency"},
            {"breakpointScn",     "BREAKPOINT",     "@load"},
            {"journeyScn",        "JOURNEY",        "@journey"},
            {"headersScn",        "HEADERS",        "@headers"},
            {"tokenRefreshScn",   "TOKEN-REFRESH",  "@token-refresh"},
            {"connegScn",         "CONNEG",         "@content-negotiation"},
            {"corsScn",           "CORS",           "@cors"},
            {"slaScn",            "SLA",            "@sla"},
            {"contentLenScn",     "CONTENT-LENGTH", "@content-length"},
        };
        for (String[] sd : scenDefs) {
            md.append("  val ").append(sd[0]).append(" = scenario(\"[").append(sd[1]).append("] ").append(featCP).append("\")\n");
            md.append("    .feed(circularFeeder)\n");
            md.append("    .exec(karateFeature(\"classpath:").append(featCP)
                    .append("\", \"").append(sd[2]).append("\"))\n\n");
        }
        // Method-specific scenario builders
        if ("GET".equalsIgnoreCase(method)) {
            md.append("  val etagScn       = scenario(\"[ETAG] ").append(featCP).append("\")\n");
            md.append("    .feed(circularFeeder)\n");
            md.append("    .exec(karateFeature(\"classpath:").append(featCP).append("\", \"@etag\"))\n\n");
            md.append("  val rangeScn      = scenario(\"[RANGE] ").append(featCP).append("\")\n");
            md.append("    .feed(circularFeeder)\n");
            md.append("    .exec(karateFeature(\"classpath:").append(featCP).append("\", \"@range\"))\n\n");
            md.append("  val paginationScn = scenario(\"[PAGINATION] ").append(featCP).append("\")\n");
            md.append("    .feed(csv(\"data/pagination.csv\").circular())\n");
            md.append("    .exec(karateFeature(\"classpath:").append(featCP).append("\", \"@pagination\"))\n\n");
            md.append("  val condDateScn   = scenario(\"[CONDITIONAL-DATE] ").append(featCP).append("\")\n");
            md.append("    .feed(circularFeeder)\n");
            md.append("    .exec(karateFeature(\"classpath:").append(featCP).append("\", \"@conditional-date\"))\n\n");
            md.append("  val emptyCollScn  = scenario(\"[EMPTY-COLLECTION] ").append(featCP).append("\")\n");
            md.append("    .feed(circularFeeder)\n");
            md.append("    .exec(karateFeature(\"classpath:").append(featCP).append("\", \"@empty-collection\"))\n\n");
        }
        if ("POST".equalsIgnoreCase(method)) {
            md.append("  val idempScn      = scenario(\"[IDEMPOTENCY] ").append(featCP).append("\")\n");
            md.append("    .feed(circularFeeder)\n");
            md.append("    .exec(karateFeature(\"classpath:").append(featCP).append("\", \"@idempotency\"))\n\n");
            md.append("  val uploadScn     = scenario(\"[UPLOAD] ").append(featCP).append("\")\n");
            md.append("    .feed(circularFeeder)\n");
            md.append("    .exec(karateFeature(\"classpath:").append(featCP).append("\", \"@upload\"))\n\n");
        }
        if ("PUT".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method)) {
            md.append("  val patchScn      = scenario(\"[JSON-PATCH] ").append(featCP).append("\")\n");
            md.append("    .feed(circularFeeder)\n");
            md.append("    .exec(karateFeature(\"classpath:").append(featCP).append("\", \"@json-patch\"))\n\n");
            md.append("  val patchNullScn  = scenario(\"[PATCH-NULL] ").append(featCP).append("\")\n");
            md.append("    .feed(circularFeeder)\n");
            md.append("    .exec(karateFeature(\"classpath:").append(featCP).append("\", \"@patch-null\"))\n\n");
        }
        if ("DELETE".equalsIgnoreCase(method)) {
            md.append("  val goneScn       = scenario(\"[410-GONE] ").append(featCP).append("\")\n");
            md.append("    .feed(circularFeeder)\n");
            md.append("    .exec(karateFeature(\"classpath:").append(featCP).append("\", \"@gone\"))\n\n");
        }
        if (!POSITIVE_ONLY) {
            String[][] negDefs = {
                {"negativeScn",         "NEGATIVE",        "@negative"},
                {"authFailureScn",      "AUTH-FAIL",       "@auth-failure"},
                {"boundaryScn",         "BOUNDARY",        "@boundary"},
                {"rateLimitScn",        "RATE-LIMIT",      "@rate-limit"},
                {"methodNotAllowedScn", "405",             "@method-not-allowed"},
                {"optimisticLockScn",   "412",             "@optimistic-lock"},
                {"wwwAuthScn",          "WWW-AUTH",        "@www-authenticate"},
                {"i18nScn",             "i18n",            "@i18n"},
                {"emptyBodyScn",        "EMPTY-BODY",      "@empty-body"},
                {"retryAfterScn",       "RETRY-AFTER",     "@retry-after"},
            };
            for (String[] sd : negDefs) {
                md.append("  val ").append(sd[0]).append(" = scenario(\"[").append(sd[1]).append("] ").append(featCP).append("\")\n");
                md.append("    .feed(randomFeeder)\n");
                md.append("    .exec(karateFeature(\"classpath:").append(featCP)
                        .append("\", \"").append(sd[2]).append("\"))\n\n");
            }
        }

        // Injection profiles
        md.append("  // ── Injection Profiles ───────────────────────────────────────────────\n\n");
        md.append("  val maxDurationMin = prop(\"perf.maxDurationMin\", \"").append(GATLING_MAX_DURATION_MIN).append("\").toInt\n\n");
        md.append("  val smokeSetup       = smokeScn.inject(atOnceUsers(1))\n\n");
        md.append("  val loadSetup        = loadScn.inject(\n");
        md.append("    rampUsers(10).during(30.seconds),\n");
        md.append("    constantUsersPerSec(targetRps).during(steadySecs.seconds),\n");
        md.append("    rampUsersPerSec(targetRps).to(0).during(30.seconds)\n");
        md.append("  )\n\n");
        md.append("  val stressSetup      = stressScn.inject(rampUsers(maxUsers).during(rampSeconds.seconds))\n\n");
        md.append("  val spikeSetup       = spikeScn.inject(\n");
        md.append("    atOnceUsers(maxUsers),\n");
        md.append("    nothingFor(2.minutes),\n");
        md.append("    rampUsers(20).during(30.seconds)\n");
        md.append("  )\n\n");
        md.append("  val soakSetup        = soakScn.inject(constantUsersPerSec(20).during(30.minutes))\n\n");
        md.append("  val scalabilitySetup = scalabilityScn.inject(\n");
        md.append("    incrementUsersPerSec(10).times(5).eachLevelLasting(2.minutes)\n");
        md.append("      .separatedByRampsLasting(30.seconds).startingFrom(10)\n");
        md.append("  )\n\n");
        md.append("  // Throughput: fixed RPS via throttle\n");
        md.append("  val throughputSetup  = throughputScn.inject(constantUsersPerSec(targetRps).during(5.minutes))\n\n");
        md.append("  val concurrencySetup = concurrencyScn.inject(atOnceUsers(50))\n\n");
        md.append("  val breakpointSetup  = breakpointScn.inject(rampUsersPerSec(1).to(500).during(30.minutes))\n\n");
        md.append("  val recoverySetup    = loadScn.inject(\n");
        md.append("    rampUsers(50).during(1.minute),\n");
        md.append("    constantUsersPerSec(50).during(3.minutes),\n");
        md.append("    nothingFor(1.minute),\n");
        md.append("    rampUsers(50).during(1.minute),\n");
        md.append("    constantUsersPerSec(50).during(3.minutes)\n");
        md.append("  )\n\n");
        md.append("  val journeySetup     = journeyScn.inject(rampUsers(20).during(1.minute))\n\n");
        md.append("  // Additional scenario setups\n");
        md.append("  val headersSetup     = headersScn.inject(atOnceUsers(5))\n");
        md.append("  val tokenRefreshSetup = tokenRefreshScn.inject(atOnceUsers(1))\n");
        md.append("  val connegSetup      = connegScn.inject(rampUsers(10).during(1.minute))\n\n");
        if (!POSITIVE_ONLY) {
            md.append("  val negativeSetup    = negativeScn.inject(rampUsers(20).during(2.minutes))\n");
            md.append("  val authFailureSetup = authFailureScn.inject(constantUsersPerSec(10).during(2.minutes))\n");
            md.append("  val boundarySetup    = boundaryScn.inject(rampUsers(10).during(1.minute))\n");
            md.append("  val rateLimitSetup   = rateLimitScn.inject(constantUsersPerSec(200).during(1.minute))\n\n");
        }

        // Throttle for throughput
        md.append("  // ── Throttle (applied on throughput profile) ─────────────────────────\n");
        md.append("  val throttleProfile = throttle(\n");
        md.append("    reachRps(targetRps.toInt).in(rampSeconds.seconds),\n");
        md.append("    holdFor(steadySecs.seconds)\n");
        md.append("  )\n\n");

        // Profile selection
        md.append("  // ── Profile Selection — `-Dperf.profile=...` ─────────────────────────\n");
        md.append("  val chosenSetup = profile match {\n");
        md.append("    case \"smoke\"        => smokeSetup\n");
        md.append("    case \"load\"         => loadSetup\n");
        md.append("    case \"stress\"       => stressSetup\n");
        md.append("    case \"spike\"        => spikeSetup\n");
        md.append("    case \"soak\"         => soakSetup\n");
        md.append("    case \"scalability\"  => scalabilitySetup\n");
        md.append("    case \"throughput\"   => throughputSetup\n");
        md.append("    case \"concurrency\"  => concurrencySetup\n");
        md.append("    case \"breakpoint\"   => breakpointSetup\n");
        md.append("    case \"recovery\"     => recoverySetup\n");
        md.append("    case \"journey\"      => journeySetup\n");
        md.append("    case \"headers\"      => headersScn.inject(atOnceUsers(5))\n");
        md.append("    case \"token-refresh\" => tokenRefreshScn.inject(atOnceUsers(1))\n");
        md.append("    case \"conneg\"       => connegScn.inject(rampUsers(10).during(1.minute))\n");
        md.append("    case \"cors\"         => corsScn.inject(atOnceUsers(5))\n");
        md.append("    case \"sla\"          => slaScn.inject(rampUsers(20).during(1.minute))\n");
        md.append("    case \"content-length\" => contentLenScn.inject(atOnceUsers(5))\n");
        if ("GET".equalsIgnoreCase(method)) {
            md.append("    case \"etag\"         => etagScn.inject(atOnceUsers(10))\n");
            md.append("    case \"range\"        => rangeScn.inject(rampUsers(20).during(1.minute))\n");
            md.append("    case \"pagination\"   => paginationScn.inject(rampUsers(30).during(2.minutes))\n");
            md.append("    case \"conditional-date\" => condDateScn.inject(atOnceUsers(10))\n");
            md.append("    case \"empty-collection\" => emptyCollScn.inject(atOnceUsers(5))\n");
        }
        if ("POST".equalsIgnoreCase(method)) {
            md.append("    case \"idempotency\"  => idempScn.inject(atOnceUsers(10))\n");
            md.append("    case \"upload\"       => uploadScn.inject(rampUsers(5).during(1.minute))\n");
        }
        if ("PUT".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method)) {
            md.append("    case \"json-patch\"   => patchScn.inject(rampUsers(10).during(1.minute))\n");
            md.append("    case \"patch-null\"   => patchNullScn.inject(rampUsers(10).during(1.minute))\n");
        }
        if ("DELETE".equalsIgnoreCase(method)) {
            md.append("    case \"gone\"         => goneScn.inject(rampUsers(10).during(1.minute))\n");
        }
        if (!POSITIVE_ONLY) {
            md.append("    case \"negative\"     => negativeSetup\n");
            md.append("    case \"auth-failure\" => authFailureSetup\n");
            md.append("    case \"boundary\"     => boundarySetup\n");
            md.append("    case \"rate-limit\"   => rateLimitSetup\n");
            md.append("    case \"405\"          => methodNotAllowedScn.inject(rampUsers(5).during(30.seconds))\n");
            md.append("    case \"412\"          => optimisticLockScn.inject(atOnceUsers(20))\n");
        }
        md.append("    case _              => smokeSetup\n");
        md.append("  }\n\n");

        // Assertions
        md.append("  // ── Assertions ───────────────────────────────────────────────────────\n");
        md.append("  val positiveAssertions = Seq(\n");
        md.append("    global.responseTime.percentile(50).lt(500),\n");
        md.append("    global.responseTime.percentile(95).lt(2000),\n");
        md.append("    global.responseTime.percentile(99).lt(5000),\n");
        md.append("    global.responseTime.max.lt(10000),\n");
        md.append("    global.responseTime.mean.lt(1000),\n");
        md.append("    global.successfulRequests.percent.gte(99.0),\n");
        md.append("    global.failedRequests.percent.lte(1.0),\n");
        md.append("    global.requestsPerSec.gte(10.0)\n");
        md.append("  )\n\n");
        if (!POSITIVE_ONLY) {
            md.append("  val negativeAssertions = Seq(\n");
            md.append("    global.responseTime.percentile(95).lt(3000),\n");
            md.append("    global.failedRequests.percent.lte(100.0)\n");
            md.append("  )\n\n");
        }
        md.append("  val assertions = ");
        if (!POSITIVE_ONLY) {
            md.append("if (Seq(\"negative\",\"auth-failure\",\"boundary\",\"rate-limit\",\"405\",\"412\",\"www-auth\",\"i18n\",\"empty-body\",\"retry-after\").contains(profile))\n");
            md.append("    negativeAssertions else positiveAssertions\n\n");
        } else {
            md.append("positiveAssertions\n\n");
        }

        // before / after hooks
        md.append("  // ── Lifecycle hooks ──────────────────────────────────────────────────\n");
        md.append("  before {\n");
        md.append("    // Pre-warm auth token before any VU starts\n");
        md.append("    com.intuit.karate.Runner.feature(\"classpath:auth/getToken.feature\").parallel(1)\n");
        md.append("    println(s\"[INFO] Simulation ").append(simName).append(" starting | profile=$profile | maxDuration=${maxDurationMin}min\")\n");
        md.append("  }\n\n");
        md.append("  after {\n");
        md.append("    println(s\"[INFO] Simulation ").append(simName).append(" completed | profile=$profile\")\n");
        md.append("    // Optional: call cleanup feature to delete test data\n");
        md.append("    // com.intuit.karate.Runner.feature(\"classpath:perf/helpers/cleanup.feature\").parallel(1)\n");
        md.append("  }\n\n");

        // setUp — single profile with maxDuration cap
        md.append("  // ── Single-profile setUp with maxDuration cap ────────────────────────\n");
        md.append("  setUp(\n");
        md.append("    if (profile == \"throughput\")\n");
        md.append("      chosenSetup.protocols(karateProtocol).throttle(throttleProfile)\n");
        md.append("    else\n");
        md.append("      chosenSetup.protocols(karateProtocol)\n");
        md.append("  ).maxDuration(maxDurationMin.minutes)\n");
        md.append("   .assertions(assertions: _*)\n\n");

        // Parallel multi-scenario setUp example
        if (GENERATE_PARALLEL_SETUP_EXAMPLE) {
            md.append("  /*\n");
            md.append("   * ── Parallel multi-scenario setUp (CI pipeline — all profiles in one run) ──\n");
            md.append("   * Uncomment to run smoke + load + negative concurrently:\n");
            md.append("   *\n");
            md.append("   * setUp(\n");
            md.append("   *   smokeScn.inject(atOnceUsers(1)).protocols(karateProtocol),\n");
            md.append("   *   loadScn.inject(rampUsers(50).during(2.minutes)).protocols(karateProtocol),\n");
            if (!POSITIVE_ONLY) {
                md.append("   *   negativeScn.inject(rampUsers(20).during(2.minutes)).protocols(karateProtocol),\n");
            }
            md.append("   *   journeyScn.inject(rampUsers(10).during(1.minute)).protocols(karateProtocol)\n");
            md.append("   * ).maxDuration(maxDurationMin.minutes)\n");
            md.append("   *  .assertions(\n");
            md.append("   *    global.responseTime.percentile(95).lt(2000),\n");
            md.append("   *    global.successfulRequests.percent.gte(99.0)\n");
            md.append("   *  )\n");
            md.append("   */\n");
        }
        md.append("}\n```\n\n");

        // Maven commands
        md.append("### Maven Run Commands\n\n");
        md.append("```bash\n");
        md.append("# Smoke — quick green-path check\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName).append(" -Dperf.profile=smoke\n\n");
        md.append("# Load — 50 users, staging\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=load -Dkarate.env=staging -Dperf.targetRps=50\n\n");
        md.append("# Stress\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=stress -Dperf.maxUsers=200\n\n");
        md.append("# Soak (30 min)\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=soak -Dkarate.env=staging\n\n");
        md.append("# Throughput (throttle 100 RPS)\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=throughput -Dperf.targetRps=100\n\n");
        md.append("# Breakpoint (ramp 1→500 users over 30 min)\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=breakpoint\n\n");
        md.append("# Recovery (ramp down to 0 then back to 50)\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=recovery\n\n");
        md.append("# Journey (chained CRUD operations)\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=journey\n\n");
        md.append("# Headers / Security headers validation\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=headers\n\n");
        md.append("# Token Refresh Mid-Test (soak re-auth)\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=token-refresh\n\n");
        md.append("# Content-Negotiation (Accept header variants)\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=conneg\n\n");
        md.append("# CORS Preflight\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=cors\n\n");
        md.append("# SLA Response Time Assertions\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=sla\n\n");
        md.append("# Content-Length Validation\n");
        md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                .append(" -Dperf.profile=content-length\n\n");
        if ("GET".equalsIgnoreCase(method)) {
            md.append("# ETag / Conditional GET\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=etag\n\n");
            md.append("# Range / 206 Partial Content\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=range\n\n");
            md.append("# Pagination load\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=pagination\n\n");
            md.append("# Conditional Date (If-Modified-Since / 304)\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=conditional-date\n\n");
            md.append("# Empty Collection\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=empty-collection\n\n");
        }
        if ("POST".equalsIgnoreCase(method)) {
            md.append("# Idempotency-Key\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=idempotency\n\n");
            md.append("# File upload\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=upload\n\n");
        }
        if ("PUT".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method)) {
            md.append("# JSON Patch (RFC 6902)\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=json-patch\n\n");
            md.append("# PATCH Null-Field Injection (RFC 7396)\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=patch-null\n\n");
        }
        if ("DELETE".equalsIgnoreCase(method)) {
            md.append("# 410 Gone — verify deleted resource\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=gone\n\n");
        }
        if (!POSITIVE_ONLY) {
            md.append("# Negative-load\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=negative\n\n");
            md.append("# Auth failure load\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=auth-failure\n\n");
            md.append("# Boundary / invalid payload\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=boundary\n\n");
            md.append("# Rate-limit trigger\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=rate-limit\n\n");
            md.append("# 405 Method Not Allowed\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=405\n\n");
            md.append("# 412 Optimistic Lock / Stale ETag\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=412\n\n");
            md.append("# WWW-Authenticate header on 401\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=www-auth\n\n");
            md.append("# Unicode / i18n edge cases\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=i18n\n\n");
            md.append("# Empty body edge cases\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=empty-body\n\n");
            md.append("# Retry-After on 429\n");
            md.append("mvn gatling:test -Dgatling.simulationClass=perf.").append(simName)
                    .append(" -Dperf.profile=retry-after\n\n");
        }
        md.append("```\n\n");
    }

    @SuppressWarnings("unused")
    private static void appendScenarioBuilder(StringBuilder md, String varName, String tag,
                                               String featureClasspath, String karateTag) {
        // kept for compatibility — inline loop in appendGatlingSimulationSection is preferred
        md.append("  val ").append(varName).append(" = scenario(\"[")
                .append(tag).append("] ").append(featureClasspath).append("\")\n");
        md.append("    .feed(circularFeeder)\n");
        md.append("    .exec(karateFeature(\"classpath:").append(featureClasspath)
                .append("\", \"").append(karateTag).append("\"))\n\n");
    }

    // =========================================================================
    // SECTION 7 — CSV FEEDER  (extended: header params + nested fields + per-field negatives)
    // =========================================================================
    private static void appendCsvFeederSection(StringBuilder md, Map<String, Schema> schemaMap,
                                                Operation op, String path, String method) {
        md.append("## 📊 CSV Data Feeder\n\n");
        String opId  = safeOpId(op, method, path);
        String fname = opId + "_data.csv";
        md.append("> File: `src/test/resources/data/").append(fname).append("`\n\n");
        md.append("> Use **circular** (`csv(\"data/").append(fname).append("\").circular()`) for load,\n");
        md.append("> **random** (`.random()`) for soak, and **shuffle** for stress.\n\n");

        List<CsvField> fields = new ArrayList<>();

        // 1. Path variables
        extractPathVars(path).forEach(pv -> fields.add(new CsvField(pv, "string", null, "uuid")));
        // Add deletedId for 410 Gone scenario (GET endpoints)
        if ("GET".equalsIgnoreCase(method))
            fields.add(new CsvField("deletedId", "string", null, "uuid"));

        // 2. All parameter locations: path, query, header, cookie
        if (op.getParameters() != null) {
            for (Parameter p : op.getParameters()) {
                Schema<?> s = p.getSchema() != null ? p.getSchema() : new Schema<>();
                fields.add(new CsvField(p.getName(), s.getType(), s.getEnum(), s.getFormat()));
            }
        }

        // 3. Request body — first level + nested object first level
        if (op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
            op.getRequestBody().getContent().entrySet().stream().findFirst().ifPresent(e -> {
                Schema<?> schema = resolveRef(e.getValue().getSchema(), schemaMap);
                if (schema == null) return;
                // merge allOf
                Map<String, Schema<?>> props = mergeAllOfProperties(schema, schemaMap);
                props.forEach((fn, fs) -> {
                    Schema<?> resolved = resolveRef(fs, schemaMap);
                    if (resolved == null) return;
                    // Skip readOnly fields
                    if (Boolean.TRUE.equals(resolved.getReadOnly())) return;
                    List<?> en = resolved.getEnum();
                    fields.add(new CsvField(fn, resolved.getType(), en, resolved.getFormat()));
                    // Flatten nested object one level
                    if ("object".equals(resolved.getType()) && resolved.getProperties() != null) {
                        resolved.getProperties().forEach((nk, nv) -> {
                            Schema<?> nr = resolveRef(nv, schemaMap);
                            if (nr != null && !Boolean.TRUE.equals(nr.getReadOnly()))
                                fields.add(new CsvField(fn + "_" + nk, nr.getType(), nr.getEnum(), nr.getFormat()));
                        });
                    }
                });
            });
        }

        if (fields.isEmpty()) {
            md.append("_No parametrisable fields detected. Add columns manually._\n\n");
            return;
        }

        // Deduplicate by name
        Map<String, CsvField> deduped = new LinkedHashMap<>();
        for (CsvField f : fields) deduped.putIfAbsent(f.name, f);
        List<CsvField> finalFields = new ArrayList<>(deduped.values());

        String header = finalFields.stream().map(f -> f.name).collect(Collectors.joining(","));
        md.append("**CSV Header:**\n\n```csv\n").append(header).append("\n```\n\n");

        md.append("**Sample Rows (5 positive");
        if (!POSITIVE_ONLY) md.append(" + 3 negative");
        md.append("):**\n\n```csv\n");
        md.append(header).append("\n");
        for (int i = 1; i <= 5; i++) {
            final int row = i;
            md.append(finalFields.stream().map(f -> sampleValue(f, row, false))
                    .collect(Collectors.joining(","))).append("\n");
        }
        if (!POSITIVE_ONLY) {
            md.append("# ── Negative / invalid rows ──────────────\n");
            md.append(finalFields.stream().map(f -> sampleValue(f, 1, true))
                    .collect(Collectors.joining(","))).append("  # all invalid\n");
            md.append(finalFields.stream().map(f -> "")
                    .collect(Collectors.joining(","))).append("  # empty row → 400\n");
            // one row with a SQL injection value in first string field
            md.append(finalFields.stream().map(f -> {
                if ("string".equals(f.type) || f.type == null) return "'; DROP TABLE x; --";
                return sampleValue(f, 1, false);
            }).collect(Collectors.joining(","))).append("  # injection row\n");
        }
        md.append("```\n\n");

        // Column definitions
        md.append("**Column Definitions:**\n\n");
        md.append("| Column | Type | Format | Allowed Values | Perf Test Notes |\n|---|---|---|---|---|\n");
        for (CsvField f : finalFields) {
            String allowed = f.enumValues != null && !f.enumValues.isEmpty()
                    ? f.enumValues.stream().map(Object::toString).collect(Collectors.joining(", ")) : "—";
            md.append("| `").append(f.name).append("` | ").append(f.type != null ? f.type : "string")
              .append(" | ").append(f.format != null ? f.format : "—")
              .append(" | ").append(allowed)
              .append(" | Replace with realistic production-like values |\n");
        }
        md.append("\n");

        // Pagination CSV hint
        md.append("**Pagination Feeder** (separate file for pagination scenario):\n\n```csv\npage,pageSize\n");
        for (int i = 1; i <= 10; i++) md.append(i).append(",20\n");
        md.append("```\n\n");

        // Gatling feeder Scala snippet
        md.append("**Gatling Feeder Scala Snippet:**\n\n```scala\n");
        md.append("val circularFeeder  = csv(\"data/").append(fname).append("\").circular()\n");
        md.append("val randomFeeder    = csv(\"data/").append(fname).append("\").random()\n");
        md.append("val paginationFeeder = csv(\"data/pagination.csv\").circular()\n\n");
        md.append("// Custom in-memory feeder (no CSV file needed):\n");
        md.append("val dynamicFeeder = Iterator.continually(Map(\n");
        md.append("  \"id\"        -> java.util.UUID.randomUUID().toString,\n");
        md.append("  \"timestamp\" -> java.time.Instant.now().toString\n");
        md.append("))\n");
        md.append("```\n\n");

        // Karate access
        md.append("**Karate Feeder Variable Access:**\n\n```gherkin\n");
        md.append("# Gatling injects CSV columns as Karate variables:\n");
        for (CsvField f : finalFields)
            md.append("* def ").append(f.name).append(" = __gatlingSessionValue('").append(f.name).append("')\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // SECTION 8 — karate-config.js  (all auth fields)
    // =========================================================================
    private static void appendKarateConfigJsSection(StringBuilder md, OpenAPI openAPI) {
        String baseUrl = resolveBaseUrl(openAPI);
        md.append("## ⚙ `karate-config.js` — Environment Configuration\n\n");
        md.append("> File: `src/test/resources/karate-config.js`\n\n");
        md.append("```javascript\n");
        md.append("function fn() {\n");
        md.append("  var env = karate.env || 'dev';\n");
        md.append("  karate.log('karate.env =', env);\n\n");
        md.append("  var config = {\n");
        md.append("    env:          env,\n");
        md.append("    // ── Base URLs ──────────────────────────────────────────────────────\n");
        md.append("    baseUrl:      '").append(baseUrl).append("',\n");
        md.append("    // ── OAuth2 / OIDC ──────────────────────────────────────────────────\n");
        md.append("    authUrl:      'https://auth-dev.example.com/oauth2/token',\n");
        md.append("    // OIDC discovery (for openIdConnect schemes — set to null for plain OAuth2)\n");
        md.append("    oidcDiscoveryUrl: karate.properties['oidc.discovery.url'] || null,\n");
        md.append("    clientId:     karate.properties['client.id']       || 'dev-client-id',\n");
        md.append("    clientSecret: karate.properties['client.secret']   || 'dev-secret',\n");
        md.append("    scope:        'api:read api:write',\n");
        md.append("    refreshToken: karate.properties['refresh.token']   || null,\n");
        md.append("    // authorizationCode flow — pre-obtained manually\n");
        md.append("    authorizationCode: karate.properties['auth.code']  || null,\n");
        md.append("    redirectUri:  karate.properties['redirect.uri']    || 'https://localhost/callback',\n");
        md.append("    // ── HTTP Bearer (static / pre-obtained JWT) ────────────────────────\n");
        md.append("    bearerToken:  karate.properties['bearer.token']    || null,\n");
        md.append("    // ── HTTP Basic ──────────────────────────────────────────────────────\n");
        md.append("    basicUser:    karate.properties['basic.user']      || 'testuser',\n");
        md.append("    basicPassword:karate.properties['basic.password']  || 'changeit',\n");
        md.append("    // ── API Key ─────────────────────────────────────────────────────────\n");
        md.append("    apiKey:       karate.properties['api.key']         || 'dev-api-key',\n");
        md.append("    // ── Implicit flow (⚠ deprecated) — pre-obtained token ──────────────\n");
        md.append("    implicitBearerToken: karate.properties['implicit.token'] || null,\n");
        md.append("    // ── Password grant (test envs only) ───────────────────────────────\n");
        md.append("    testUsername: karate.properties['test.username']   || 'perf-user@example.com',\n");
        md.append("    testPassword: karate.properties['test.password']   || 'P@ssword123!',\n");
        md.append("    // ── Token cache settings ───────────────────────────────────────────\n");
        md.append("    tokenTtl:     ").append(TOKEN_TTL_SECONDS).append(",\n");
        md.append("    tokenRefreshBuffer: 120,\n");
        md.append("    // ── Timeouts & retries ─────────────────────────────────────────────\n");
        md.append("    timeoutMs:    10000,\n");
        md.append("    maxRetries:   3\n");
        md.append("  };\n\n");
        md.append("  if (env === 'staging') {\n");
        md.append("    config.baseUrl       = 'https://api-staging.example.com';\n");
        md.append("    config.authUrl       = 'https://auth-staging.example.com/oauth2/token';\n");
        md.append("    config.clientId      = karate.properties['staging.client.id'];\n");
        md.append("    config.clientSecret  = karate.properties['staging.client.secret'];\n");
        md.append("  }\n\n");
        md.append("  if (env === 'perf') {\n");
        md.append("    // ── Performance / load test environment ──────────────────────────────\n");
        md.append("    config.baseUrl       = 'https://api-perf.example.com';\n");
        md.append("    config.authUrl       = 'https://auth-perf.example.com/oauth2/token';\n");
        md.append("    config.clientId      = karate.properties['perf.client.id']     || 'perf-client-id';\n");
        md.append("    config.clientSecret  = karate.properties['perf.client.secret'] || 'perf-secret';\n");
        md.append("    config.scope         = 'api:read api:write api:admin';\n");
        md.append("    config.timeoutMs     = 60000;  // higher timeout for load runs\n");
        md.append("    config.maxRetries    = 1;      // fail fast under load\n");
        md.append("    config.tokenTtl      = ").append(TOKEN_TTL_SECONDS).append(";\n");
        md.append("    config.tokenRefreshBuffer = 300; // refresh 5 min before expiry during soak\n");
        md.append("  }\n\n");
        md.append("  if (env === 'prod') {\n");
        md.append("    config.baseUrl       = 'https://api.example.com';\n");
        md.append("    config.authUrl       = 'https://auth.example.com/oauth2/token';\n");
        md.append("    config.clientId      = karate.properties['prod.client.id'];\n");
        md.append("    config.clientSecret  = karate.properties['prod.client.secret'];\n");
        md.append("    config.timeoutMs     = 30000;\n");
        md.append("  }\n\n");
        md.append("  karate.configure('connectTimeout',  config.timeoutMs);\n");
        md.append("  karate.configure('readTimeout',     config.timeoutMs * 3);\n");
        md.append("  karate.configure('ssl',             true);\n");
        md.append("  // ── Uncomment for mTLS client certificate ────────────────────────────\n");
        md.append("  // karate.configure('ssl', {\n");
        md.append("  //   keyStore: 'classpath:ssl/client.p12',\n");
        md.append("  //   keyStorePassword: 'changeit',\n");
        md.append("  //   keyStoreType: 'PKCS12',\n");
        md.append("  //   trustStore: 'classpath:ssl/truststore.jks',\n");
        md.append("  //   trustStorePassword: 'changeit'\n");
        md.append("  // });\n");
        md.append("  karate.configure('charset',         'utf-8');\n");
        md.append("  karate.configure('followRedirects', false);\n");
        md.append("  karate.configure('retry', { count: config.maxRetries, interval: 2000 });\n\n");
        md.append("  return config;\n");
        md.append("}\n```\n\n");
        md.append("> 💡 Pass credentials via Maven: `-Dclient.id=xxx -Dclient.secret=yyy`\n");
        md.append("> 💡 Or store in `~/.m2/settings.xml` under `<properties>`\n");
        md.append("> 💡 For mTLS: place `client.p12` and `truststore.jks` in `src/test/resources/ssl/`\n\n");
    }

    // =========================================================================
    // SECTION 9 — pom.xml (complete with all needed dependencies)
    // =========================================================================
    private static void appendPomSnippetSection(StringBuilder md) {
        md.append("## 📦 `pom.xml` Build Configuration\n\n");
        md.append("```xml\n");
        md.append("<!-- ── Dependencies ────────────────────────────────────────────────── -->\n");
        md.append("<dependency>\n  <groupId>com.intuit.karate</groupId>\n");
        md.append("  <artifactId>karate-gatling</artifactId>\n");
        md.append("  <version>1.4.1</version>\n  <scope>test</scope>\n</dependency>\n\n");
        md.append("<dependency>\n  <groupId>io.gatling.highcharts</groupId>\n");
        md.append("  <artifactId>gatling-charts-highcharts</artifactId>\n");
        md.append("  <version>3.11.5</version>\n  <scope>test</scope>\n</dependency>\n\n");
        md.append("<dependency>\n  <groupId>org.scala-lang</groupId>\n");
        md.append("  <artifactId>scala-library</artifactId>\n");
        md.append("  <version>2.13.12</version>\n  <scope>test</scope>\n</dependency>\n\n");
        md.append("<!-- ── Plugins ─────────────────────────────────────────────────────── -->\n");
        md.append("<plugin>\n  <groupId>net.alchim31.maven</groupId>\n");
        md.append("  <artifactId>scala-maven-plugin</artifactId>\n");
        md.append("  <version>4.9.1</version>\n");
        md.append("  <executions><execution><goals><goal>testCompile</goal></goals></execution></executions>\n");
        md.append("  <configuration><scalaVersion>2.13.12</scalaVersion></configuration>\n");
        md.append("</plugin>\n\n");
        md.append("<plugin>\n  <groupId>io.gatling</groupId>\n");
        md.append("  <artifactId>gatling-maven-plugin</artifactId>\n");
        md.append("  <version>4.9.6</version>\n");
        md.append("  <configuration>\n");
        md.append("    <simulationClass>${gatling.simulationClass}</simulationClass>\n");
        md.append("    <resultsFolder>${project.build.directory}/gatling-results</resultsFolder>\n");
        md.append("    <runDescription>Perf run ${maven.build.timestamp} env=${karate.env}</runDescription>\n");
        md.append("    <jvmArgs>\n");
        md.append("      <jvmArg>-Xmx2g</jvmArg>\n");
        md.append("      <jvmArg>-XX:+UseG1GC</jvmArg>\n");
        md.append("      <jvmArg>-Dfile.encoding=UTF-8</jvmArg>\n");
        md.append("    </jvmArgs>\n");
        md.append("  </configuration>\n</plugin>\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // SECTION 10 — gatling.conf + logback
    // =========================================================================
    private static void appendGatlingConfSection(StringBuilder md) {
        md.append("## 🔧 `gatling.conf` & `logback-test.xml`\n\n");
        md.append("> File: `src/test/resources/gatling.conf`\n\n");
        md.append("```hocon\ngatling {\n");
        md.append("  core {\n");
        md.append("    encoding = \"utf-8\"\n");
        md.append("    directory {\n");
        md.append("      simulations = \"src/test/scala\"\n");
        md.append("      resources   = \"src/test/resources\"\n");
        md.append("      results     = \"target/gatling\"\n");
        md.append("    }\n  }\n");
        md.append("  charting {\n");
        md.append("    maxPlotPerSeries = 1000\n");
        md.append("    indicators {\n");
        md.append("      lowerBound  = 800\n");
        md.append("      higherBound = 1200\n");
        md.append("      percentile1 = 50\n  percentile2 = 75\n  percentile3 = 95\n  percentile4 = 99\n");
        md.append("    }\n  }\n");
        md.append("  http {\n");
        md.append("    pooledConnectionIdleTimeout = 60000\n");
        md.append("    requestTimeout              = 60000\n");
        md.append("    enableGA = false\n");
        md.append("    // ── mTLS client certificate (uncomment if using mutualTLS scheme) ──\n");
        md.append("    // ssl {\n");
        md.append("    //   keyStore { type = \"PKCS12\", file = \"ssl/client.p12\", password = \"changeit\" }\n");
        md.append("    //   trustStore { type = \"JKS\", file = \"ssl/truststore.jks\", password = \"changeit\" }\n");
        md.append("    // }\n");
        md.append("  }\n");
        md.append("  data {\n");
        md.append("    writers = [console, file]\n");
        md.append("    file { bufferSize = 8192 }\n");
        md.append("    // ── InfluxDB / Grafana real-time reporting (uncomment to enable) ──\n");
        md.append("    // graphite {\n");
        md.append("    //   host     = \"influxdb.example.com\"\n");
        md.append("    //   port     = 2003\n");
        md.append("    //   protocol = \"tcp\"\n");
        md.append("    //   rootPathPrefix = \"gatling\"\n");
        md.append("    //   bufferSize = 8192\n");
        md.append("    // }\n");
        md.append("  }\n");
        md.append("}\n```\n\n");
        md.append("> File: `src/test/resources/logback-test.xml`\n\n");
        md.append("```xml\n<configuration>\n");
        md.append("  <appender name=\"CONSOLE\" class=\"ch.qos.logback.core.ConsoleAppender\">\n");
        md.append("    <encoder><pattern>%d{HH:mm:ss.SSS} %-5level %logger{36} - %msg%n</pattern></encoder>\n");
        md.append("  </appender>\n");
        md.append("  <root level=\"WARN\"><appender-ref ref=\"CONSOLE\"/></root>\n");
        md.append("  <logger name=\"com.intuit.karate\" level=\"INFO\"/>\n");
        md.append("  <logger name=\"io.gatling\"        level=\"WARN\"/>\n");
        md.append("</configuration>\n```\n\n");
    }

    // =========================================================================
    // SECTION 11 — FINAL CHECKLIST
    // =========================================================================
    private static void appendFinalChecklist(StringBuilder md, String path,
                                              String method, Operation op) {
        String opId = safeOpId(op, method, path);
        md.append("## ✅ Pre-Run Checklist\n\n");
        md.append("| # | Item | Done? |\n|---|---|---|\n");
        md.append("| 1 | Replace placeholder URLs in `karate-config.js` | ☐ |\n");
        md.append("| 2 | Populate `data/").append(opId).append("_data.csv` with realistic production-like values | ☐ |\n");
        md.append("| 3 | Create `data/").append(opId).append("_valid.json` — valid request body sample | ☐ |\n");
        md.append("| 4 | Create `data/").append(opId).append("_update.json` — for PUT/PATCH journey | ☐ |\n");
        md.append("| 5 | Create `data/").append(opId).append("_variant*.json` — for oneOf/anyOf variants | ☐ |\n");
        md.append("| 6 | Set credentials in `~/.m2/settings.xml` (never commit secrets to git) | ☐ |\n");
        md.append("| 7 | Run **smoke** (`-Dperf.profile=smoke`) first to verify green path before load | ☐ |\n");
        md.append("| 8 | Adjust SLA thresholds in Simulation to match your NFR document | ☐ |\n");
        md.append("| 9 | Set `tokenTtl` in `karate-config.js` to match real IdP `expires_in` value | ☐ |\n");
        md.append("| 10 | Review Gatling HTML report in `target/gatling/` after each run | ☐ |\n");
        md.append("| 11 | Add `mvn gatling:test -Dperf.profile=smoke` as CI pipeline quality gate | ☐ |\n");
        md.append("| 12 | Create `perf/helpers/pollJob.feature` for async 202 polling | ☐ |\n");
        md.append("| 13 | Create `perf/helpers/cleanup.feature` for test data teardown after run | ☐ |\n");
        md.append("| 14 | Create `perf/helpers/deleteOne.feature` for per-resource cleanup | ☐ |\n");
        md.append("| 15 | Populate `data/pagination.csv` with page/pageSize values for pagination scenario | ☐ |\n");
        md.append("| 16 | Place `data/test-upload.csv` and `data/huge-file.bin` for file upload scenarios | ☐ |\n");
        md.append("| 17 | Place mTLS client cert in `ssl/client.p12` if using mutualTLS scheme | ☐ |\n");
        md.append("| 18 | Set `deletedId` column in feeder CSV for 410 Gone scenario | ☐ |\n");
        if (!POSITIVE_ONLY) {
            md.append("| 19 | Verify negative scenarios produce only 4xx — no 5xx server errors | ☐ |\n");
            md.append("| 20 | Confirm error-injection rows do not pollute positive feeder rows in CSV | ☐ |\n");
            md.append("| 21 | Test 412 scenario: verify ETag is extracted from GET before PUT/PATCH | ☐ |\n");
            md.append("| 22 | Confirm 405 test uses an HTTP method not listed in `Allow` response header | ☐ |\n");
            md.append("| 23 | Verify rate-limit scenario triggers 429 with correct `Retry-After` header | ☐ |\n");
        }
        md.append("| 24 | Verify Idempotency-Key scenario uses unique keys per Gatling VU (not shared) | ☐ |\n");
        md.append("| 25 | Confirm Gatling `maxDuration` cap prevents runaway CI job (default: ").append(GATLING_MAX_DURATION_MIN).append(" min) | ☐ |\n");
        md.append("| 26 | Run breakpoint test only in isolated perf env — never against production | ☐ |\n");
        md.append("| 27 | Archive Gatling HTML reports + export to Grafana/InfluxDB for trending | ☐ |\n");
        md.append("\n");

        // Scenario coverage matrix
        md.append("### 📊 Scenario Coverage Matrix\n\n");
        md.append("| Tag | Scenario | HTTP Method | Positive | Negative |\n|---|---|---|---|---|\n");
        md.append("| `@smoke` | Single-user baseline | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        md.append("| `@load` | Concurrent users + CSV feeder | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        md.append("| `@throughput` | Max sustained RPS | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        md.append("| `@soak` | Long-running endurance | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        md.append("| `@concurrency` | Simultaneous requests | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        if ("GET".equalsIgnoreCase(method)) {
            md.append("| `@etag` | Conditional GET / 304 | GET | ✅ | — |\n");
            md.append("| `@range` | Range / 206 Partial | GET | ✅ | ").append(!POSITIVE_ONLY ? "✅" : "—").append(" |\n");
            md.append("| `@pagination` | Page iteration | GET | ✅ | — |\n");
            md.append("| `@gone` | 410 deleted resource | GET | — | ✅ |\n");
        }
        if ("POST".equalsIgnoreCase(method)) {
            md.append("| `@idempotency` | Duplicate key prevention | POST | ✅ | — |\n");
            md.append("| `@upload` | Multipart file upload | POST | ✅ | ").append(!POSITIVE_ONLY ? "✅" : "—").append(" |\n");
        }
        if ("PATCH".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)) {
            md.append("| `@optimistic-lock` | ETag / 412 concurrency | ").append(method.toUpperCase()).append(" | — | ✅ |\n");
            md.append("| `@json-patch` | RFC 6902 JSON Patch | PATCH | ✅ | ").append(!POSITIVE_ONLY ? "✅" : "—").append(" |\n");
            md.append("| `@merge-patch` | RFC 7396 Merge Patch | PATCH | ✅ | — |\n");
        }
        if ("DELETE".equalsIgnoreCase(method)) {
            md.append("| `@gone` | 410 deleted resource verification | DELETE | — | ✅ |\n");
        }
        if (!POSITIVE_ONLY) {
            md.append("| `@negative` | Invalid payload injection | ").append(method.toUpperCase()).append(" | — | ✅ |\n");
            md.append("| `@auth-failure` | Invalid token / 401 | ").append(method.toUpperCase()).append(" | — | ✅ |\n");
            md.append("| `@boundary` | Schema constraint violations | ").append(method.toUpperCase()).append(" | — | ✅ |\n");
            md.append("| `@rate-limit` | 429 trigger | ").append(method.toUpperCase()).append(" | — | ✅ |\n");
            md.append("| `@method-not-allowed` | 405 wrong method | ").append(method.toUpperCase()).append(" | — | ✅ |\n");
        }
        md.append("| `@token-refresh` | Mid-test re-auth | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        md.append("| `@journey` | CRUD lifecycle chain | POST+GET+PUT+DELETE | ✅ | — |\n");
        md.append("| `@async` | 202 poll until complete | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        md.append("| `@headers` | Security response headers | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        md.append("| `@content-negotiation` | Accept header variants | ").append(method.toUpperCase()).append(" | ✅ | ✅ |\n");
        md.append("| `@variant` | oneOf/anyOf schema variants | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        md.append("| `@cors` | CORS preflight validation | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        md.append("| `@sla` | Response time SLA assertion | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        md.append("| `@content-length` | Content-Length validation | ").append(method.toUpperCase()).append(" | ✅ | — |\n");
        if ("GET".equalsIgnoreCase(method)) {
            md.append("| `@conditional-date` | If-Modified-Since / 304 | GET | ✅ | — |\n");
            md.append("| `@empty-collection` | Empty result set | GET | ✅ | — |\n");
        }
        if ("PATCH".equalsIgnoreCase(method)) {
            md.append("| `@patch-null` | Null-field injection (RFC 7396) | PATCH | ✅ | ✅ |\n");
        }
        if (!POSITIVE_ONLY) {
            md.append("| `@www-authenticate` | WWW-Authenticate on 401 | ").append(method.toUpperCase()).append(" | — | ✅ |\n");
            md.append("| `@i18n` | Unicode edge-case payloads | ").append(method.toUpperCase()).append(" | — | ✅ |\n");
            md.append("| `@empty-body` | Empty/null request body | ").append(method.toUpperCase()).append(" | — | ✅ |\n");
            md.append("| `@retry-after` | Retry-After on 429 | ").append(method.toUpperCase()).append(" | — | ✅ |\n");
        }
        md.append("\n");

        md.append("### 📁 Required Directory Structure\n\n```\n");
        md.append("src/test/\n");
        md.append("├── resources/\n");
        md.append("│   ├── karate-config.js\n");
        md.append("│   ├── gatling.conf\n");
        md.append("│   ├── logback-test.xml\n");
        md.append("│   ├── auth/\n");
        md.append("│   │   ├── getToken.feature          ← TTL cache manager (callSingle)\n");
        md.append("│   │   ├── fetchToken.feature        ← actual token POST\n");
        md.append("│   │   ├── refreshToken.feature      ← refresh_token grant\n");
        md.append("│   │   └── discoverOidc.feature      ← OIDC discovery (if openIdConnect)\n");
        md.append("│   ├── data/\n");
        md.append("│   │   ├── ").append(opId).append("_data.csv         ← main feeder\n");
        md.append("│   │   ├── ").append(opId).append("_valid.json       ← positive request body\n");
        md.append("│   │   ├── ").append(opId).append("_update.json      ← PUT/PATCH update body\n");
        md.append("│   │   ├── ").append(opId).append("_variant1.json    ← oneOf/anyOf variant 1\n");
        md.append("│   │   ├── ").append(opId).append("_variant2.json    ← oneOf/anyOf variant 2\n");
        md.append("│   │   ├── pagination.csv             ← page/pageSize feeder\n");
        md.append("│   │   ├── test-upload.csv            ← small file for upload tests\n");
        md.append("│   │   └── huge-file.bin              ← oversized file for negative upload\n");
        md.append("│   ├── ssl/\n");
        md.append("│   │   └── client.p12                 ← mTLS client certificate (if needed)\n");
        md.append("│   └── perf/\n");
        md.append("│       ├── features/\n");
        md.append("│       │   └── ").append(opId).append(".feature\n");
        md.append("│       └── helpers/\n");
        md.append("│           ├── pollJob.feature\n");
        md.append("│           ├── cleanup.feature\n");
        md.append("│           └── deleteOne.feature\n");
        md.append("└── scala/\n");
        md.append("    └── perf/\n");
        md.append("        └── ").append(capitalize(opId)).append("Simulation.scala\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // HELPERS
    // =========================================================================

    /** Collect parameters from operation + path-item, resolving $refs. */
    private static List<Parameter> collectParameters(OpenAPI openAPI, Operation op, PathItem pathItem) {
        Map<String, Parameter> seen = new LinkedHashMap<>();
        List<Parameter> all = new ArrayList<>();
        if (pathItem.getParameters() != null) all.addAll(pathItem.getParameters());
        if (op.getParameters() != null) all.addAll(op.getParameters());
        List<Parameter> result = new ArrayList<>();
        for (Parameter p : all) {
            Parameter resolved = p;
            if (p.get$ref() != null && openAPI.getComponents() != null
                    && openAPI.getComponents().getParameters() != null) {
                String name = p.get$ref().substring(p.get$ref().lastIndexOf('/') + 1);
                resolved = openAPI.getComponents().getParameters().getOrDefault(name, p);
            }
            if (!seen.containsKey(resolved.getName())) {
                seen.put(resolved.getName(), resolved);
                result.add(resolved);
            }
        }
        return result;
    }

    private static ApiResponse resolveApiResponse(OpenAPI openAPI, ApiResponse resp) {
        if (resp == null) return null;
        if (resp.get$ref() == null) return resp;
        String name = resp.get$ref().substring(resp.get$ref().lastIndexOf('/') + 1);
        if (openAPI.getComponents() != null && openAPI.getComponents().getResponses() != null)
            return openAPI.getComponents().getResponses().getOrDefault(name, resp);
        return resp;
    }

    private static Schema<?> resolveRef(Schema<?> s, Map<String, Schema> schemaMap) {
        if (s == null) return null;
        if (s.get$ref() == null) return s;
        String name = s.get$ref().substring(s.get$ref().lastIndexOf('/') + 1);
        return schemaMap.getOrDefault(name, s);
    }

    private static String resolveBaseUrl(OpenAPI openAPI) {
        if (openAPI.getServers() != null && !openAPI.getServers().isEmpty()) {
            Server s = openAPI.getServers().get(0);
            return s.getUrl() != null ? s.getUrl() : "https://api.example.com";
        }
        return "https://api.example.com";
    }

    private static String safeOpId(Operation op, String method, String path) {
        if (op.getOperationId() != null && !op.getOperationId().isEmpty())
            return op.getOperationId().replaceAll("[^a-zA-Z0-9_]", "_");
        return (method.toLowerCase() + "_" + path)
                .replaceAll("[/{}.\\-]", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static List<String> extractPathVars(String path) {
        List<String> vars = new ArrayList<>();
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

    private static String csvFeederRef(String name) {
        // In Karate+Gatling, session attributes injected by the feeder are accessible as variables
        return "__gatlingSessionValue('" + name + "')";
    }

    private static String buildCsvFeederHeader(Map<String, Schema> schemaMap, Operation op) {
        if (op.getRequestBody() == null || op.getRequestBody().getContent() == null) return "—";
        return op.getRequestBody().getContent().entrySet().stream().findFirst()
                .map(e -> {
                    Schema<?> s = resolveRef(e.getValue().getSchema(), schemaMap);
                    if (s == null || s.getProperties() == null) return "—";
                    return String.join(", ", s.getProperties().keySet());
                }).orElse("—");
    }

    private static String buildInlineRequest(Schema<?> schema, Map<String, Schema> schemaMap) {
        Schema<?> resolved = resolveRef(schema, schemaMap);
        if (resolved == null || resolved.getProperties() == null) return "{}";
        StringBuilder sb = new StringBuilder("{ ");
        resolved.getProperties().forEach((k, v) ->
                sb.append(k).append(": ").append(csvFeederRef(k)).append(", "));
        if (sb.length() > 2) sb.setLength(sb.length() - 2);
        sb.append(" }");
        return sb.toString();
    }

    private static void savePrompt(String path, String method, String content) throws IOException {
        String safeName = (method.toLowerCase() + "_" + path)
                .replaceAll("[/{}.\\-]", "_").replaceAll("_+", "_").replaceAll("^_|_$", "");
        Path out = java.nio.file.Paths.get(OUTPUT_DIR, safeName + ".md");
        Files.createDirectories(out.getParent());
        Files.write(out, content.getBytes(StandardCharsets.UTF_8));
        System.out.println("✅ Saved: " + out);
    }

    private static void appendMutualTlsHint(StringBuilder md, String schemeName) {
        md.append("#### Mutual TLS (`").append(schemeName).append("`)\n\n");
        md.append("> **mTLS** — client must present a valid X.509 certificate during TLS handshake.\n\n");
        md.append("```gherkin\n@ignore @setup\nFeature: Mutual TLS — ").append(schemeName).append("\n\n");
        md.append("  Scenario: Configure client certificate\n");
        md.append("    # Place client cert and key in src/test/resources/ssl/\n");
        md.append("    * def sslConfig = { keyStore: 'classpath:ssl/client.p12', keyStorePassword: 'changeit', keyStoreType: 'PKCS12' }\n");
        md.append("    * configure ssl = sslConfig\n");
        md.append("    # For Gatling — set in gatling.conf:\n");
        md.append("    # gatling.http.ssl.keyStore { type = \"PKCS12\", file = \"ssl/client.p12\", password = \"changeit\" }\n");
        md.append("```\n\n");
        md.append("> 💡 In `karate-config.js`: `karate.configure('ssl', { keyStore: 'classpath:ssl/client.p12', ... });`\n\n");
    }

    // =========================================================================
    // TINY UTILS
    // =========================================================================
    private static String yn(boolean v) { return v ? "✅ Yes" : "❌ No"; }
    private static String safe(Object o) { return o == null ? "" : o.toString(); }
    private static String ind(int level) { char[] c = new char[level * 2]; Arrays.fill(c, ' '); return new String(c); }

    // =========================================================================
    // CSV FIELD HELPER
    // =========================================================================
    private static final class CsvField {
        final String name; final String type; final List<?> enumValues; final String format;
        CsvField(String n, String t, List<?> e, String f) { name=n; type=t; enumValues=e; format=f; }
    }

    private static String sampleValue(CsvField f, int row, boolean negative) {
        if (negative) return "INVALID_" + f.name.toUpperCase();
        if (f.enumValues != null && !f.enumValues.isEmpty())
            return f.enumValues.get((row - 1) % f.enumValues.size()).toString();
        String t   = f.type   != null ? f.type   : "string";
        String fmt = f.format != null ? f.format : "";
        if ("integer".equals(t) || "int32".equals(fmt) || "int64".equals(fmt)) return String.valueOf(row * 100);
        if ("number".equals(t) || "float".equals(fmt) || "double".equals(fmt)) return String.valueOf(row * 1.5);
        if ("boolean".equals(t))  return row % 2 == 0 ? "true" : "false";
        switch (fmt) {
            case "date":      return "2024-0" + (row % 9 + 1) + "-15";
            case "date-time": return "2024-0" + (row % 9 + 1) + "-15T10:30:00Z";
            case "time":      return "10:30:0" + row;
            case "duration":  return "PT" + row + "H";
            case "email":     return "user" + row + "@example.com";
            case "uuid":      return "550e8400-e29b-41d4-a716-4466554400" + String.format("%02d", row);
            case "uri":       return "https://example.com/resource/" + row;
            case "url":       return "https://api.example.com/v1/items/" + row;
            case "hostname":  return "host-" + row + ".example.com";
            case "ipv4":      return "192.168.1." + row;
            case "ipv6":      return "::ffff:192.168.1." + row;
            case "byte":      return "dGVzdA==";
            case "binary":    return "<binary>";
            case "password":  return "P@ssw0rd" + row + "!";
            case "iri":       return "https://example.com/resource/" + row;
            case "iri-reference": return "/resource/" + row;
            case "json-pointer": return "/field/nested/" + row;
            case "relative-json-pointer": return "0/field";
            default:          return "value" + row;
        }
    }

    // =========================================================================
    // TOKEN GENERATOR  (Section 6)
    // =========================================================================
    private static void appendTokenGeneratorSection(StringBuilder md, OpenAPI openAPI) {
        md.append("## 🔑 Reusable Auth Token Generator Features\n\n");
        md.append("> All auth features called via `karate.callSingle()` — cached for the entire Gatling JVM run.\n\n");

        Map<String, SecurityScheme> schemes = new LinkedHashMap<>();
        if (openAPI.getComponents() != null && openAPI.getComponents().getSecuritySchemes() != null)
            schemes.putAll(openAPI.getComponents().getSecuritySchemes());

        if (schemes.isEmpty()) {
            appendBearerTokenFeature(md);
            appendRefreshTokenFeature(md);
            appendGatlingBeforeBlock(md);
            return;
        }

        boolean hasOAuth = false;
        for (Map.Entry<String, SecurityScheme> entry : schemes.entrySet()) {
            String schemeName = entry.getKey();
            SecurityScheme scheme = entry.getValue();
            if (scheme == null) continue;
            String schemeType = scheme.getType() != null ? scheme.getType().toString() : "";
            md.append("---\n\n### 🔐 Scheme: `").append(schemeName).append("` (type: `").append(schemeType).append("`)\n\n");
            switch (schemeType) {
                case "oauth2":
                    hasOAuth = true;
                    appendOAuth2TokenFeatures(md, scheme, schemeName);
                    break;
                case "openIdConnect":
                    hasOAuth = true;
                    appendOpenIdConnectFeature(md,
                            scheme.getOpenIdConnectUrl() != null
                                    ? scheme.getOpenIdConnectUrl()
                                    : "https://auth.example.com/.well-known/openid-configuration",
                            schemeName);
                    break;
                case "http": {
                    String hs = scheme.getScheme() != null ? scheme.getScheme().toLowerCase() : "bearer";
                    switch (hs) {
                        case "bearer":  appendHttpBearerFeature(md, scheme.getBearerFormat() != null ? scheme.getBearerFormat() : "JWT", schemeName); break;
                        case "basic":   appendHttpBasicFeature(md, schemeName);  break;
                        case "digest":  appendHttpDigestFeature(md, schemeName); break;
                        default:        appendHttpBearerFeature(md, "JWT", schemeName); break;
                    }
                    break;
                }
                case "apiKey":
                    appendApiKeyFeature(md,
                            scheme.getIn()   != null ? scheme.getIn().toString()   : "header",
                            scheme.getName() != null ? scheme.getName()             : "X-API-Key",
                            schemeName);
                    break;
                case "mutualTLS":
                    appendMutualTlsHint(md, schemeName);
                    break;
                default:
                    appendHttpBearerFeature(md, "JWT", schemeName);
                    break;
            }
        }
        if (hasOAuth) appendRefreshTokenFeature(md);
        appendGatlingBeforeBlock(md);

        // Auth injection summary
        md.append("### 📋 Background Auth Injection Summary\n\n```gherkin\n  Background:\n    * url baseUrl\n");
        for (Map.Entry<String, SecurityScheme> entry : schemes.entrySet()) {
            SecurityScheme s = entry.getValue();
            if (s == null) continue;
            String t = s.getType() != null ? s.getType().toString() : "";
            switch (t) {
                case "oauth2": case "openIdConnect":
                    md.append("    * def __auth = karate.callSingle('classpath:auth/getToken.feature')\n");
                    md.append("    * header Authorization = 'Bearer ' + __auth.accessToken\n");
                    break;
                case "http":
                    String hs2 = s.getScheme() != null ? s.getScheme().toLowerCase() : "bearer";
                    switch (hs2) {
                        case "bearer":
                            md.append("    * def __auth = karate.callSingle('classpath:auth/getToken.feature')\n");
                            md.append("    * header Authorization = 'Bearer ' + __auth.accessToken\n");
                            break;
                        case "basic":
                            md.append("    * def __b64 = java.util.Base64.getEncoder().encodeToString((basicUser+':'+basicPassword).getBytes())\n");
                            md.append("    * header Authorization = 'Basic ' + __b64\n");
                            break;
                        case "digest":
                            md.append("    * configure credentials = { username: basicUser, password: basicPassword }\n");
                            break;
                        default: break;
                    }
                    break;
                case "apiKey":
                    String in2 = s.getIn()   != null ? s.getIn().toString()   : "header";
                    String kn2 = s.getName() != null ? s.getName()             : "X-API-Key";
                    switch (in2) {
                        case "query":  md.append("    * param  ").append(kn2).append(" = apiKey\n"); break;
                        case "cookie": md.append("    * cookie ").append(kn2).append(" = apiKey\n"); break;
                        default:       md.append("    * header ").append(kn2).append(" = apiKey\n"); break;
                    }
                    break;
                default:
                    md.append("    * header Authorization = authHeader\n");
                    break;
            }
        }
        md.append("```\n\n");
    }

    private static void appendOAuth2TokenFeatures(StringBuilder md, SecurityScheme scheme, String schemeName) {
        OAuthFlows flows = scheme.getFlows();
        if (flows == null) { appendBearerTokenFeature(md); return; }
        if (flows.getClientCredentials() != null) {
            String url = flows.getClientCredentials().getTokenUrl() != null
                    ? flows.getClientCredentials().getTokenUrl() : "https://auth.example.com/oauth2/token";
            String sc  = flows.getClientCredentials().getScopes() != null
                    ? String.join(" ", flows.getClientCredentials().getScopes().keySet()) : "";
            md.append("#### Flow: `clientCredentials` 💡 Best for load tests\n> Token URL: `").append(url).append("`\n\n");
            appendBearerTokenFeature(md);
            appendFetchTokenFeature(md, url, "client_credentials", sc, schemeName, false);
        }
        if (flows.getPassword() != null) {
            String url = flows.getPassword().getTokenUrl() != null
                    ? flows.getPassword().getTokenUrl() : "https://auth.example.com/oauth2/token";
            String sc  = flows.getPassword().getScopes() != null
                    ? String.join(" ", flows.getPassword().getScopes().keySet()) : "";
            md.append("#### Flow: `password` ⚠ Test envs only\n> Token URL: `").append(url).append("`\n\n");
            appendFetchTokenFeature(md, url, "password", sc, schemeName, true);
        }
        if (flows.getAuthorizationCode() != null) {
            String url = flows.getAuthorizationCode().getTokenUrl() != null
                    ? flows.getAuthorizationCode().getTokenUrl() : "https://auth.example.com/oauth2/token";
            md.append("#### Flow: `authorizationCode` ⚠ Pre-obtain code manually\n> Token URL: `").append(url).append("`\n\n");
            appendFetchTokenFeature(md, url, "authorization_code", "", schemeName, false);
        }
        if (flows.getImplicit() != null) {
            md.append("#### Flow: `implicit` ⚠ DEPRECATED\n\n```gherkin\n@ignore @setup\n");
            md.append("Feature: Static implicit Bearer token\n\n  Scenario: Return static token\n");
            md.append("    * def accessToken = implicitBearerToken\n    * match accessToken == '#notnull'\n");
            md.append("```\n\n");
        }
    }

    private static void appendBearerTokenFeature(StringBuilder md) {
        md.append("```gherkin\n@ignore @setup\nFeature: Reusable Bearer Token — TTL cache\n\n");
        md.append("  Background:\n    * def tokenRefreshBuffer = 120\n    * def tokenStore = karate.get('__tokenStore') || {}\n\n");
        md.append("  Scenario: Get or refresh token\n");
        md.append("    * def now = java.lang.System.currentTimeMillis() / 1000\n");
        md.append("    * def needsRefresh = !tokenStore.accessToken || now >= (tokenStore.expiresAt - tokenRefreshBuffer)\n");
        md.append("    * if (!needsRefresh) karate.set('accessToken', tokenStore.accessToken)\n");
        md.append("    * if (needsRefresh) karate.call('classpath:auth/fetchToken.feature')\n");
        md.append("    * def accessToken = karate.get('accessToken')\n");
        md.append("    * match accessToken == '#notnull'\n");
        md.append("    # JWT structure: header.payload.signature (3 Base64url parts)\n");
        md.append("    * match accessToken == '#regex [A-Za-z0-9_-]+\\\\.[A-Za-z0-9_-]+\\\\.[A-Za-z0-9_-]+'\n");
        md.append("    # Decode payload and assert exp claim is in the future\n");
        md.append("    * def parts   = accessToken.split('\\\\.')\n");
        md.append("    * def padded  = parts[1] + '===='.substring(0,(4-parts[1].length%4)%4)\n");
        md.append("    * def decoded = java.util.Base64.getUrlDecoder().decode(padded)\n");
        md.append("    * def payload = karate.fromString(new java.lang.String(decoded))\n");
        md.append("    * assert payload.exp > now\n");
        md.append("    * match payload.sub == '#string'\n");
        md.append("    * match payload.iss == '#string'\n```\n\n");
    }

    private static void appendFetchTokenFeature(StringBuilder md, String tokenUrl, String grantType,
                                                  String scopes, String schemeName, boolean withPassword) {
        md.append("```gherkin\n@ignore\nFeature: Fetch token — ").append(schemeName)
          .append(" (").append(grantType).append(")\n\n");
        md.append("  Scenario: POST token endpoint\n");
        md.append("    Given url '").append(tokenUrl).append("'\n");
        md.append("    And header Content-Type = 'application/x-www-form-urlencoded'\n");
        md.append("    And form field grant_type    = '").append(grantType).append("'\n");
        md.append("    And form field client_id     = clientId\n");
        md.append("    And form field client_secret = clientSecret\n");
        if (!scopes.isEmpty()) md.append("    And form field scope = '").append(scopes).append("'\n");
        else                   md.append("    And form field scope = scope || ''\n");
        if (withPassword) {
            md.append("    And form field username = testUsername\n");
            md.append("    And form field password = testPassword\n");
        }
        if ("authorization_code".equals(grantType)) {
            md.append("    And form field code         = authorizationCode\n");
            md.append("    And form field redirect_uri = redirectUri\n");
        }
        md.append("    When method post\n    Then status 200\n");
        md.append("    * def accessToken  = response.access_token\n");
        md.append("    * def expiresIn    = response.expires_in    || ").append(TOKEN_TTL_SECONDS).append("\n");
        md.append("    * def refreshToken = response.refresh_token || null\n");
        md.append("    * def tokenType    = response.token_type    || 'Bearer'\n");
        md.append("    * def now          = java.lang.System.currentTimeMillis() / 1000\n");
        md.append("    * karate.set('accessToken',  accessToken)\n");
        md.append("    * karate.set('refreshToken', refreshToken)\n");
        md.append("    * karate.set('__tokenStore', { accessToken: accessToken, expiresAt: now + expiresIn })\n");
        md.append("    * match accessToken == '#notnull'\n");
        md.append("    * assert now + expiresIn > now\n");
    }

    private static void appendHttpBearerFeature(StringBuilder md, String bearerFormat, String schemeName) {
        md.append("#### HTTP Bearer (`").append(schemeName).append("`, format: `").append(bearerFormat).append("`)\n\n");
        md.append("```gherkin\n@ignore @setup\nFeature: HTTP Bearer token — ").append(schemeName).append("\n\n");
        md.append("  Background:\n    * def tokenStore = karate.get('__tokenStore') || {}\n    * def tokenRefreshBuffer = 120\n\n");
        md.append("  Scenario: Provide Bearer token\n");
        md.append("    * def now = java.lang.System.currentTimeMillis() / 1000\n");
        md.append("    * def needsRefresh = !tokenStore.accessToken || now >= (tokenStore.expiresAt - tokenRefreshBuffer)\n");
        md.append("    * if (!needsRefresh) karate.set('accessToken', tokenStore.accessToken)\n");
        md.append("    * if (needsRefresh && authUrl != null) karate.call('classpath:auth/fetchToken.feature')\n");
        md.append("    * if (needsRefresh && authUrl == null) karate.set('accessToken', bearerToken)\n");
        md.append("    * def accessToken = karate.get('accessToken')\n");
        md.append("    * match accessToken == '#notnull'\n");
        if ("JWT".equalsIgnoreCase(bearerFormat)) {
            md.append("    * match accessToken == '#regex [A-Za-z0-9_-]+\\\\.[A-Za-z0-9_-]+\\\\.[A-Za-z0-9_-]+'\n");
            md.append("    * def parts = accessToken.split('\\\\.')\n");
            md.append("    * def padded = parts[1] + '===='.substring(0,(4-parts[1].length%4)%4)\n");
            md.append("    * def payload = karate.fromString(new java.lang.String(java.util.Base64.getUrlDecoder().decode(padded)))\n");
            md.append("    * assert payload.exp > now\n");
        } else {
            md.append("    # Opaque token — no JWT decode\n    * match accessToken == '#string'\n");
        }
        md.append("```\n\n");
        md.append("> **Background usage**: `* header Authorization = 'Bearer ' + __auth.accessToken`\n\n");
    }

    private static void appendHttpBasicFeature(StringBuilder md, String schemeName) {
        md.append("#### HTTP Basic (`").append(schemeName).append("`)\n\n");
        md.append("```gherkin\n@ignore @setup\nFeature: HTTP Basic auth — ").append(schemeName).append("\n\n");
        md.append("  Scenario: Build Basic auth header\n");
        md.append("    * def credentials = basicUser + ':' + basicPassword\n");
        md.append("    * def encoded = java.util.Base64.getEncoder().encodeToString(credentials.getBytes('UTF-8'))\n");
        md.append("    * def basicAuthHeader = 'Basic ' + encoded\n");
        md.append("    * karate.set('__basicAuthHeader', basicAuthHeader)\n");
        md.append("    * match basicAuthHeader == '#regex Basic [A-Za-z0-9+/=]+'\n```\n\n");
        md.append("> **Background usage**: `* header Authorization = __auth.basicAuthHeader`\n\n");
        md.append("> **Karate shorthand**: `* configure credentials = { username: basicUser, password: basicPassword }`\n\n");
    }

    private static void appendHttpDigestFeature(StringBuilder md, String schemeName) {
        md.append("#### HTTP Digest (`").append(schemeName).append("`)\n\n");
        md.append("```gherkin\n  Background:\n");
        md.append("    # Karate auto-negotiates Digest challenge/response\n");
        md.append("    * configure credentials = { username: '#(basicUser)', password: '#(basicPassword)' }\n```\n\n");
    }

    private static void appendApiKeyFeature(StringBuilder md, String in, String keyName, String schemeName) {
        md.append("#### API Key (`").append(schemeName)
          .append("`, in: `").append(in).append("`, name: `").append(keyName).append("`)\n\n");
        md.append("```gherkin\n@ignore @setup\nFeature: API Key provider — ").append(schemeName).append("\n\n");
        md.append("  Scenario: Validate API key\n    * def apiKey = karate.get('apiKey')\n    * match apiKey == '#notnull'\n```\n\n");
        md.append("> **Background usage**:\n> ```gherkin\n");
        switch (in) {
            case "query":  md.append("> * param  ").append(keyName).append(" = apiKey\n"); break;
            case "cookie": md.append("> * cookie ").append(keyName).append(" = apiKey\n"); break;
            default:       md.append("> * header ").append(keyName).append(" = apiKey\n"); break;
        }
        md.append("> ```\n\n");
        if (!POSITIVE_ONLY) {
            md.append("> **Negative (invalid key → 401/403)**:\n> ```gherkin\n>   @auth-failure\n");
            md.append(">   Scenario: Invalid API key under load\n");
            switch (in) {
                case "query":  md.append(">     And param  ").append(keyName).append(" = 'INVALID-KEY'\n"); break;
                case "cookie": md.append(">     And cookie ").append(keyName).append(" = 'INVALID-KEY'\n"); break;
                default:       md.append(">     And header ").append(keyName).append(" = 'INVALID-KEY'\n"); break;
            }
            md.append(">     Then match [401, 403] contains responseStatus\n> ```\n\n");
        }
    }

    private static void appendOpenIdConnectFeature(StringBuilder md, String oidcUrl, String schemeName) {
        md.append("#### OpenID Connect (`").append(schemeName).append("`)\n> Discovery: `").append(oidcUrl).append("`\n\n");
        md.append("```gherkin\n@ignore @setup\nFeature: OIDC Token — ").append(schemeName).append("\n\n");
        md.append("  Background:\n    * def tokenStore = karate.get('__tokenStore') || {}\n\n");
        md.append("  Scenario: Discover and fetch token\n");
        md.append("    * def now = java.lang.System.currentTimeMillis() / 1000\n");
        md.append("    * def needsRefresh = !tokenStore.accessToken || now >= (tokenStore.expiresAt - 120)\n");
        md.append("    * if (!needsRefresh) karate.set('accessToken', tokenStore.accessToken)\n");
        md.append("    * if (needsRefresh) karate.call('classpath:auth/discoverOidc.feature')\n");
        md.append("    * def accessToken = karate.get('accessToken')\n    * match accessToken == '#notnull'\n```\n\n");
        md.append("```gherkin\n@ignore\nFeature: OIDC Discovery + Token Fetch\n\n");
        md.append("  Scenario: Discover token_endpoint then fetch token\n");
        md.append("    Given url '").append(oidcUrl).append("'\n    When method get\n    Then status 200\n");
        md.append("    * def tokenEndpoint = response.token_endpoint\n\n");
        md.append("    Given url tokenEndpoint\n");
        md.append("    And header Content-Type = 'application/x-www-form-urlencoded'\n");
        md.append("    And form field grant_type    = 'client_credentials'\n");
        md.append("    And form field client_id     = clientId\n    And form field client_secret = clientSecret\n");
        md.append("    And form field scope = scope || 'openid'\n");
        md.append("    When method post\n    Then status 200\n");
        md.append("    * def accessToken = response.access_token\n");
        md.append("    * def expiresIn   = response.expires_in || ").append(TOKEN_TTL_SECONDS).append("\n");
        md.append("    * def now = java.lang.System.currentTimeMillis() / 1000\n");
        md.append("    * karate.set('accessToken',  accessToken)\n");
        md.append("    * karate.set('__tokenStore', { accessToken: accessToken, expiresAt: now + expiresIn })\n```\n\n");
    }

    private static void appendRefreshTokenFeature(StringBuilder md) {
        md.append("```gherkin\n@ignore\nFeature: Refresh access token (refresh_token grant)\n\n");
        md.append("  Scenario: Exchange refresh token\n    Given url authUrl\n");
        md.append("    And header Content-Type = 'application/x-www-form-urlencoded'\n");
        md.append("    And form field grant_type    = 'refresh_token'\n");
        md.append("    And form field refresh_token = karate.get('refreshToken')\n");
        md.append("    And form field client_id     = clientId\n    And form field client_secret = clientSecret\n");
        md.append("    When method post\n    Then status 200\n");
        md.append("    * def accessToken  = response.access_token\n");
        md.append("    * def refreshToken = response.refresh_token || karate.get('refreshToken')\n");
        md.append("    * def expiresIn    = response.expires_in    || ").append(TOKEN_TTL_SECONDS).append("\n");
        md.append("    * def now          = java.lang.System.currentTimeMillis() / 1000\n");
        md.append("    * karate.set('accessToken',  accessToken)\n    * karate.set('refreshToken', refreshToken)\n");
        md.append("    * karate.set('__tokenStore', { accessToken: accessToken, expiresAt: now + expiresIn })\n");
        md.append("    * match accessToken == '#notnull'\n    * assert now + expiresIn > now\n```\n\n");
    }

    private static void appendGatlingBeforeBlock(StringBuilder md) {
        md.append("> **Gatling `before{}`** — pre-warm token before first VU starts:\n\n");
        md.append("```scala\nbefore {\n");
        md.append("  com.intuit.karate.Runner.feature(\"classpath:auth/getToken.feature\").parallel(1)\n}\n```\n\n");
    }

    // =========================================================================
    // SCHEMA TREE RENDERER — OAS 3.0 + 3.1 aware
    // =========================================================================
    private static void appendSchemaTree(StringBuilder md, Schema<?> schema,
                                          Map<String, Schema> schemaMap, int indent, Set<String> visited) {
        if (schema == null || indent > MAX_DEPTH) return;
        if (schema.get$ref() != null) {
            String ref = schema.get$ref().substring(schema.get$ref().lastIndexOf('/') + 1);
            if (visited.contains(ref)) { md.append(ind(indent)).append(ref).append(" (circular)\n"); return; }
            visited.add(ref); appendSchemaTree(md, schemaMap.get(ref), schemaMap, indent, visited); visited.remove(ref); return;
        }
        // Composition keywords
        if (schema.getAllOf() != null && !schema.getAllOf().isEmpty()) {
            md.append(ind(indent)).append("allOf:\n");
            for (Schema<?> s : schema.getAllOf()) appendSchemaTree(md, s, schemaMap, indent+1, visited); return;
        }
        if (schema.getOneOf() != null && !schema.getOneOf().isEmpty()) {
            md.append(ind(indent)).append("oneOf (").append(schema.getOneOf().size()).append(" variants):\n");
            for (Schema<?> s : schema.getOneOf()) appendSchemaTree(md, s, schemaMap, indent+1, visited); return;
        }
        if (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()) {
            md.append(ind(indent)).append("anyOf (").append(schema.getAnyOf().size()).append(" variants):\n");
            for (Schema<?> s : schema.getAnyOf()) appendSchemaTree(md, s, schemaMap, indent+1, visited); return;
        }
        // not constraint
        if (schema.getNot() != null) {
            md.append(ind(indent)).append("not:\n");
            appendSchemaTree(md, schema.getNot(), schemaMap, indent+1, visited);
        }
        // if/then/else
        if (schema.getIf() != null) {
            md.append(ind(indent)).append("if:\n");   appendSchemaTree(md, schema.getIf(),   schemaMap, indent+1, visited);
            if (schema.getThen() != null) { md.append(ind(indent)).append("then:\n"); appendSchemaTree(md, schema.getThen(), schemaMap, indent+1, visited); }
            if (schema.getElse() != null) { md.append(ind(indent)).append("else:\n"); appendSchemaTree(md, schema.getElse(), schemaMap, indent+1, visited); }
        }
        // discriminator
        if (schema.getDiscriminator() != null)
            md.append(ind(indent)).append("[discriminator: ").append(schema.getDiscriminator().getPropertyName()).append("]\n");
        // title
        if (schema.getTitle() != null)
            md.append(ind(indent)).append("[title: ").append(schema.getTitle()).append("]\n");
        if (schema.getProperties() != null) {
            List<String> req = schema.getRequired() != null ? schema.getRequired() : Collections.emptyList();
            schema.getProperties().forEach((name, prop) -> {
                String r = req.contains(name) ? " [required]" : "";
                String type = resolveEffectiveType(prop);
                md.append(ind(indent)).append("- ").append(name).append(r).append(": ").append(type);
                if (prop.getFormat()    != null) md.append("(").append(prop.getFormat()).append(")");
                if (prop.getTitle()     != null) md.append(" title=\"").append(prop.getTitle()).append("\"");
                if (prop.getEnum()      != null) md.append(" enum=").append(prop.getEnum());
                if (prop.getMinimum()   != null) md.append(" min=").append(prop.getMinimum());
                if (prop.getMaximum()   != null) md.append(" max=").append(prop.getMaximum());
                if (prop.getMinLength() != null) md.append(" minLen=").append(prop.getMinLength());
                if (prop.getMaxLength() != null) md.append(" maxLen=").append(prop.getMaxLength());
                if (prop.getPattern()   != null) md.append(" pattern=`").append(prop.getPattern()).append("`");
                if (prop.getMultipleOf()!= null) md.append(" multipleOf=").append(prop.getMultipleOf());
                if (prop.getMinItems()  != null) md.append(" minItems=").append(prop.getMinItems());
                if (prop.getMaxItems()  != null) md.append(" maxItems=").append(prop.getMaxItems());
                if (Boolean.TRUE.equals(prop.getReadOnly()))   md.append(" [readOnly]");
                if (Boolean.TRUE.equals(prop.getWriteOnly()))  md.append(" [writeOnly]");
                if (Boolean.TRUE.equals(prop.getDeprecated())) md.append(" [DEPRECATED]");
                if (Boolean.TRUE.equals(prop.getNullable()) || isOas31Nullable(prop)) md.append(" [nullable]");
                // OAS 3.1 contentEncoding / contentMediaType on string fields
                if (prop.getContentEncoding() != null) md.append(" contentEncoding=").append(prop.getContentEncoding());
                if (prop.getContentMediaType() != null) md.append(" contentMediaType=").append(prop.getContentMediaType());
                // const keyword via extensions (OAS 3.1)
                if (prop.getExtensions() != null && prop.getExtensions().containsKey("const"))
                    md.append(" const=").append(prop.getExtensions().get("const"));
                if (prop.getExtensions() != null) {
                    prop.getExtensions().forEach((xk, xv) -> {
                        if ("const".equals(xk)) return; // already shown above
                        if ("x-examples".equals(xk) && xv instanceof Map) {
                            md.append(" x-examples={").append(((Map<?,?>) xv).size()).append(" example(s)}");
                        } else if ("x-enumNames".equals(xk)) {
                            md.append(" x-enumNames=").append(xv);
                        } else if ("x-nullable".equals(xk)) {
                            if (Boolean.TRUE.equals(xv)) md.append(" [x-nullable]");
                        } else {
                            md.append(" ").append(xk).append("=").append(xv);
                        }
                    });
                }
                if (prop.getExternalDocs() != null && prop.getExternalDocs().getUrl() != null)
                    md.append(" [docs: ").append(prop.getExternalDocs().getUrl()).append("]");
                md.append("\n");
                if (prop.getAdditionalProperties() instanceof Schema)
                    md.append(ind(indent+1)).append("(additionalProperties value type):\n")
                      .append(ind(indent+2)).append(resolveEffectiveType((Schema<?>) prop.getAdditionalProperties())).append("\n");
                if (prop.getProperties() != null || prop.get$ref() != null || prop.getAllOf() != null
                        || prop.getOneOf() != null || prop.getAnyOf() != null)
                    appendSchemaTree(md, prop, schemaMap, indent+1, visited);
            });
            return;
        }
        if ("array".equals(schema.getType()) && schema.getItems() != null) {
            md.append(ind(indent)).append("- items:\n");
            appendSchemaTree(md, schema.getItems(), schemaMap, indent+1, visited); return;
        }
        // additionalProperties typed map
        if (schema.getAdditionalProperties() instanceof Schema) {
            md.append(ind(indent)).append("- additionalProperties (map value):\n");
            appendSchemaTree(md, (Schema<?>) schema.getAdditionalProperties(), schemaMap, indent+1, visited); return;
        }
        String type = resolveEffectiveType(schema);
        md.append(ind(indent)).append("- ").append(type)
                .append(schema.getFormat() != null ? "("+schema.getFormat()+")" : "");
        if (schema.getEnum() != null) md.append(" enum=").append(schema.getEnum());
        md.append("\n");
    }

    // =========================================================================
    // SAMPLE JSON GENERATOR — OAS 3.0 + 3.1 aware
    // =========================================================================
    private static void appendSampleJson(StringBuilder md, Schema<?> schema,
                                          Map<String, Schema> schemaMap, Set<String> visited, int depth) {
        if (schema == null || depth > MAX_DEPTH) { md.append("null"); return; }
        if (schema.get$ref() != null) {
            String ref = schema.get$ref().substring(schema.get$ref().lastIndexOf('/') + 1);
            if (visited.contains(ref)) { md.append("null /* circular: ").append(ref).append(" */"); return; }
            visited.add(ref); appendSampleJson(md, schemaMap.get(ref), schemaMap, visited, depth); visited.remove(ref); return;
        }
        // Use spec-provided example if available (including x-examples vendor extension)
        if (schema.getExample() != null) {
            md.append(schema.getExample() instanceof String
                    ? "\"" + schema.getExample() + "\""
                    : String.valueOf(schema.getExample()));
            return;
        }
        if (schema.getExtensions() != null && schema.getExtensions().containsKey("x-examples")) {
            Object xex = schema.getExtensions().get("x-examples");
            if (xex instanceof Map) {
                Object firstVal = ((Map<?,?>) xex).values().stream().findFirst().orElse(null);
                if (firstVal != null) { md.append("/* x-example */ ").append(firstVal); return; }
            }
        }
        if (schema.getAllOf() != null && !schema.getAllOf().isEmpty()) {
            Map<String, Schema<?>> merged = new LinkedHashMap<>();
            List<String> req = new ArrayList<>();
            for (Schema<?> sub : schema.getAllOf()) {
                Schema<?> r = resolveRef(sub, schemaMap);
                if (r != null) { if (r.getProperties()!=null) r.getProperties().forEach(merged::putIfAbsent); if (r.getRequired()!=null) req.addAll(r.getRequired()); }
            }
            renderJsonObject(md, merged, req, schemaMap, visited, depth); return;
        }
        // oneOf/anyOf — render first option with discriminator hint if present
        if (schema.getOneOf() != null && !schema.getOneOf().isEmpty()) {
            md.append("/* oneOf — using first variant */\n").append(ind(depth));
            appendSampleJson(md, schema.getOneOf().get(0), schemaMap, visited, depth); return;
        }
        if (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()) {
            md.append("/* anyOf — using first match */\n").append(ind(depth));
            appendSampleJson(md, schema.getAnyOf().get(0), schemaMap, visited, depth); return;
        }
        // if/then — render the then-branch as the sample
        if (schema.getIf() != null && schema.getThen() != null) {
            md.append("/* if/then — rendering then-branch */\n").append(ind(depth));
            appendSampleJson(md, schema.getThen(), schemaMap, visited, depth); return;
        }
        if ("object".equals(schema.getType()) || schema.getProperties() != null) {
            Map<String, Schema<?>> props = new LinkedHashMap<>();
            if (schema.getProperties() != null) schema.getProperties().forEach(props::put);
            // include additionalProperties as typed map example entry
            if (schema.getAdditionalProperties() instanceof Schema && props.isEmpty()) {
                md.append("{\n").append(ind(depth+1)).append("\"exampleKey\": ");
                appendSampleJson(md, (Schema<?>) schema.getAdditionalProperties(), schemaMap, visited, depth+1);
                md.append("\n").append(ind(depth)).append("}"); return;
            }
            renderJsonObject(md, props, schema.getRequired()!=null?schema.getRequired():Collections.emptyList(), schemaMap, visited, depth); return;
        }
        if ("array".equals(schema.getType()) && schema.getItems() != null) {
            md.append("[\n").append(ind(depth+1));
            appendSampleJson(md, schema.getItems(), schemaMap, visited, depth+1);
            md.append("\n").append(ind(depth)).append("]"); return;
        }
        if (schema.getEnum() != null && !schema.getEnum().isEmpty()) {
            Object v = schema.getEnum().get(0);
            if (v instanceof String) md.append("\"").append(v).append("\""); else md.append(v); return;
        }
        // OAS 3.1 const keyword (exposed as extension or getConst() in newer parsers)
        if (schema.getExtensions() != null && schema.getExtensions().containsKey("const")) {
            Object cv = schema.getExtensions().get("const");
            if (cv instanceof String) md.append("\"").append(cv).append("\""); else md.append(cv); return;
        }
        String type = resolveEffectiveType(schema);
        String fmt  = schema.getFormat() != null ? schema.getFormat() : "";
        // OAS 3.1: "null" type
        if ("null".equals(type)) { md.append("null"); return; }
        if ("integer".equals(type))      { md.append(schema.getMinimum()!=null?schema.getMinimum().toBigInteger():1); }
        else if ("number".equals(type))  { md.append(schema.getMinimum()!=null?schema.getMinimum():"1.0"); }
        else if ("boolean".equals(type)) { md.append("true"); }
        else {
            if      ("date".equals(fmt))         md.append("\"2024-01-15\"");
            else if ("date-time".equals(fmt))    md.append("\"2024-01-15T10:30:00Z\"");
            else if ("email".equals(fmt))        md.append("\"user@example.com\"");
            else if ("uuid".equals(fmt))         md.append("\"550e8400-e29b-41d4-a716-446655440000\"");
            else if ("uri".equals(fmt))          md.append("\"https://example.com\"");
            else if ("password".equals(fmt))     md.append("\"P@ssw0rd!\"");
            else if ("byte".equals(fmt))         md.append("\"dGVzdA==\"");
            else if ("binary".equals(fmt))       md.append("\"<binary data>\"");
            else if ("ipv4".equals(fmt))         md.append("\"192.168.1.1\"");
            else if ("ipv6".equals(fmt))         md.append("\"::1\"");
            else if ("hostname".equals(fmt))     md.append("\"api.example.com\"");
            else if ("duration".equals(fmt))     md.append("\"PT1H30M\"");
            else if ("time".equals(fmt))         md.append("\"10:30:00\"");
            // OAS 3.1 contentEncoding / contentMediaType
            else if (schema.getContentEncoding() != null && schema.getContentEncoding().equals("base64"))
                md.append("\"dGVzdCBiYXNlNjQ=\"");
            else if (schema.getContentMediaType() != null && schema.getContentMediaType().startsWith("image/"))
                md.append("\"<base64-encoded-image>\"");
            else if (schema.getPattern()!=null)  md.append("\"<matches: ").append(schema.getPattern()).append(">\"");
            else if (schema.getMaxLength()!=null && schema.getMaxLength()>0) {
                StringBuilder sbStr = new StringBuilder();
                for (int xx = 0; xx < Math.min(schema.getMaxLength(), 20); xx++) sbStr.append('x');
                md.append("\"").append(sbStr).append("\"");
            }
            else md.append("\"string\"");
        }
    }

    private static void renderJsonObject(StringBuilder md, Map<String, Schema<?>> props,
                                          @SuppressWarnings("unused") List<String> required,
                                          Map<String, Schema> schemaMap, Set<String> visited, int depth) {
        if (props == null || props.isEmpty()) { md.append("{}"); return; }
        md.append("{\n");
        List<Map.Entry<String, Schema<?>>> entries = new ArrayList<>(props.entrySet());
        for (int i = 0; i < entries.size(); i++) {
            Map.Entry<String, Schema<?>> e = entries.get(i);
            md.append(ind(depth+1)).append("\"").append(e.getKey()).append("\": ");
            appendSampleJson(md, e.getValue(), schemaMap, visited, depth+1);
            if (i < entries.size()-1) md.append(",");
            md.append("\n");
        }
        md.append(ind(depth)).append("}");
    }

    private static String buildKaratePath(String path, List<String> vars) {
        if (vars.isEmpty()) return "'" + path + "'";
        String p = path;
        for (String v : vars) p = p.replace("{"+v+"}", "' + " + v + " + '");
        return ("'" + p + "'").replace("+ ''", "").replace("'' +", "");
    }

    // =========================================================================
    // RESOLVE HELPERS — components/$ref resolution
    // =========================================================================

    /**
     * Resolve a requestBody that may be a $ref to components/requestBodies.
     */
    private static io.swagger.v3.oas.models.parameters.RequestBody resolveRequestBody(
            OpenAPI openAPI, io.swagger.v3.oas.models.parameters.RequestBody rb) {
        if (rb == null) return null;
        if (rb.get$ref() == null) return rb;
        String name = rb.get$ref().substring(rb.get$ref().lastIndexOf('/') + 1);
        if (openAPI.getComponents() != null && openAPI.getComponents().getRequestBodies() != null) {
            io.swagger.v3.oas.models.parameters.RequestBody resolved =
                    openAPI.getComponents().getRequestBodies().get(name);
            return resolved != null ? resolved : rb;
        }
        return rb;
    }

    /**
     * Resolve a named example that may be a $ref to components/examples.
     */
    private static io.swagger.v3.oas.models.examples.Example resolveExample(
            OpenAPI openAPI, io.swagger.v3.oas.models.examples.Example ex) {
        if (ex == null) return null;
        if (ex.get$ref() == null) return ex;
        String name = ex.get$ref().substring(ex.get$ref().lastIndexOf('/') + 1);
        if (openAPI.getComponents() != null && openAPI.getComponents().getExamples() != null) {
            io.swagger.v3.oas.models.examples.Example resolved =
                    openAPI.getComponents().getExamples().get(name);
            return resolved != null ? resolved : ex;
        }
        return ex;
    }

    // =========================================================================
    // SECTION — HELPER FEATURES SCAFFOLD
    // =========================================================================
    private static void appendHelperFeaturesSection(StringBuilder md, String path,
                                                     String method, Operation op) {
        String opId = safeOpId(op, method, path);
        md.append("## Helper Feature Scaffolds\n\n");
        md.append("> These features are referenced by the perf feature and must exist.\n\n");

        // pollJob.feature
        md.append("### `src/test/resources/perf/helpers/pollJob.feature`\n\n");
        md.append("```gherkin\n");
        md.append("@ignore\n");
        md.append("Feature: Poll async job until terminal state\n\n");
        md.append("  Scenario: Poll job status\n");
        md.append("    # Called with: { jobUrl: '...', jobId: '...' }\n");
        md.append("    * def pollUrl = jobUrl != null ? jobUrl : (baseUrl + '/jobs/' + jobId)\n");
        md.append("    Given url pollUrl\n");
        md.append("    And header Authorization = 'Bearer ' + accessToken\n");
        md.append("    When method get\n");
        md.append("    Then match [200, 202] contains responseStatus\n");
        md.append("    # Return status and result for caller to check\n");
        md.append("    * def status = response.status != null ? response.status : (response.state != null ? response.state : 'UNKNOWN')\n");
        md.append("    * def result = response.result != null ? response.result : response\n");
        md.append("```\n\n");

        // cleanup.feature
        md.append("### `src/test/resources/perf/helpers/cleanup.feature`\n\n");
        md.append("```gherkin\n");
        md.append("@ignore\n");
        md.append("Feature: Cleanup perf test data\n\n");
        md.append("  Background:\n");
        md.append("    * url baseUrl\n");
        md.append("    * def __auth = karate.callSingle('classpath:auth/getToken.feature')\n");
        md.append("    * header Authorization = 'Bearer ' + __auth.accessToken\n\n");
        md.append("  Scenario: Delete all test-created resources\n");
        md.append("    # Load IDs created during the test run (populated by journey/load scenarios)\n");
        md.append("    * def createdIds = karate.get('__createdIds') || []\n");
        md.append("    * karate.log('[CLEANUP] Deleting', createdIds.length, 'test resources')\n");
        md.append("    * eval\n");
        md.append("        \"\"\"\n");
        md.append("        for (var i = 0; i < createdIds.length; i++) {\n");
        md.append("          var id = createdIds[i];\n");
        md.append("          var r = karate.call('classpath:perf/helpers/deleteOne.feature', { resourceId: id });\n");
        md.append("          karate.log('[CLEANUP] Deleted id=' + id + ' status=' + r.responseStatus);\n");
        md.append("        }\n");
        md.append("        \"\"\"\n");
        md.append("    * karate.log('[CLEANUP] Done')\n");
        md.append("```\n\n");

        // deleteOne.feature
        md.append("### `src/test/resources/perf/helpers/deleteOne.feature`\n\n");
        md.append("```gherkin\n");
        md.append("@ignore\n");
        md.append("Feature: Delete a single resource by ID\n\n");
        md.append("  Scenario: DELETE /<resource>/<id>\n");
        md.append("    # Called with { resourceId: '...' }\n");
        md.append("    Given url baseUrl\n");
        md.append("    And path '").append(path.replaceAll("\\{[^}]+}", "").replaceAll("/$", "")).append("/' + resourceId\n");
        md.append("    And header Authorization = 'Bearer ' + accessToken\n");
        md.append("    When method delete\n");
        md.append("    Then match [200, 204, 404] contains responseStatus\n");
        md.append("```\n\n");

        // valid.json hint
        md.append("### `src/test/resources/data/").append(opId).append("_valid.json` — Sample\n\n");
        md.append("> Create this file with a valid request body. Example structure:\n\n");
        md.append("```json\n{\n  \"__comment\": \"Replace with real field values\",\n  \"id\": \"550e8400-e29b-41d4-a716-446655440000\"\n}\n```\n\n");

        // update.json hint
        md.append("### `src/test/resources/data/").append(opId).append("_update.json` — Sample\n\n");
        md.append("> Create this file for PUT/PATCH journey scenarios:\n\n");
        md.append("```json\n{\n  \"__comment\": \"Replace with updated field values\",\n  \"status\": \"updated\"\n}\n```\n\n");

        // discoverOidc.feature
        md.append("### `src/test/resources/auth/discoverOidc.feature` — OIDC Discovery\n\n");
        md.append("```gherkin\n");
        md.append("@ignore\n");
        md.append("Feature: OIDC Well-Known Discovery + Token Fetch\n\n");
        md.append("  Scenario: Discover token_endpoint and fetch access token\n");
        md.append("    # Step 1 — Hit the OIDC discovery document\n");
        md.append("    Given url oidcDiscoveryUrl || (authUrl + '/.well-known/openid-configuration')\n");
        md.append("    When method get\n");
        md.append("    Then status 200\n");
        md.append("    * def tokenEndpoint = response.token_endpoint\n");
        md.append("    * def supportedGrants = response.grant_types_supported || ['client_credentials']\n\n");
        md.append("    # Step 2 — Fetch token from discovered endpoint\n");
        md.append("    Given url tokenEndpoint\n");
        md.append("    And header Content-Type = 'application/x-www-form-urlencoded'\n");
        md.append("    And form field grant_type    = 'client_credentials'\n");
        md.append("    And form field client_id     = clientId\n");
        md.append("    And form field client_secret = clientSecret\n");
        md.append("    And form field scope         = scope || 'openid'\n");
        md.append("    When method post\n");
        md.append("    Then status 200\n");
        md.append("    * def accessToken  = response.access_token\n");
        md.append("    * def expiresIn    = response.expires_in || " + TOKEN_TTL_SECONDS + "\n");
        md.append("    * def tokenType    = response.token_type || 'Bearer'\n");
        md.append("    * def now          = java.lang.System.currentTimeMillis() / 1000\n");
        md.append("    * karate.set('accessToken',  accessToken)\n");
        md.append("    * karate.set('__tokenStore', { accessToken: accessToken, expiresAt: now + expiresIn })\n");
        md.append("    * match accessToken == '#notnull'\n");
        md.append("    * match tokenEndpoint == '#notnull'\n");
        md.append("```\n\n");
    }

    // =========================================================================
    // RESPONSE MATCHERS — binary-aware, all status codes
    // =========================================================================
    private static void appendDetailedResponseMatchersBinaryAware(StringBuilder md, Operation op,
                                                                    Map<String, Schema> schemaMap,
                                                                    OpenAPI openAPI) {
        if (op.getResponses() == null) return;

        // ── 2xx positive matchers ─────────────────────────────────────────────
        op.getResponses().entrySet().stream()
                .filter(e -> e.getKey().startsWith("2"))
                .findFirst()
                .ifPresent(e -> {
                    ApiResponse resp = resolveApiResponse(openAPI, e.getValue());
                    if (resp == null || resp.getContent() == null) return;
                    resp.getContent().entrySet().stream().findFirst().ifPresent(ct -> {
                        String mt = ct.getKey();
                        // Binary content — no JSON matcher
                        if (mt.contains("octet-stream") || mt.startsWith("image/") || mt.equals("application/pdf")) {
                            md.append("    # Binary response — no JSON matcher\n");
                            md.append("    And configure charset = null\n");
                            md.append("    And match response == '#notnull'\n");
                            return;
                        }
                        Schema<?> schema = resolveRef(ct.getValue().getSchema(), schemaMap);
                        if (schema == null) return;

                        if ("array".equals(resolveEffectiveType(schema))) {
                            md.append("    And match response == '#[] #object'\n");
                            Schema<?> items = resolveRef(schema.getItems(), schemaMap);
                            if (items != null) {
                                Map<String, Schema<?>> props = mergeAllOfProperties(items, schemaMap);
                                if (!props.isEmpty()) {
                                    md.append("    And match each response contains\n    \"\"\"\n    {\n");
                                    appendMatchBlock(md, items, schemaMap);
                                    md.append("    }\n    \"\"\"\n");
                                }
                            }
                            return;
                        }

                        // additionalProperties typed map
                        if (schema.getAdditionalProperties() instanceof Schema) {
                            md.append("    And match response == '#object'\n");
                            md.append("    # Typed map — validate value schema:\n");
                            Schema<?> valSchema = resolveRef((Schema<?>) schema.getAdditionalProperties(), schemaMap);
                            md.append("    # And match each response.* == ")
                              .append(schemaToMatcher(valSchema, true)).append("\n");
                            return;
                        }

                        Map<String, Schema<?>> props = mergeAllOfProperties(schema, schemaMap);
                        if (!props.isEmpty()) {
                            List<String> required = schema.getRequired() != null ? schema.getRequired() : Collections.emptyList();
                            md.append("    And match response contains\n    \"\"\"\n    {\n");
                            props.forEach((fname, fs) -> {
                                Schema<?> resolved = resolveRef(fs, schemaMap);
                                if (!Boolean.TRUE.equals(fs.getWriteOnly())) {
                                    String matcher = schemaToMatcher(resolved, required.contains(fname));
                                    md.append("      ").append(fname).append(": ").append(matcher).append(",\n");
                                }
                            });
                            md.append("    }\n    \"\"\"\n");
                        }
                        // Response header assertions from spec
                        if (resp.getHeaders() != null) {
                            md.append("    # Response header assertions:\n");
                            resp.getHeaders().forEach((hName, hRef) -> {
                                io.swagger.v3.oas.models.headers.Header resolved = hRef;
                                if (hRef.get$ref() != null && openAPI.getComponents() != null
                                        && openAPI.getComponents().getHeaders() != null) {
                                    String hn = hRef.get$ref().substring(hRef.get$ref().lastIndexOf('/') + 1);
                                    resolved = openAPI.getComponents().getHeaders().getOrDefault(hn, hRef);
                                }
                                md.append("    # * match responseHeaders['").append(hName).append("'][0] == '#notnull'");
                                if (resolved.getDescription() != null)
                                    md.append("  // ").append(resolved.getDescription());
                                md.append("\n");
                            });
                        }
                    });
                });

        // ── 4xx / default error response schema hints ─────────────────────────
        boolean hasNonSuccess = op.getResponses().keySet().stream()
                .anyMatch(k -> k.startsWith("4") || k.startsWith("5") || k.equals("default"));
        if (hasNonSuccess) {
            md.append("    # ── Error response schemas (from spec) ──────────────────────────\n");
            op.getResponses().forEach((code, apiResp) -> {
                if (!code.startsWith("2")) {
                    ApiResponse r = resolveApiResponse(openAPI, apiResp);
                    if (r != null && r.getContent() != null) {
                        r.getContent().entrySet().stream().findFirst().ifPresent(ct -> {
                            Schema<?> errSchema = resolveRef(ct.getValue().getSchema(), schemaMap);
                            if (errSchema != null) {
                                Map<String, Schema<?>> errProps = mergeAllOfProperties(errSchema, schemaMap);
                                if (!errProps.isEmpty()) {
                                    md.append("    # ").append(code).append(" shape: { ");
                                    errProps.forEach((fn, fs) ->
                                        md.append(fn).append(": ").append(schemaToMatcher(resolveRef(fs, schemaMap), false)).append(", "));
                                    md.append("}\n");
                                }
                            }
                        });
                    }
                }
            });
        }
    }
}
