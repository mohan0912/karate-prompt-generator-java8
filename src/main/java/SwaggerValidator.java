import io.swagger.v3.oas.models.*;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.parameters.*;
import io.swagger.v3.oas.models.responses.*;
import io.swagger.v3.oas.models.security.*;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Enterprise-grade OpenAPI / Swagger v3 Validator.
 *
 * <p>Performs a deep, multi-layer validation of an OAS 3.0/3.1 specification and produces:
 * <ul>
 *   <li>A structured plain-text report with ERROR / WARNING / INFO severity levels</li>
 *   <li>Per-issue "How to Fix" guidance</li>
 *   <li>A machine-readable JSON summary (optional)</li>
 *   <li>A component coverage table (schemas, responses, parameters, headers, requestBodies,
 *       securitySchemes, callbacks, links, examples)</li>
 * </ul>
 *
 * <h3>Validation Layers</h3>
 * <ol>
 *   <li>Parser-level messages (swagger-parser)</li>
 *   <li>Info / metadata completeness</li>
 *   <li>Servers block</li>
 *   <li>Paths — HTTP methods, operation IDs, tags, parameters, request bodies, responses</li>
 *   <li>Security — schemes declared vs used, scopes, flows</li>
 *   <li>Components — all nine sub-maps: schemas, responses, parameters, examples, requestBodies,
 *       headers, securitySchemes, links, callbacks</li>
 *   <li>Schema deep-dive — type, format, constraints, $ref resolution, composition keywords,
 *       circular references, discriminator mapping, readOnly/writeOnly, nullable,
 *       pattern regex syntax, additionalProperties, x-extensions</li>
 *   <li>$ref integrity — every $ref points to an existing component</li>
 *   <li>Global tags — declared vs used</li>
 *   <li>ExternalDocs — URL presence</li>
 *   <li>Response codes — completeness (2xx present, error codes), 204 with body, 201 without schema</li>
 *   <li>Parameter uniqueness — no duplicate (name + in) per operation</li>
 *   <li>Operation ID uniqueness — global</li>
 *   <li>Cyclic $ref detection</li>
 *   <li>OAS 3.1 specific — type arrays, unevaluatedProperties, $schema</li>
 *   <li>Unused components — schemas, responses, parameters never referenced</li>
 *   <li>Webhooks (OAS 3.1) — requestBody, responses, operationId</li>
 *   <li>Operation-level and path-level servers — URL validation, HTTP vs HTTPS</li>
 *   <li>Default value type consistency — default matches schema type, default in enum</li>
 *   <li>Nullable + required conflict detection</li>
 *   <li>Security scopes — used scopes must exist in OAuth2 flow definitions</li>
 *   <li>PathItem $ref resolution — components/pathItems references</li>
 *   <li>Content-type consistency — POST/PUT without JSON, GET/DELETE with body, POST without 201</li>
 *   <li>Encoding object validation — encoding fields match schema properties</li>
 *   <li>Schema defaults — deprecated flag, empty allOf/oneOf/anyOf, mixed type+composition</li>
 *   <li>OAS 3.1 — dependentRequired, dependentSchemas</li>
 * </ol>
 *
 * <h3>Usage</h3>
 * <pre>
 *   // CLI
 *   java SwaggerValidator src/main/resources/openapi.yaml
 *   java SwaggerValidator src/main/resources/openapi.yaml --json-report
 *   java SwaggerValidator src/main/resources/openapi.yaml --output report.txt
 *
 *   // Programmatic
 *   SwaggerValidator.ValidationReport report = SwaggerValidator.validate("openapi.yaml");
 *   report.printSummary(System.out);
 *   if (report.hasErrors()) System.exit(1);
 *
 *   // Embedded (no System.exit)
 *   int exitCode = SwaggerValidator.run(args);
 * </pre>
 *
 * <h3>Thread Safety</h3>
 * <p>This class is designed for single-threaded use. Each call to {@link #validate(String)}
 * is stateless and produces its own {@link ValidationReport}, so concurrent calls with
 * different paths are safe. However, {@code ValidationReport} instances themselves are
 * <strong>not</strong> thread-safe and must not be shared across threads without external
 * synchronization.</p>
 */
@SuppressWarnings("rawtypes")
public class SwaggerValidator {

    // ── Configuration ──────────────────────────────────────────────────────────
    private static final String DEFAULT_INPUT      = "src/main/resources/openapi.yaml";
    private static final int    MAX_DEPTH          = 30;   // max $ref chain depth for cycle detection
    private static final long   MAX_FILE_SIZE      = 50L * 1024 * 1024; // 50 MB guard to prevent OOM
    private static final Set<String> ALLOWED_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".yaml", ".yml", ".json"
    ));

    // Known valid string formats (OAS 3.0 + OAS 3.1 + widely-used)
    private static final Set<String> KNOWN_FORMATS = new HashSet<>(Arrays.asList(
            "int32", "int64", "float", "double",
            "byte", "binary", "date", "date-time", "time", "duration",
            "password", "email", "uuid", "uri", "url", "hostname",
            "ipv4", "ipv6", "phone", "currency", "country-code",
            "base64url", "json-pointer", "relative-json-pointer",
            "idn-email", "idn-hostname", "iri", "iri-reference",
            "uri-reference", "uri-template", "regex"
    ));


    // =========================================================================
    // ENTRY POINT
    // =========================================================================
    public static void main(String[] args) throws IOException {
        System.exit(run(args));
    }

    /**
     * Runs the validator with the given CLI arguments and returns the exit code.
     * <p>Use this instead of {@link #main(String[])} when embedding the validator in
     * a larger application (e.g. a Spring Boot service, CI plugin, or test runner)
     * to avoid killing the JVM with {@code System.exit()}.</p>
     *
     * @param args CLI arguments (same as main)
     * @return 0 if validation passed, 1 if errors were found, 2 if the file could not be read
     * @throws IOException if writing the output file or JSON report fails
     */
    public static int run(String[] args) throws IOException {
        String inputPath   = DEFAULT_INPUT;
        String outputPath  = null;
        boolean jsonReport = false;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--output": case "-o":
                    if (i + 1 < args.length) outputPath = args[++i];
                    break;
                case "--json-report": case "-j":
                    jsonReport = true;
                    break;
                case "--help": case "-h":
                    printUsage();
                    return 0;
                default:
                    if (!args[i].startsWith("-")) inputPath = args[i];
            }
        }

        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║          SwaggerValidator — Enterprise OAS 3.x Linter        ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println("► Input  : " + inputPath);
        System.out.println("► Date   : " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
        System.out.println();

        ValidationReport report = validate(inputPath);

        // Print to console
        PrintStream console = System.out;
        report.printFull(console);

        // Write to file if requested
        if (outputPath != null) {
            try (PrintStream ps = new PrintStream(outputPath, "UTF-8")) {
                report.printFull(ps);
            }
            System.out.println("\n► Report saved to: " + outputPath);
        }

        // JSON summary
        if (jsonReport) {
            String jsonPath = (outputPath != null ? outputPath.replaceFirst("\\.txt$", "") : "validation-report") + ".json";
            try (Writer w = new OutputStreamWriter(
                    java.nio.file.Files.newOutputStream(java.nio.file.Paths.get(jsonPath)), StandardCharsets.UTF_8)) {
                report.writeJson(w);
            }
            System.out.println("► JSON report saved to: " + jsonPath);
        }

        // Exit code
        int exitCode = report.hasErrors() ? 1 : 0;
        System.out.println("\n► Validation " + (report.hasErrors() ? "FAILED ❌" : "PASSED ✅")
                + " — " + report.errorCount + " error(s), " + report.warnCount + " warning(s), "
                + report.infoCount + " info(s)");
        return exitCode;
    }

    // =========================================================================
    // PUBLIC API
    // =========================================================================
    public static ValidationReport validate(String yamlPath) {
        ValidationReport report = new ValidationReport(yamlPath);

        // ── File-level guards ────────────────────────────────────────────────
        if (yamlPath == null || yamlPath.trim().isEmpty()) {
            report.error("FILE", "No input file path provided.",
                    "Pass a valid path to an OpenAPI YAML or JSON file.");
            return report;
        }
        File inputFile = new File(yamlPath);
        if (!inputFile.exists()) {
            report.error("FILE", "File not found: '" + yamlPath + "'.",
                    "Check the file path and ensure the file exists.");
            return report;
        }
        if (!inputFile.isFile()) {
            report.error("FILE", "Path is not a regular file: '" + yamlPath + "'.",
                    "Provide a path to a file, not a directory.");
            return report;
        }
        String lowerPath = yamlPath.toLowerCase();
        boolean validExt = false;
        for (String ext : ALLOWED_EXTENSIONS) {
            if (lowerPath.endsWith(ext)) { validExt = true; break; }
        }
        if (!validExt) {
            report.warn("FILE", "File extension is not .yaml, .yml, or .json: '" + yamlPath + "'.",
                    "Rename the file to use a standard OpenAPI extension (.yaml, .yml, .json).");
        }
        if (inputFile.length() > MAX_FILE_SIZE) {
            report.error("FILE", "Spec file exceeds " + (MAX_FILE_SIZE / (1024 * 1024))
                    + " MB limit (" + inputFile.length() + " bytes).",
                    "Split the spec into smaller files using $ref to external documents, or increase the limit.");
            return report;
        }

        try {
            return doValidate(yamlPath, report);
        } catch (Exception ex) {
            report.error("INTERNAL", "Unexpected error during validation: " + ex.getClass().getSimpleName()
                    + " — " + (ex.getMessage() != null ? ex.getMessage() : "(no message)"),
                    "This may indicate a malformed spec that crashed the parser. "
                    + "Check the YAML/JSON syntax and try https://editor.swagger.io for diagnosis.");
            return report;
        }
    }

    /**
     * Internal validation logic, separated so that {@link #validate(String)} can wrap
     * it in a catch-all try/catch for production resilience.
     */
    private static ValidationReport doValidate(String yamlPath, ValidationReport report) {
        // 1. Parse
        ParseOptions opts = new ParseOptions();
        opts.setResolve(false);    // keep $refs intact so we can check them
        opts.setResolveFully(false);
        SwaggerParseResult result = new OpenAPIV3Parser().readLocation(yamlPath, null, opts);

        // Parser messages
        if (result.getMessages() != null) {
            for (String msg : result.getMessages()) {
                if (msg.toLowerCase().contains("error") || msg.toLowerCase().contains("unable")
                        || msg.toLowerCase().contains("cannot") || msg.toLowerCase().contains("failed")) {
                    report.error("PARSER", msg,
                            "Fix the referenced syntax/structural issue in the YAML/JSON file. "
                            + "Run the spec through https://editor.swagger.io for a visual error view.");
                } else {
                    report.warn("PARSER", msg,
                            "Review and resolve the parser warning to ensure full compatibility.");
                }
            }
        }

        OpenAPI openAPI = result.getOpenAPI();
        if (openAPI == null) {
            report.error("PARSER", "OpenAPI object is null — the spec could not be parsed at all.",
                    "Check that the file exists, is valid YAML/JSON, and starts with 'openapi: 3.x.x'. "
                    + "Validate online at https://editor.swagger.io");
            return report;
        }

        // Collect all component names for $ref resolution
        ComponentIndex idx = new ComponentIndex(openAPI);
        report.componentIndex = idx;

        // Pre-compute all $refs once (used by multiple validation layers)
        Set<String> allRefs = collectAllRefs(openAPI, report);

        // Run all validation layers
        validateOpenApiVersion(report, openAPI);
        validateInfo(report, openAPI);
        validateServers(report, openAPI);
        validateTags(report, openAPI);
        validateExternalDocs(report, openAPI, "root-level");
        validatePaths(report, openAPI, idx);
        validateComponents(report, openAPI, idx);
        validateSecurity(report, openAPI, idx);
        validateRefIntegrity(report, idx, allRefs);
        validateCyclicRefs(report, openAPI);
        validateUnusedComponents(report, openAPI, idx, allRefs);
        validateWebhooks(report, openAPI, idx);
        validateOperationServers(report, openAPI);
        validateDefaultValues(report, openAPI);
        validateNullableRequiredConflicts(report, openAPI);
        validateSecurityScopes(report, openAPI);
        validatePathItemRefs(report, openAPI, idx);
        validateContentTypeConsistency(report, openAPI);
        validateLinkOperationIds(report, openAPI);
        validateOas31JsonSchemaDialect(report, openAPI);

        return report;
    }

    // =========================================================================
    // LAYER 1 — OAS VERSION
    // =========================================================================
    private static void validateOpenApiVersion(ValidationReport r, OpenAPI api) {
        String ver = api.getOpenapi();
        if (ver == null || ver.trim().isEmpty()) {
            r.error("VERSION", "Missing 'openapi' version field.",
                    "Add 'openapi: 3.0.3' or 'openapi: 3.1.0' as the first field.");
            return;
        }
        if (!ver.startsWith("3.")) {
            r.error("VERSION", "Unsupported OpenAPI version '" + ver + "'. Only OAS 3.x is supported.",
                    "Upgrade the spec to OpenAPI 3.0.x or 3.1.x. "
                    + "Use swagger2openapi CLI to migrate from Swagger 2.0.");
        } else {
            r.info("VERSION", "OpenAPI version: " + ver, "No action required.");
        }
        if (ver.startsWith("3.1")) {
            r.info("VERSION", "OAS 3.1 detected — will check for type arrays, unevaluatedProperties, $schema.",
                    "Ensure your toolchain supports OAS 3.1 features.");
        }
    }

    // =========================================================================
    // LAYER 2 — INFO
    // =========================================================================
    private static void validateInfo(ValidationReport r, OpenAPI api) {
        Info info = api.getInfo();
        if (info == null) {
            r.error("INFO", "Missing required 'info' block.",
                    "Add:\ninfo:\n  title: Your API\n  version: '1.0.0'");
            return;
        }
        if (info.getTitle() == null || info.getTitle().trim().isEmpty())
            r.error("INFO", "info.title is missing or empty.",
                    "Set a meaningful API title: 'info.title: My Service API'");
        else if (info.getTitle().length() > 100)
            r.warn("INFO", "info.title is unusually long (" + info.getTitle().length() + " chars).",
                    "Keep the title concise (< 100 chars). Move detail to 'info.description'.");

        if (info.getVersion() == null || info.getVersion().trim().isEmpty())
            r.error("INFO", "info.version is missing or empty.",
                    "Set 'info.version: 1.0.0' following semantic versioning.");
        else if (!info.getVersion().matches("^\\d+\\.\\d+.*"))
            r.warn("INFO", "info.version '" + info.getVersion() + "' does not follow semantic versioning.",
                    "Use semver format: MAJOR.MINOR.PATCH (e.g. '2.1.0').");

        if (info.getDescription() == null || info.getDescription().trim().isEmpty())
            r.warn("INFO", "info.description is missing.",
                    "Add a description explaining the API's purpose, base use-cases, and any important constraints.");

        if (info.getContact() == null)
            r.warn("INFO", "info.contact is not defined.",
                    "Add contact details:\ninfo:\n  contact:\n    name: API Team\n    email: api@example.com");
        else {
            if (info.getContact().getEmail() == null)
                r.warn("INFO", "info.contact.email is missing.",
                        "Add 'email: api@example.com' under 'info.contact'.");
            else if (!info.getContact().getEmail().contains("@"))
                r.error("INFO", "info.contact.email '" + info.getContact().getEmail() + "' is not a valid email.",
                        "Provide a valid email address.");
        }

        if (info.getLicense() == null)
            r.warn("INFO", "info.license is not defined.",
                    "Add a license to clarify usage rights:\ninfo:\n  license:\n    name: Apache 2.0\n    url: https://www.apache.org/licenses/LICENSE-2.0");

        if (info.getTermsOfService() != null && !info.getTermsOfService().startsWith("http"))
            r.warn("INFO", "info.termsOfService '" + info.getTermsOfService() + "' does not look like a URL.",
                    "Set to a full HTTP/HTTPS URL pointing to your terms of service document.");
    }

    // =========================================================================
    // LAYER 3 — SERVERS
    // =========================================================================
    private static void validateServers(ValidationReport r, OpenAPI api) {
        if (api.getServers() == null || api.getServers().isEmpty()) {
            r.warn("SERVERS", "No 'servers' block defined. Clients will default to '/'.",
                    "Add at least one server:\nservers:\n  - url: https://api.example.com/v1\n    description: Production");
            return;
        }
        Set<String> seenUrls = new HashSet<>();
        for (int i = 0; i < api.getServers().size(); i++) {
            Server s = api.getServers().get(i);
            String ctx = "servers[" + i + "]";
            if (s.getUrl() == null || s.getUrl().trim().isEmpty()) {
                r.error(ctx, "Server URL is missing.", "Provide a non-empty URL for this server entry.");
                continue;
            }
            if (!seenUrls.add(s.getUrl()))
                r.warn(ctx, "Duplicate server URL: '" + s.getUrl() + "'.",
                        "Remove the duplicate server entry.");
            if (!s.getUrl().startsWith("http") && !s.getUrl().startsWith("/") && !s.getUrl().contains("{")) {
                r.warn(ctx, "Server URL '" + s.getUrl() + "' is not an absolute URL or relative path.",
                        "Use an absolute URL (https://...) or a relative path (/).");
            }
            if (s.getUrl().startsWith("http://") && !s.getUrl().contains("localhost") && !s.getUrl().contains("127.0.0.1"))
                r.warn(ctx, "Server URL uses HTTP (not HTTPS): '" + s.getUrl() + "'.",
                        "Use HTTPS in production. HTTP is only acceptable for localhost.");
            if (s.getDescription() == null || s.getDescription().trim().isEmpty())
                r.warn(ctx, "Server entry has no description.",
                        "Add a description, e.g. 'Production', 'Staging', 'Development'.");
            // Server variables
            if (s.getVariables() != null) {
                s.getVariables().forEach((varName, sv) -> {
                    String vctx = ctx + ".variables." + varName;
                    if (sv.getDefault() == null || sv.getDefault().trim().isEmpty())
                        r.error(vctx, "Server variable '" + varName + "' has no default value.",
                                "Add 'default:' to the server variable. It is required by OAS.");
                    if (sv.getEnum() != null && !sv.getEnum().isEmpty()
                            && sv.getDefault() != null && !sv.getEnum().contains(sv.getDefault()))
                        r.error(vctx, "Server variable default '" + sv.getDefault() + "' not in enum " + sv.getEnum() + ".",
                                "Ensure the default value is one of the allowed enum values.");
                });
            }
        }
    }

    // =========================================================================
    // LAYER 4 — GLOBAL TAGS
    // =========================================================================
    private static void validateTags(ValidationReport r, OpenAPI api) {
        Set<String> globalTags = new LinkedHashSet<>();
        if (api.getTags() != null) {
            for (Tag t : api.getTags()) {
                if (t.getName() == null || t.getName().trim().isEmpty()) {
                    r.error("TAGS", "A global tag entry has a missing name.", "Provide a name for every tag.");
                    continue;
                }
                if (!globalTags.add(t.getName()))
                    r.warn("TAGS", "Duplicate global tag name: '" + t.getName() + "'.",
                            "Remove the duplicate tag definition.");
                if (t.getDescription() == null || t.getDescription().trim().isEmpty())
                    r.warn("TAGS[" + t.getName() + "]", "Tag has no description.",
                            "Add a description to help API consumers understand the tag's purpose.");
            }
        }
        // Collect operation tags
        if (api.getPaths() != null) {
            Set<String> operationTags = new HashSet<>();
            api.getPaths().forEach((path, item) -> item.readOperationsMap().values().forEach(op -> {
                if (op.getTags() != null) operationTags.addAll(op.getTags());
            }));
            // Warn about operation tags not declared globally
            for (String opTag : operationTags) {
                if (!globalTags.contains(opTag))
                    r.warn("TAGS", "Operation tag '" + opTag + "' is used in operations but not declared in global 'tags'.",
                            "Add the tag to the global 'tags' list with a description.");
            }
            // Warn about globally declared tags never used
            for (String gt : globalTags) {
                if (!operationTags.contains(gt))
                    r.warn("TAGS", "Global tag '" + gt + "' is declared but never used in any operation.",
                            "Either add the tag to an operation or remove it from the global tags list.");
            }
        }
    }

    // =========================================================================
    // LAYER 5 — EXTERNAL DOCS
    // =========================================================================
    @SuppressWarnings("SameParameterValue")
    private static void validateExternalDocs(ValidationReport r, OpenAPI api, String ctx) {
        if (api.getExternalDocs() == null) return;
        if (api.getExternalDocs().getUrl() == null || api.getExternalDocs().getUrl().trim().isEmpty())
            r.error("EXTERNAL_DOCS[" + ctx + "]", "externalDocs.url is missing.",
                    "Provide a valid URL in 'externalDocs.url'.");
        else if (!api.getExternalDocs().getUrl().startsWith("http"))
            r.warn("EXTERNAL_DOCS[" + ctx + "]", "externalDocs.url '" + api.getExternalDocs().getUrl() + "' may not be a valid URL.",
                    "Use an absolute HTTP/HTTPS URL.");
    }

    // =========================================================================
    // LAYER 6 — PATHS
    // =========================================================================
    private static void validatePaths(ValidationReport r, OpenAPI api, ComponentIndex idx) {
        if (api.getPaths() == null || api.getPaths().isEmpty()) {
            r.warn("PATHS", "No paths defined in the spec.",
                    "Add at least one path under 'paths:'. An API with no paths is not useful.");
            return;
        }

        Set<String> globalOperationIds = new HashSet<>();
        Set<String> duplicateOpIds     = new HashSet<>();

        api.getPaths().forEach((path, pathItem) -> {
            String pctx = "paths[" + path + "]";

            // Path format
            if (!path.startsWith("/"))
                r.error(pctx, "Path '" + path + "' must start with '/'.",
                        "Prepend '/' to the path: '" + path + "' → '/" + path + "'.");

            if (path.contains("//"))
                r.warn(pctx, "Path contains double slash: '" + path + "'.",
                        "Remove the double slash.");

            if (path.endsWith("/") && path.length() > 1)
                r.warn(pctx, "Path has trailing slash: '" + path + "'.",
                        "Remove the trailing slash unless intentional (keep for root '/').");

            // Extract path params declared in path template
            Set<String> templateParams = extractTemplateParams(path);

            // Validate path-level parameters
            if (pathItem.getParameters() != null)
                validateParameterList(r, pathItem.getParameters(), pctx + ".parameters", idx, templateParams);

            // Validate each operation
            pathItem.readOperationsMap().forEach((httpMethod, op) -> {
                String octx = pctx + "." + httpMethod.name();
                validateOperation(r, op, octx, httpMethod.name(), path, templateParams,
                        globalOperationIds, duplicateOpIds, idx);
            });
        });

        if (!duplicateOpIds.isEmpty())
            r.error("PATHS", "Duplicate operationId(s) detected across all paths: " + duplicateOpIds,
                    "Every operationId must be unique across the entire API. "
                    + "Rename duplicates to: 'getUsers', 'createUser', 'getUserById', etc.");
    }

    private static void validateOperation(ValidationReport r, Operation op, String ctx,
                                           String method, String path,
                                           Set<String> templateParams,
                                           Set<String> globalOpIds, Set<String> duplicateOpIds,
                                           ComponentIndex idx) {
        // Deprecation notice
        if (Boolean.TRUE.equals(op.getDeprecated()))
            r.info(ctx, "Operation is marked deprecated.", "Plan removal or replacement of this deprecated operation.");

        // Summary
        if (op.getSummary() == null || op.getSummary().trim().isEmpty())
            r.warn(ctx, "Operation has no summary.",
                    "Add a short summary: 'summary: Create a new user'.");
        else if (op.getSummary().endsWith("."))
            r.info(ctx, "summary ends with period — minor style issue.",
                    "Remove the trailing period from the summary.");

        // Description for complex ops
        if (op.getDescription() == null || op.getDescription().trim().isEmpty())
            r.info(ctx, "Operation has no description.",
                    "Add a 'description' with detailed behaviour, error conditions, and side effects.");

        // OperationId
        if (op.getOperationId() == null || op.getOperationId().trim().isEmpty()) {
            r.error(ctx, "Operation has no operationId. Code generators (OpenAPI Generator, swagger-codegen) require unique operationIds.",
                    "Add a unique operationId (camelCase recommended), e.g. '" + method.toLowerCase()
                    + path.replaceAll("[/{}.\\-]", "_").replaceAll("_+", "_").replaceAll("^_|_$", "") + "'.");
        } else {
            if (!globalOpIds.add(op.getOperationId()))
                duplicateOpIds.add(op.getOperationId());
            if (!op.getOperationId().matches("[a-zA-Z][a-zA-Z0-9_-]*"))
                r.warn(ctx, "operationId '" + op.getOperationId() + "' contains invalid characters.",
                        "Use only alphanumeric, hyphen, or underscore. Start with a letter.");
        }

        // Tags
        if (op.getTags() == null || op.getTags().isEmpty())
            r.warn(ctx, "Operation has no tags.", "Add at least one tag to group this operation.");
        else {
            for (String tag : op.getTags())
                if (tag == null || tag.trim().isEmpty())
                    r.error(ctx, "Operation has an empty tag entry.", "Remove the empty tag or provide a tag name.");
        }

        // External docs on operation
        if (op.getExternalDocs() != null && (op.getExternalDocs().getUrl() == null || op.getExternalDocs().getUrl().trim().isEmpty()))
            r.error(ctx + ".externalDocs", "externalDocs.url is missing.",
                    "Provide a URL in 'externalDocs.url'.");

        // Parameters
        if (op.getParameters() != null)
            validateParameterList(r, op.getParameters(), ctx + ".parameters", idx, templateParams);

        // Check all template params are covered (merge path-level + operation-level)
        Set<String> allDeclaredParams = new HashSet<>();
        if (op.getParameters() != null)
            op.getParameters().forEach(p -> { if (p != null && "path".equals(p.getIn())) allDeclaredParams.add(p.getName()); });
        // NOTE: path-level params are validated separately in validatePaths — here we only flag
        // if neither operation nor path-level declares the template param. The caller already
        // validates path-level params, so this is a belt-and-suspenders check for operation scope.
        for (String tp : templateParams) {
            if (!allDeclaredParams.contains(tp))
                r.error(ctx, "Path template parameter '{" + tp + "}' is not declared in the operation's parameters list.",
                        "Add a parameter entry:\n  - name: " + tp + "\n    in: path\n    required: true\n    schema:\n      type: string\n"
                        + "Or declare it at the path-item level.");
        }

        // Request body
        if (op.getRequestBody() != null) {
            validateRequestBody(r, op.getRequestBody(), ctx + ".requestBody", idx);
            // HEAD / OPTIONS / TRACE should not have requestBody
            if ("HEAD".equals(method) || "OPTIONS".equals(method) || "TRACE".equals(method))
                r.warn(ctx, method + " operation has a requestBody. " + method + " should not carry a request body.",
                        "Remove the requestBody from the " + method + " operation.");
        } else if ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method))
            r.info(ctx, method + " operation has no requestBody.", "Consider whether a request body is needed.");

        // HEAD should not define response body content
        if ("HEAD".equals(method) && op.getResponses() != null) {
            op.getResponses().forEach((code, resp) -> {
                if (resp != null && resp.get$ref() == null && resp.getContent() != null && !resp.getContent().isEmpty())
                    r.warn(ctx + ".responses[" + code + "]",
                            "HEAD response '" + code + "' has a body (content). HEAD responses must not include a body.",
                            "Remove the 'content' block from HEAD response '" + code + "'. HEAD returns headers only.");
            });
        }

        // Responses
        validateResponses(r, op.getResponses(), ctx, method, idx);

        // Security
        if (op.getSecurity() != null) {
            for (SecurityRequirement sr : op.getSecurity()) {
                sr.forEach((name, scopes) -> {
                    if (idx.securitySchemes != null && !idx.securitySchemes.isEmpty()
                            && !idx.securitySchemes.contains(name))
                        r.error(ctx + ".security", "Security scheme '" + name + "' referenced in operation is not defined in components/securitySchemes.",
                                "Add the scheme to 'components/securitySchemes' or fix the name.");
                });
            }
        }

        // Callbacks
        if (op.getCallbacks() != null) {
            op.getCallbacks().forEach((cbName, cbOrRef) -> {
                if (cbOrRef.get$ref() == null && cbOrRef.isEmpty())
                    r.warn(ctx + ".callbacks." + cbName, "Callback '" + cbName + "' is empty.",
                            "Define at least one path in the callback.");
                if (cbOrRef.get$ref() == null) {
                    cbOrRef.forEach((cbPath, cbPathItem) -> {
                        if (cbPath != null && !cbPath.contains("{$"))
                            r.warn(ctx + ".callbacks." + cbName + "[" + cbPath + "]",
                                    "Callback path '" + cbPath + "' does not contain a runtime expression '{$...}'.",
                                    "Callback paths typically use runtime expressions like '{$request.body#/callbackUrl}' to resolve the target URL.");
                    });
                }
            });
        }
    }

    // ── Parameters ─────────────────────────────────────────────────────────────
    private static void validateParameterList(ValidationReport r, List<Parameter> params,
                                               String ctx, ComponentIndex idx,
                                               Set<String> templateParams) {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < params.size(); i++) {
            Parameter p = params.get(i);
            if (p == null) { r.error(ctx + "[" + i + "]", "Null parameter entry.", "Remove the null entry."); continue; }
            if (p.get$ref() != null) {
                checkRef(r, ctx + "[" + i + "]", p.get$ref(), idx);
                continue;
            }
            String pctx = ctx + "[" + (p.getName() != null ? p.getName() : i) + "]";

            if (p.getName() == null || p.getName().trim().isEmpty())
                r.error(pctx, "Parameter has no name.", "All parameters must have a 'name' field.");

            String in = p.getIn();
            if (in == null || in.trim().isEmpty()) {
                r.error(pctx, "Parameter '" + p.getName() + "' has no 'in' field.",
                        "Set 'in' to one of: path, query, header, cookie.");
            } else if (!Arrays.asList("path", "query", "header", "cookie").contains(in)) {
                r.error(pctx, "Parameter '" + p.getName() + "' has invalid 'in' value: '" + in + "'.",
                        "Use one of: path, query, header, cookie.");
            } else {
                // Uniqueness: (name, in)
                String key = p.getName() + "::" + in;
                if (!seen.add(key))
                    r.error(pctx, "Duplicate parameter name+in: '" + p.getName() + "' in '" + in + "'.",
                            "Remove the duplicate parameter definition.");

                // path param must be required
                if ("path".equals(in) && !Boolean.TRUE.equals(p.getRequired()))
                    r.error(pctx, "Path parameter '" + p.getName() + "' must have 'required: true'.",
                            "Add 'required: true' to the path parameter.");

                // path param must exist in template
                if ("path".equals(in) && p.getName() != null && !templateParams.contains(p.getName()))
                    r.warn(pctx, "Path parameter '" + p.getName() + "' declared but not present in path template.",
                            "Add '{" + p.getName() + "}' to the path template or remove this parameter.");

                // header reserved names
                if ("header".equals(in) && p.getName() != null) {
                    String hname = p.getName().toLowerCase();
                    if (Arrays.asList("accept", "content-type", "authorization").contains(hname))
                        r.warn(pctx, "Header parameter '" + p.getName() + "' should not be in 'parameters' — it is a reserved header.",
                                "Remove this parameter. Use 'requestBody' for Content-Type and 'securitySchemes' for Authorization.");
                }
            }

            // Schema
            if (p.getSchema() == null && p.getContent() == null)
                r.error(pctx, "Parameter '" + safe(p.getName()) + "' has neither schema nor content.",
                        "Add a 'schema' or 'content' entry to the parameter.");
            if (p.getSchema() != null && p.getContent() != null)
                r.error(pctx, "Parameter '" + safe(p.getName()) + "' has both 'schema' and 'content' — they are mutually exclusive.",
                        "Use either 'schema' or 'content', not both.");
            if (p.getContent() != null && p.getContent().size() != 1)
                r.error(pctx, "Parameter '" + safe(p.getName()) + "' content map has " + p.getContent().size()
                        + " entries — OAS requires exactly one.",
                        "The 'content' map in a parameter must contain exactly one media type entry.");
            if (p.getSchema() != null)
                validateSchema(r, p.getSchema(), pctx + ".schema", idx, 0);

            // Style/explode compatibility
            if (p.getStyle() != null && p.getIn() != null) {
                validateParameterStyle(r, p, pctx);
            }

            // Description
            if (p.getDescription() == null || p.getDescription().trim().isEmpty())
                r.info(pctx, "Parameter '" + safe(p.getName()) + "' has no description.",
                        "Add a description explaining the parameter's purpose and valid values.");

            // Example vs Examples
            if (p.getExample() != null && p.getExamples() != null && !p.getExamples().isEmpty())
                r.warn(pctx, "Parameter has both 'example' and 'examples' — they are mutually exclusive.",
                        "Use either 'example' (single) or 'examples' (named map), not both.");
        }
    }

    private static void validateParameterStyle(ValidationReport r, Parameter p, String ctx) {
        String in = p.getIn(), style = p.getStyle() != null ? p.getStyle().toString() : "";
        Map<String, List<String>> allowed = new HashMap<>();
        allowed.put("path",   Arrays.asList("simple", "label", "matrix"));
        allowed.put("query",  Arrays.asList("form", "spaceDelimited", "pipeDelimited", "deepObject"));
        allowed.put("header", Collections.singletonList("simple"));
        allowed.put("cookie", Collections.singletonList("form"));
        List<String> validStyles = allowed.get(in);
        if (validStyles != null && !style.isEmpty() && !validStyles.contains(style))
            r.error(ctx, "Parameter style '" + style + "' is not valid for 'in: " + in + "'.",
                    "Valid styles for 'in: " + in + "': " + validStyles + ".");
    }

    // ── Request Body ───────────────────────────────────────────────────────────
    private static void validateRequestBody(ValidationReport r, RequestBody rb, String ctx, ComponentIndex idx) {
        if (rb.get$ref() != null) { checkRef(r, ctx, rb.get$ref(), idx); return; }

        if (rb.getContent() == null || rb.getContent().isEmpty()) {
            r.error(ctx, "requestBody has no content map.",
                    "Add at least one media type:\nrequestBody:\n  content:\n    application/json:\n      schema:\n        $ref: '#/components/schemas/MyBody'");
            return;
        }
        rb.getContent().forEach((mt, media) -> {
            String mctx = ctx + ".content[" + mt + "]";
            validateMediaType(r, mt, mctx);
            if (media.getSchema() == null)
                r.warn(mctx, "Media type '" + mt + "' has no schema.",
                        "Add a schema to describe the request body structure.");
            else
                validateSchema(r, media.getSchema(), mctx + ".schema", idx, 0);
            // Encoding
            if (media.getEncoding() != null && !mt.contains("multipart") && !mt.contains("form-urlencoded"))
                r.warn(mctx, "'encoding' is only meaningful for multipart and form-urlencoded media types.",
                        "Remove 'encoding' or change the media type to multipart/form-data or application/x-www-form-urlencoded.");
            // Validate encoding entries reference valid properties
            if (media.getEncoding() != null && media.getSchema() != null) {
                Schema<?> bodySchema = media.getSchema();
                // If schema has $ref, we can't resolve here (already validated by ref integrity)
                if (bodySchema.get$ref() == null && bodySchema.getProperties() != null) {
                    media.getEncoding().forEach((encField, enc) -> {
                        if (!bodySchema.getProperties().containsKey(encField))
                            r.warn(mctx + ".encoding[" + encField + "]",
                                    "Encoding field '" + encField + "' does not match any property in the schema.",
                                    "Ensure encoding keys reference properties defined in the schema.");
                        if (enc.getContentType() != null && !enc.getContentType().contains("/"))
                            r.warn(mctx + ".encoding[" + encField + "].contentType",
                                    "Content-type '" + enc.getContentType() + "' is not a valid MIME type.",
                                    "Use a valid MIME type like 'application/json'.");
                        // Encoding style validation
                        if (enc.getStyle() != null) {
                            String encStyle = enc.getStyle().toString();
                            if (!Arrays.asList("form", "spaceDelimited", "pipeDelimited", "deepObject").contains(encStyle))
                                r.error(mctx + ".encoding[" + encField + "].style",
                                        "Encoding style '" + encStyle + "' is not valid.",
                                        "Use one of: form, spaceDelimited, pipeDelimited, deepObject.");
                        }
                    });
                }
            }
            validateExamplesBlock(r, media, mctx, idx);
        });
    }

    // ── Responses ──────────────────────────────────────────────────────────────
    private static void validateResponses(ValidationReport r, ApiResponses responses, String ctx, String method, ComponentIndex idx) {
        if (responses == null || responses.isEmpty()) {
            r.error(ctx + ".responses", "Operation has no responses defined.",
                    "Add at least a 2xx and an error response:\nresponses:\n  '200':\n    description: Success\n  '400':\n    description: Bad request");
            return;
        }

        boolean has2xx = false, has4xx = false;
        for (Map.Entry<String, ApiResponse> entry : responses.entrySet()) {
            String code  = entry.getKey();
            ApiResponse  resp = entry.getValue();
            String rctx  = ctx + ".responses[" + code + "]";

            // Validate code
            if (!"default".equals(code)) {
                // OAS supports wildcard range codes: 1XX, 2XX, 3XX, 4XX, 5XX
                if (code.matches("[1-5]XX")) {
                    if (code.equals("2XX")) has2xx = true;
                    if (code.equals("4XX")) has4xx = true;
                    r.info(rctx, "Wildcard response range '" + code + "' used.",
                            "Wildcard ranges are valid OAS but some tools may not support them. "
                            + "Consider adding specific status codes for better documentation.");
                } else {
                    try {
                        int codeInt = Integer.parseInt(code);
                        if (codeInt < 100 || codeInt > 599)
                            r.error(rctx, "HTTP status code " + code + " is outside valid range 100-599.",
                                    "Use a valid HTTP status code.");
                        if (codeInt >= 200 && codeInt < 300) has2xx = true;
                        if (codeInt >= 400 && codeInt < 500) has4xx = true;
                    } catch (NumberFormatException e) {
                        r.error(rctx, "Response key '" + code + "' is not a valid HTTP status code, wildcard range (e.g. 2XX), or 'default'.",
                                "Use numeric HTTP codes (e.g. '200', '404'), range wildcards (e.g. '2XX'), or the literal 'default'.");
                    }
                }
            }

            if (resp == null) { r.error(rctx, "Response entry is null.", "Provide a response object."); continue; }
            if (resp.get$ref() != null) { checkRef(r, rctx, resp.get$ref(), idx); continue; }

            // Description required
            if (resp.getDescription() == null || resp.getDescription().trim().isEmpty())
                r.error(rctx, "Response has no description.",
                        "Add a description: 'description: Successfully created the resource.'");

            // 204 / 304 should not have a body
            if (("204".equals(code) || "304".equals(code)) && resp.getContent() != null && !resp.getContent().isEmpty())
                r.error(rctx, "Response " + code + " must not have a body (content).",
                        "Remove the 'content' block from the " + code + " response.");

            // 204 DELETE — body
            if ("204".equals(code) && "DELETE".equals(method))
                r.info(rctx, "204 No Content for DELETE — correct. Ensure Karate asserts 'match response == \"\"'.", "No action needed.");

            // Content validation
            if (resp.getContent() != null) {
                resp.getContent().forEach((mt, media) -> {
                    String mctx = rctx + ".content[" + mt + "]";
                    validateMediaType(r, mt, mctx);
                    if (media.getSchema() == null)
                        r.warn(mctx, "Response media type '" + mt + "' has no schema.",
                                "Define a schema for the response body.");
                    else
                        validateSchema(r, media.getSchema(), mctx + ".schema", idx, 0);
                    // Validate examples block
                    validateExamplesBlock(r, media, mctx, idx);
                    // Encoding validation (multipart / form-urlencoded responses are unusual)
                    if (media.getEncoding() != null && !mt.contains("multipart") && !mt.contains("form-urlencoded"))
                        r.info(mctx, "'encoding' on a non-multipart/form response media type is unusual.",
                                "Encoding is typically only used with multipart/form-data or x-www-form-urlencoded.");
                });
                // Warn if multiple media types have divergent schemas
                if (resp.getContent().size() > 1) {
                    Set<String> schemaSignatures = new HashSet<>();
                    for (Map.Entry<String, MediaType> mtEntry : resp.getContent().entrySet()) {
                        MediaType media = mtEntry.getValue();
                        if (media.getSchema() != null) {
                            Schema<?> s = media.getSchema();
                            String sig = s.get$ref() != null ? s.get$ref()
                                    : (s.getType() != null ? s.getType() : "unknown");
                            schemaSignatures.add(sig);
                        } else {
                            schemaSignatures.add("(no-schema)");
                        }
                    }
                    if (schemaSignatures.size() > 1)
                        r.warn(rctx, "Response has " + resp.getContent().size()
                                + " media types with divergent schemas: " + schemaSignatures + ".",
                                "Ensure all media types intentionally use different schemas. "
                                + "Typically, a response returns the same structure in different formats (JSON, XML).");
                }
            }

            // Response headers
            if (resp.getHeaders() != null) {
                resp.getHeaders().forEach((hName, hRef) -> {
                    if (hRef.get$ref() != null) {
                        checkRef(r, rctx + ".headers[" + hName + "]", hRef.get$ref(), idx);
                    } else {
                        if (hRef.getSchema() == null)
                            r.warn(rctx + ".headers[" + hName + "]", "Response header '" + hName + "' has no schema.",
                                    "Add a schema to the response header definition.");
                    }
                });
            }

            // Links
            if (resp.getLinks() != null) {
                resp.getLinks().forEach((lName, link) -> {
                    if (link.get$ref() == null && link.getOperationId() == null && link.getOperationRef() == null)
                        r.warn(rctx + ".links[" + lName + "]", "Link '" + lName + "' has neither operationId nor operationRef.",
                                "Specify 'operationId' or 'operationRef' in the link.");
                });
            }
        }

        if (!has2xx)
            r.error(ctx + ".responses", "No 2xx success response defined.",
                    "Add at least one 2xx response, e.g. '200' or '201'.");
        if (!has4xx && !"GET".equals(method))
            r.info(ctx + ".responses", "No 4xx client error response defined.",
                    "Consider adding '400 Bad Request', '404 Not Found', '422 Unprocessable Entity' etc.");

        // POST 201 should have Location header
        if ("POST".equals(method) && responses.containsKey("201")) {
            ApiResponse resp201 = responses.get("201");
            if (resp201 != null && resp201.get$ref() == null
                    && (resp201.getHeaders() == null || !resp201.getHeaders().containsKey("Location")))
                r.info(ctx + ".responses[201]", "POST 201 Created response has no 'Location' header defined.",
                        "Best practice: include a 'Location' header pointing to the newly created resource URL.");
        }

        // 3xx redirects should have Location header
        for (String code : responses.keySet()) {
            if (code.matches("30[1278]")) {
                ApiResponse respRedir = responses.get(code);
                if (respRedir != null && respRedir.get$ref() == null
                        && (respRedir.getHeaders() == null || !respRedir.getHeaders().containsKey("Location")))
                    r.warn(ctx + ".responses[" + code + "]", code + " redirect response has no 'Location' header defined.",
                            "Redirect responses (301/302/307/308) must include a 'Location' header with the target URL.");
            }
        }
    }

    // ── Media Type ─────────────────────────────────────────────────────────────
    private static void validateMediaType(ValidationReport r, String mt, String ctx) {
        if (mt == null || mt.trim().isEmpty()) {
            r.error(ctx, "Empty media type key.", "Provide a valid MIME type (e.g. 'application/json').");
            return;
        }
        if (!mt.contains("/"))
            r.error(ctx, "Media type '" + mt + "' is not a valid MIME type (must contain '/').",
                    "Use a valid MIME type such as 'application/json', 'text/plain', 'multipart/form-data'.");
        if (mt.equals("application/json;charset=utf-8") || mt.contains("charset="))
            r.info(ctx, "Media type '" + mt + "' includes charset. OAS recommends omitting charset.",
                    "Use 'application/json' instead of 'application/json;charset=utf-8'.");
    }

    private static void validateExamplesBlock(ValidationReport r, MediaType media, String ctx, ComponentIndex idx) {
        if (media.getExample() != null && media.getExamples() != null && !media.getExamples().isEmpty())
            r.error(ctx, "'example' and 'examples' are mutually exclusive.",
                    "Use either 'example' (single value) or 'examples' (named map), not both.");
        if (media.getExamples() != null) {
            media.getExamples().forEach((name, ex) -> {
                if (ex.get$ref() != null) { checkRef(r, ctx + ".examples[" + name + "]", ex.get$ref(), idx); return; }
                if (ex.getValue() == null && ex.getExternalValue() == null)
                    r.warn(ctx + ".examples[" + name + "]", "Example '" + name + "' has neither value nor externalValue.",
                            "Add 'value:' or 'externalValue:' to the example.");
                if (ex.getValue() != null && ex.getExternalValue() != null)
                    r.error(ctx + ".examples[" + name + "]", "'value' and 'externalValue' are mutually exclusive.",
                            "Use either 'value' or 'externalValue', not both.");
            });
        }
    }

    // =========================================================================
    // LAYER 7 — COMPONENTS
    // =========================================================================
    private static void validateComponents(ValidationReport r, OpenAPI api, ComponentIndex idx) {
        Components c = api.getComponents();
        if (c == null) {
            r.info("COMPONENTS", "No 'components' block defined.", "Consider defining reusable schemas, responses, and parameters under 'components'.");
            return;
        }

        // Schemas
        if (c.getSchemas() != null) {
            r.info("COMPONENTS/schemas", "Found " + c.getSchemas().size() + " schema(s).", "See schema validation details below.");
            c.getSchemas().forEach((name, schema) -> {
                validateComponentName(r, "schemas", name);
                validateSchema(r, schema, "components/schemas[" + name + "]", idx, 0);
            });
        }

        // Responses
        if (c.getResponses() != null) {
            r.info("COMPONENTS/responses", "Found " + c.getResponses().size() + " response(s).", "—");
            c.getResponses().forEach((name, resp) -> {
                validateComponentName(r, "responses", name);
                if (resp.get$ref() == null) {
                    if (resp.getDescription() == null || resp.getDescription().trim().isEmpty())
                        r.error("COMPONENTS/responses[" + name + "]", "Reusable response has no description.",
                                "Add a description to the reusable response.");
                    if (resp.getContent() != null)
                        resp.getContent().forEach((mt, media) -> {
                            if (media.getSchema() == null)
                                r.warn("COMPONENTS/responses[" + name + "].content[" + mt + "]", "Media type has no schema.",
                                        "Add a schema to describe the response body.");
                        });
                }
            });
        }

        // Parameters
        if (c.getParameters() != null) {
            r.info("COMPONENTS/parameters", "Found " + c.getParameters().size() + " parameter(s).", "—");
            c.getParameters().forEach((name, param) -> {
                validateComponentName(r, "parameters", name);
                if (param.get$ref() == null)
                    validateParameterList(r, Collections.singletonList(param),
                            "COMPONENTS/parameters[" + name + "]", idx, Collections.emptySet());
            });
        }

        // Examples
        if (c.getExamples() != null) {
            r.info("COMPONENTS/examples", "Found " + c.getExamples().size() + " example(s).", "—");
            c.getExamples().forEach((name, ex) -> {
                validateComponentName(r, "examples", name);
                if (ex.get$ref() == null) {
                    if (ex.getValue() == null && ex.getExternalValue() == null)
                        r.warn("COMPONENTS/examples[" + name + "]", "Example has neither 'value' nor 'externalValue'.",
                                "Add 'value:' or 'externalValue:' to the example.");
                    if (ex.getValue() != null && ex.getExternalValue() != null)
                        r.error("COMPONENTS/examples[" + name + "]", "'value' and 'externalValue' are mutually exclusive.",
                                "Use either 'value' or 'externalValue', not both.");
                }
            });
        }

        // RequestBodies
        if (c.getRequestBodies() != null) {
            r.info("COMPONENTS/requestBodies", "Found " + c.getRequestBodies().size() + " requestBody(ies).", "—");
            c.getRequestBodies().forEach((name, rb) -> {
                validateComponentName(r, "requestBodies", name);
                if (rb.get$ref() == null)
                    validateRequestBody(r, rb, "COMPONENTS/requestBodies[" + name + "]", idx);
            });
        }

        // Headers
        if (c.getHeaders() != null) {
            r.info("COMPONENTS/headers", "Found " + c.getHeaders().size() + " header(s).", "—");
            c.getHeaders().forEach((name, hdr) -> {
                validateComponentName(r, "headers", name);
                if (hdr.get$ref() == null) {
                    if (hdr.getSchema() == null)
                        r.warn("COMPONENTS/headers[" + name + "]", "Header '" + name + "' has no schema.",
                                "Add a schema to the header.");
                    else
                        validateSchema(r, hdr.getSchema(), "COMPONENTS/headers[" + name + "].schema", idx, 0);
                }
            });
        }

        // SecuritySchemes
        if (c.getSecuritySchemes() != null) {
            r.info("COMPONENTS/securitySchemes", "Found " + c.getSecuritySchemes().size() + " security scheme(s).", "—");
            c.getSecuritySchemes().forEach((name, ss) ->
                    validateSecurityScheme(r, ss, "COMPONENTS/securitySchemes[" + name + "]"));
        }

        // Links
        if (c.getLinks() != null) {
            r.info("COMPONENTS/links", "Found " + c.getLinks().size() + " link(s).", "—");
            c.getLinks().forEach((name, link) -> {
                validateComponentName(r, "links", name);
                if (link.get$ref() == null) {
                    if (link.getOperationId() == null && link.getOperationRef() == null)
                        r.warn("COMPONENTS/links[" + name + "]", "Link has neither operationId nor operationRef.",
                                "Specify 'operationId' or 'operationRef'.");
                }
            });
        }

        // Callbacks
        if (c.getCallbacks() != null) {
            r.info("COMPONENTS/callbacks", "Found " + c.getCallbacks().size() + " callback(s).", "—");
            c.getCallbacks().forEach((name, cb) -> {
                validateComponentName(r, "callbacks", name);
                if (cb.get$ref() == null && cb.isEmpty())
                    r.warn("COMPONENTS/callbacks[" + name + "]", "Callback '" + name + "' is empty.",
                            "Define at least one path expression in the callback.");
                if (cb.get$ref() == null) {
                    cb.forEach((cbPath, cbPathItem) -> {
                        if (cbPath != null && !cbPath.contains("{$"))
                            r.warn("COMPONENTS/callbacks[" + name + "][" + cbPath + "]",
                                    "Callback path '" + cbPath + "' does not contain a runtime expression '{$...}'.",
                                    "Callback paths typically use runtime expressions like '{$request.body#/callbackUrl}'.");
                    });
                }
            });
        }
    }

    private static void validateComponentName(ValidationReport r, String section, String name) {
        if (name == null || name.trim().isEmpty()) {
            r.error("COMPONENTS/" + section, "Component name is null or empty.",
                    "All component names must be non-empty strings.");
            return;
        }
        if (!name.matches("[a-zA-Z0-9._-]+"))
            r.warn("COMPONENTS/" + section + "[" + name + "]",
                    "Component name '" + name + "' contains characters outside [a-zA-Z0-9._-].",
                    "Use only alphanumeric characters, dots, underscores, or hyphens in component names.");
    }

    // ── Security Schemes ───────────────────────────────────────────────────────
    private static void validateSecurityScheme(ValidationReport r, SecurityScheme ss, String ctx) {
        if (ss.get$ref() != null) return;
        if (ss.getType() == null) {
            r.error(ctx, "Security scheme has no 'type'.",
                    "Set 'type' to one of: apiKey, http, oauth2, openIdConnect, mutualTLS.");
            return;
        }
        String type = ss.getType().toString();
        switch (type) {
            case "apiKey":
                if (ss.getName() == null || ss.getName().trim().isEmpty())
                    r.error(ctx, "apiKey scheme missing 'name'.", "Add 'name: X-API-Key' (or your key name).");
                if (ss.getIn() == null)
                    r.error(ctx, "apiKey scheme missing 'in'.", "Set 'in' to 'header', 'query', or 'cookie'.");
                break;
            case "http":
                if (ss.getScheme() == null || ss.getScheme().trim().isEmpty())
                    r.error(ctx, "http scheme missing 'scheme'.", "Set 'scheme: bearer' or 'scheme: basic'.");
                else if ("bearer".equalsIgnoreCase(ss.getScheme()) && ss.getBearerFormat() == null)
                    r.info(ctx, "Bearer scheme has no 'bearerFormat'.", "Consider adding 'bearerFormat: JWT'.");
                break;
            case "oauth2":
                if (ss.getFlows() == null) {
                    r.error(ctx, "oauth2 scheme has no 'flows' block.", "Define at least one OAuth2 flow.");
                } else {
                    validateOAuthFlows(r, ss.getFlows(), ctx);
                }
                break;
            case "openIdConnect":
                if (ss.getOpenIdConnectUrl() == null || ss.getOpenIdConnectUrl().trim().isEmpty())
                    r.error(ctx, "openIdConnect scheme missing 'openIdConnectUrl'.",
                            "Add the OIDC discovery URL: 'openIdConnectUrl: https://auth.example.com/.well-known/openid-configuration'");
                break;
            case "mutualTLS":
                r.info(ctx, "mutualTLS scheme detected.", "Ensure client certificate configuration in karate-config.js.");
                break;
            default:
                r.error(ctx, "Unknown security scheme type: '" + type + "'.",
                        "Use one of: apiKey, http, oauth2, openIdConnect, mutualTLS.");
        }
    }

    private static void validateOAuthFlows(ValidationReport r, OAuthFlows flows, String ctx) {
        if (flows.getImplicit() != null) {
            r.warn(ctx + ".flows.implicit", "Implicit flow is deprecated (OAuth 2.0 Security Best Practices).",
                    "Migrate to authorizationCode flow with PKCE.");
            if (flows.getImplicit().getAuthorizationUrl() == null)
                r.error(ctx + ".flows.implicit", "Implicit flow missing 'authorizationUrl'.", "Add 'authorizationUrl'.");
        }
        if (flows.getPassword() != null) {
            r.warn(ctx + ".flows.password", "Resource Owner Password Credentials flow is deprecated.",
                    "Use client_credentials or authorizationCode + PKCE instead.");
        }
        OAuthFlow cc = flows.getClientCredentials();
        if (cc != null) {
            if (cc.getTokenUrl() == null || cc.getTokenUrl().trim().isEmpty())
                r.error(ctx + ".flows.clientCredentials", "clientCredentials flow missing 'tokenUrl'.", "Add 'tokenUrl'.");
            if (cc.getScopes() == null || cc.getScopes().isEmpty())
                r.warn(ctx + ".flows.clientCredentials", "No scopes defined for clientCredentials flow.",
                        "Define scopes even if empty: 'scopes: {}'.");
        }
        OAuthFlow ac = flows.getAuthorizationCode();
        if (ac != null) {
            if (ac.getAuthorizationUrl() == null)
                r.error(ctx + ".flows.authorizationCode", "authorizationCode flow missing 'authorizationUrl'.", "Add 'authorizationUrl'.");
            if (ac.getTokenUrl() == null)
                r.error(ctx + ".flows.authorizationCode", "authorizationCode flow missing 'tokenUrl'.", "Add 'tokenUrl'.");
        }
    }

    // =========================================================================
    // LAYER 8 — SECURITY (global)
    // =========================================================================
    private static void validateSecurity(ValidationReport r, OpenAPI api, ComponentIndex idx) {
        if (api.getSecurity() == null || api.getSecurity().isEmpty()) {
            r.info("SECURITY", "No global security requirement defined.",
                    "Consider adding a global security requirement, or explicitly set 'security: []' on public operations.");
            return;
        }
        for (SecurityRequirement sr : api.getSecurity()) {
            sr.forEach((name, scopes) -> {
                if (idx.securitySchemes != null && !idx.securitySchemes.contains(name))
                    r.error("SECURITY", "Global security scheme '" + name + "' is not defined in components/securitySchemes.",
                            "Add the scheme to 'components/securitySchemes' or fix the name.");
            });
        }
    }

    // =========================================================================
    // LAYER 9 — DEEP SCHEMA VALIDATION
    // =========================================================================
    private static void validateSchema(ValidationReport r, Schema<?> schema, String ctx,
                                        ComponentIndex idx, int depth) {
        if (schema == null || depth > MAX_DEPTH) return;

        // $ref
        if (schema.get$ref() != null) {
            checkRef(r, ctx, schema.get$ref(), idx);
            return;
        }

        // type resolution
        String type = schema.getType();
        // OAS 3.1: type can be a list — check via reflection
        if (type == null) {
            try {
                java.lang.reflect.Method getTypes = schema.getClass().getMethod("getTypes");
                Object types = getTypes.invoke(schema);
                if (types instanceof Set && !((Set<?>) types).isEmpty()) {
                    for (Object t : (Set<?>) types) {
                        if (!Arrays.asList("string", "integer", "number", "boolean",
                                "object", "array", "null").contains(String.valueOf(t)))
                            r.error(ctx, "OAS 3.1 type array contains unknown type '" + t + "'.",
                                    "Use one of: string, integer, number, boolean, object, array, null.");
                    }
                }
            } catch (Exception ignored) {}
        }

        // Known type check
        if (type != null && !Arrays.asList("string", "integer", "number", "boolean",
                "object", "array", "null").contains(type))
            r.error(ctx, "Unknown schema type: '" + type + "'.",
                    "Use one of: string, integer, number, boolean, object, array, null.");

        // Format check
        String fmt = schema.getFormat();
        if (fmt != null && !fmt.isEmpty() && !KNOWN_FORMATS.contains(fmt.toLowerCase())
                && !fmt.startsWith("x-"))
            r.info(ctx, "Non-standard format '" + fmt + "'. Tooling may not support it.",
                    "Use a standard OAS format or prefix with 'x-' for vendor-specific formats.");

        // Type + format coherence
        if (type != null && fmt != null) {
            if ("string".equals(type) && Arrays.asList("int32", "int64", "float", "double").contains(fmt))
                r.error(ctx, "Type 'string' with numeric format '" + fmt + "' is inconsistent.",
                        "Use 'type: integer' with 'format: int32/int64' or 'type: number' with 'format: float/double'.");
            if ("integer".equals(type) && !Arrays.asList("int32", "int64").contains(fmt))
                r.warn(ctx, "Type 'integer' with format '" + fmt + "' is unusual.",
                        "Standard formats for integer are 'int32' and 'int64'.");
        }

        // Enum validation
        if (schema.getEnum() != null && !schema.getEnum().isEmpty()) {
            boolean hasNull = false;
            Set<Object> uniqueEnumValues = new HashSet<>();
            for (Object v : schema.getEnum()) {
                if (v == null) { hasNull = true; continue; }
                if (!uniqueEnumValues.add(v))
                    r.warn(ctx, "Duplicate enum value: '" + v + "'.",
                            "Remove the duplicate value from the enum list.");
            }
            if (hasNull)
                r.warn(ctx, "Enum contains null value. Use 'nullable: true' + 'nullable' in enum if null is intentional.",
                        "If null is allowed, add 'nullable: true' and include null in the enum.");
            if (type != null) {
                for (Object val : schema.getEnum()) {
                    if (val == null) continue;
                    if ("integer".equals(type) && !(val instanceof Integer) && !(val instanceof Long))
                        r.warn(ctx, "Enum value '" + val + "' is not an integer (type=integer).",
                                "Ensure all enum values are integers.");
                    if ("number".equals(type) && !(val instanceof Number))
                        r.warn(ctx, "Enum value '" + val + "' is not a number (type=number).",
                                "Ensure all enum values are numbers.");
                    if ("boolean".equals(type) && !(val instanceof Boolean))
                        r.warn(ctx, "Enum value '" + val + "' is not a boolean.",
                                "Ensure all enum values are true or false.");
                }
            }
        }

        // String constraints
        if ("string".equals(type) || type == null) {
            if (schema.getMinLength() != null && schema.getMinLength() < 0)
                r.error(ctx, "minLength cannot be negative.", "Set minLength >= 0.");
            if (schema.getMaxLength() != null && schema.getMaxLength() < 0)
                r.error(ctx, "maxLength cannot be negative.", "Set maxLength >= 0.");
            if (schema.getMinLength() != null && schema.getMaxLength() != null
                    && schema.getMinLength() > schema.getMaxLength())
                r.error(ctx, "minLength (" + schema.getMinLength() + ") > maxLength (" + schema.getMaxLength() + ").",
                        "Ensure minLength <= maxLength.");
            if (schema.getPattern() != null) {
                try { java.util.regex.Pattern.compile(schema.getPattern()); }
                catch (java.util.regex.PatternSyntaxException e) {
                    r.error(ctx, "Invalid regex pattern '" + schema.getPattern() + "': " + e.getMessage(),
                            "Fix the regex syntax. Test at https://regex101.com");
                }
            }
        }

        // Numeric constraints
        if ("integer".equals(type) || "number".equals(type)) {
            if (schema.getMinimum() != null && schema.getMaximum() != null
                    && schema.getMinimum().compareTo(schema.getMaximum()) > 0)
                r.error(ctx, "minimum (" + schema.getMinimum() + ") > maximum (" + schema.getMaximum() + ").",
                        "Ensure minimum <= maximum.");
            if (schema.getMultipleOf() != null && schema.getMultipleOf().doubleValue() <= 0)
                r.error(ctx, "multipleOf must be a positive number.", "Set multipleOf > 0.");
            // exclusiveMinimum / exclusiveMaximum (OAS 3.0 boolean; OAS 3.1 numeric via extensions/reflection)
            if (schema.getExclusiveMinimum() != null && schema.getExclusiveMinimum()
                    && schema.getMinimum() != null && schema.getMaximum() != null
                    && schema.getMinimum().compareTo(schema.getMaximum()) == 0)
                r.error(ctx, "exclusiveMinimum: true with minimum == maximum (" + schema.getMinimum()
                        + ") — no value can satisfy this constraint.",
                        "Adjust minimum/maximum so that at least one valid value exists.");
            if (schema.getExclusiveMaximum() != null && schema.getExclusiveMaximum()
                    && schema.getMinimum() != null && schema.getMaximum() != null
                    && schema.getMinimum().compareTo(schema.getMaximum()) == 0)
                r.error(ctx, "exclusiveMaximum: true with minimum == maximum (" + schema.getMaximum()
                        + ") — no value can satisfy this constraint.",
                        "Adjust minimum/maximum so that at least one valid value exists.");
        }

        // Array constraints
        if ("array".equals(type) || schema.getItems() != null) {
            if (schema.getItems() == null)
                r.error(ctx, "Array schema missing 'items'.",
                        "Add 'items:' to define the type of array elements.");
            else
                validateSchema(r, schema.getItems(), ctx + ".items", idx, depth + 1);
            if (schema.getMinItems() != null && schema.getMinItems() < 0)
                r.error(ctx, "minItems cannot be negative.", "Set minItems >= 0.");
            if (schema.getMaxItems() != null && schema.getMaxItems() < 0)
                r.error(ctx, "maxItems cannot be negative.", "Set maxItems >= 0.");
            if (schema.getMinItems() != null && schema.getMaxItems() != null
                    && schema.getMinItems() > schema.getMaxItems())
                r.error(ctx, "minItems (" + schema.getMinItems() + ") > maxItems (" + schema.getMaxItems() + ").",
                        "Ensure minItems <= maxItems.");
            if (Boolean.TRUE.equals(schema.getUniqueItems()))
                r.info(ctx, "uniqueItems: true — ensure your implementation enforces uniqueness.", "No action needed if intentional.");
        }

        // Object constraints
        if ("object".equals(type) || schema.getProperties() != null) {
            if (schema.getMinProperties() != null && schema.getMinProperties() < 0)
                r.error(ctx, "minProperties cannot be negative.", "Set minProperties >= 0.");
            if (schema.getMaxProperties() != null && schema.getMaxProperties() < 0)
                r.error(ctx, "maxProperties cannot be negative.", "Set maxProperties >= 0.");
            if (schema.getMinProperties() != null && schema.getMaxProperties() != null
                    && schema.getMinProperties() > schema.getMaxProperties())
                r.error(ctx, "minProperties > maxProperties.", "Ensure minProperties <= maxProperties.");
            // maxProperties < required.size() → impossible to satisfy
            if (schema.getMaxProperties() != null && schema.getRequired() != null
                    && schema.getMaxProperties() < schema.getRequired().size())
                r.error(ctx, "maxProperties (" + schema.getMaxProperties() + ") < required fields count ("
                        + schema.getRequired().size() + ") — impossible to satisfy.",
                        "Increase maxProperties or reduce the number of required fields.");

            // additionalProperties: false + properties
            if (schema.getAdditionalProperties() instanceof Boolean
                    && Boolean.FALSE.equals(schema.getAdditionalProperties())
                    && (schema.getProperties() == null || schema.getProperties().isEmpty()))
                r.warn(ctx, "additionalProperties: false with no properties — schema accepts no properties at all.",
                        "Add 'properties' or change additionalProperties.");

            // Properties
            if (schema.getProperties() != null) {
                // required fields check
                if (schema.getRequired() != null) {
                    // Empty required array
                    if (schema.getRequired().isEmpty())
                        r.warn(ctx, "'required' array is present but empty — has no effect.",
                                "Remove the empty 'required' array or add field names.");
                    // Duplicate required entries
                    Set<String> seenRequired = new HashSet<>();
                    for (String req : schema.getRequired()) {
                        if (req != null && !seenRequired.add(req))
                            r.warn(ctx, "Duplicate entry '" + req + "' in 'required' array.",
                                    "Remove the duplicate entry from 'required'.");
                    }
                    for (String req : schema.getRequired()) {
                        if (!schema.getProperties().containsKey(req))
                            r.error(ctx, "Required field '" + req + "' is listed in 'required' but not defined in 'properties'.",
                                    "Add the property '" + req + "' to 'properties' or remove it from 'required'.");
                    }
                }
                schema.getProperties().forEach((propName, propSchema) ->
                        validateSchema(r, propSchema, ctx + ".properties." + propName, idx, depth + 1));
            }

            if (schema.getAdditionalProperties() instanceof Schema) {
                Schema<?> addPropSchema = (Schema<?>) schema.getAdditionalProperties();
                validateSchema(r, addPropSchema, ctx + ".additionalProperties", idx, depth + 1);
                // Warn if additionalProperties schema has no type, no $ref, and no composition keywords
                if (addPropSchema.get$ref() == null && addPropSchema.getType() == null
                        && addPropSchema.getAllOf() == null && addPropSchema.getOneOf() == null
                        && addPropSchema.getAnyOf() == null && addPropSchema.getProperties() == null)
                    r.warn(ctx + ".additionalProperties",
                            "additionalProperties schema has no type, $ref, or composition keywords — effectively accepts any value.",
                            "Add a 'type' or '$ref' to the additionalProperties schema to constrain allowed values.");
            }
        }

        // Discriminator
        if (schema.getDiscriminator() != null) {
            String propName = schema.getDiscriminator().getPropertyName();
            if (propName == null || propName.trim().isEmpty())
                r.error(ctx + ".discriminator", "Discriminator missing 'propertyName'.",
                        "Set 'propertyName' to the field used to distinguish variants.");
            else if (schema.getProperties() != null && !schema.getProperties().containsKey(propName)
                    && schema.getAllOf() == null && schema.getOneOf() == null && schema.getAnyOf() == null)
                r.warn(ctx + ".discriminator", "Discriminator propertyName '" + propName + "' not found in 'properties'.",
                        "Ensure the discriminator property is defined in the schema's properties.");
            // Mapping refs
            if (schema.getDiscriminator().getMapping() != null) {
                schema.getDiscriminator().getMapping().forEach((variant, ref) -> {
                    if (ref.startsWith("#/")) checkRef(r, ctx + ".discriminator.mapping." + variant, ref, idx);
                });
                // Check mapping completeness against oneOf/anyOf
                int variantCount = 0;
                if (schema.getOneOf() != null) variantCount = schema.getOneOf().size();
                else if (schema.getAnyOf() != null) variantCount = schema.getAnyOf().size();
                if (variantCount > 0 && schema.getDiscriminator().getMapping().size() < variantCount)
                    r.warn(ctx + ".discriminator.mapping",
                            "Discriminator mapping has " + schema.getDiscriminator().getMapping().size()
                            + " entries but there are " + variantCount + " oneOf/anyOf variants.",
                            "Add mapping entries for all variants to ensure explicit variant selection.");
            } else if ((schema.getOneOf() != null && schema.getOneOf().size() > 1)
                    || (schema.getAnyOf() != null && schema.getAnyOf().size() > 1)) {
                r.info(ctx + ".discriminator", "Discriminator has no 'mapping'. "
                        + "Variant selection relies on schema names derived from $ref.",
                        "Consider adding explicit 'mapping' for clarity and robustness.");
            }
        }

        // readOnly + writeOnly mutual exclusion
        if (Boolean.TRUE.equals(schema.getReadOnly()) && Boolean.TRUE.equals(schema.getWriteOnly()))
            r.error(ctx, "Schema cannot be both 'readOnly' and 'writeOnly'.",
                    "Remove one of 'readOnly' or 'writeOnly'.");

        // Composition keywords
        if (schema.getAllOf() != null && !schema.getAllOf().isEmpty()) {
            if (schema.getAllOf().size() == 1)
                r.info(ctx, "allOf with only one entry — consider inlining the schema.",
                        "Either inline the single allOf entry or use $ref directly.");
            // Validate each sub-schema
            for (int i = 0; i < schema.getAllOf().size(); i++)
                validateSchema(r, schema.getAllOf().get(i), ctx + ".allOf[" + i + "]", idx, depth + 1);
            // Check that required fields from allOf sub-schemas have corresponding properties
            Set<String> allRequired = new LinkedHashSet<>();
            Set<String> allProps    = new HashSet<>();
            for (Schema<?> sub : schema.getAllOf()) {
                if (sub.get$ref() != null) continue; // can't resolve without full API context
                if (sub.getRequired() != null) allRequired.addAll(sub.getRequired());
                if (sub.getProperties() != null) allProps.addAll(sub.getProperties().keySet());
            }
            // Also include top-level properties/required
            if (schema.getProperties() != null) allProps.addAll(schema.getProperties().keySet());
            if (schema.getRequired() != null) allRequired.addAll(schema.getRequired());
            for (String req : allRequired) {
                if (!allProps.contains(req))
                    r.warn(ctx, "Required field '" + req + "' (from allOf aggregation) has no corresponding property definition in inline schemas.",
                            "Ensure '" + req + "' is defined as a property in one of the allOf sub-schemas or in a $ref target.");
            }
            // Check for conflicting types in allOf sub-schemas
            Set<String> allOfTypes = new LinkedHashSet<>();
            for (Schema<?> sub : schema.getAllOf()) {
                if (sub.get$ref() == null && sub.getType() != null)
                    allOfTypes.add(sub.getType());
            }
            if (allOfTypes.size() > 1)
                r.error(ctx, "allOf contains sub-schemas with conflicting types: " + allOfTypes + ".",
                        "allOf merges schemas; conflicting types make the schema unsatisfiable. "
                        + "Remove the 'type' from sub-schemas or ensure they all use the same type.");
        }
        if (schema.getOneOf() != null && !schema.getOneOf().isEmpty()) {
            if (schema.getOneOf().size() == 1)
                r.warn(ctx, "oneOf with only one variant — use the schema directly.",
                        "Replace oneOf[0] with the schema directly.");
            if (schema.getDiscriminator() == null && schema.getOneOf().size() > 1)
                r.info(ctx, "oneOf with " + schema.getOneOf().size() + " variants — consider adding a discriminator.",
                        "Add 'discriminator.propertyName' to help clients select the correct variant.");
            for (int i = 0; i < schema.getOneOf().size(); i++)
                validateSchema(r, schema.getOneOf().get(i), ctx + ".oneOf[" + i + "]", idx, depth + 1);
        }
        if (schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()) {
            for (int i = 0; i < schema.getAnyOf().size(); i++)
                validateSchema(r, schema.getAnyOf().get(i), ctx + ".anyOf[" + i + "]", idx, depth + 1);
        }
        if (schema.getNot() != null) {
            validateSchema(r, schema.getNot(), ctx + ".not", idx, depth + 1);
            Schema<?> notSchema = schema.getNot();
            // not: {} with no constraints rejects everything
            if (notSchema.get$ref() == null && notSchema.getType() == null
                    && notSchema.getProperties() == null && notSchema.getEnum() == null
                    && notSchema.getAllOf() == null && notSchema.getOneOf() == null
                    && notSchema.getAnyOf() == null && notSchema.getItems() == null
                    && notSchema.getMinimum() == null && notSchema.getMaximum() == null
                    && notSchema.getPattern() == null)
                r.warn(ctx + ".not", "'not: {}' (empty schema) matches everything, so 'not' rejects ALL values.",
                        "Add constraints inside 'not' to specify what should be excluded, or remove the 'not' keyword.");
        }
        if (schema.getNot() != null && schema.getProperties() != null) {
            // not + properties — flag if not schema references same properties
            r.info(ctx, "Schema has both 'not' and 'properties'. Ensure the 'not' constraint doesn't contradict property definitions.",
                    "Verify that at least some valid values can satisfy both 'properties' and 'not' constraints.");
        }
        if (schema.getIf() != null) {
            validateSchema(r, schema.getIf(),   ctx + ".if",   idx, depth + 1);
            if (schema.getThen() != null) validateSchema(r, schema.getThen(), ctx + ".then", idx, depth + 1);
            if (schema.getElse() != null) validateSchema(r, schema.getElse(), ctx + ".else", idx, depth + 1);
        }

        // externalDocs on schema
        if (schema.getExternalDocs() != null
                && (schema.getExternalDocs().getUrl() == null || schema.getExternalDocs().getUrl().trim().isEmpty()))
            r.warn(ctx + ".externalDocs", "externalDocs present but URL is missing.",
                    "Add 'url:' to externalDocs.");

        // deprecated schema
        if (Boolean.TRUE.equals(schema.getDeprecated()))
            r.info(ctx, "Schema is marked deprecated.", "Plan migration away from this schema. Document replacement in description.");

        // default value type check
        if (schema.getDefault() != null && type != null) {
            Object def = schema.getDefault();
            boolean mismatch = false;
            if ("string".equals(type) && !(def instanceof String)) mismatch = true;
            if ("integer".equals(type) && !(def instanceof Integer) && !(def instanceof Long)) mismatch = true;
            if ("number".equals(type) && !(def instanceof Number)) mismatch = true;
            if ("boolean".equals(type) && !(def instanceof Boolean)) mismatch = true;
            if ("array".equals(type) && !(def instanceof List || def instanceof Object[])) mismatch = true;
            if (mismatch)
                r.warn(ctx, "default value '" + def + "' (" + def.getClass().getSimpleName()
                        + ") does not match declared type '" + type + "'.",
                        "Ensure the default value matches the schema type.");
            // default must be in enum if enum is defined
            if (schema.getEnum() != null && !schema.getEnum().isEmpty() && !schema.getEnum().contains(def))
                r.warn(ctx, "default value '" + def + "' is not in the enum " + schema.getEnum() + ".",
                        "Set the default to one of the allowed enum values.");
        }

        // empty composition keywords
        if (schema.getAllOf() != null && schema.getAllOf().isEmpty())
            r.warn(ctx, "allOf is present but empty — has no effect.",
                    "Remove the empty 'allOf' or add at least one schema.");
        if (schema.getOneOf() != null && schema.getOneOf().isEmpty())
            r.warn(ctx, "oneOf is present but empty — has no effect.",
                    "Remove the empty 'oneOf' or add at least two variant schemas.");
        if (schema.getAnyOf() != null && schema.getAnyOf().isEmpty())
            r.warn(ctx, "anyOf is present but empty — has no effect.",
                    "Remove the empty 'anyOf' or add at least two schemas.");

        // mixed type + composition (suspicious)
        if (type != null && (schema.getOneOf() != null && !schema.getOneOf().isEmpty()
                || schema.getAnyOf() != null && !schema.getAnyOf().isEmpty()))
            r.info(ctx, "Schema has both 'type: " + type + "' and oneOf/anyOf. This constrains all variants to '" + type + "'.",
                    "Consider removing 'type' if the composition variants have their own types.");

        // OAS 3.1 — dependentRequired / dependentSchemas via reflection
        try {
            java.lang.reflect.Method dr = schema.getClass().getMethod("getDependentRequired");
            Object val = dr.invoke(schema);
            if (val instanceof Map && !((Map<?,?>) val).isEmpty())
                r.info(ctx, "OAS 3.1 'dependentRequired' found: " + val + ".",
                        "Ensure your validator and code-generators support 'dependentRequired'.");
        } catch (Exception ignored) {}
        try {
            java.lang.reflect.Method ds = schema.getClass().getMethod("getDependentSchemas");
            Object val = ds.invoke(schema);
            if (val instanceof Map && !((Map<?,?>) val).isEmpty())
                r.info(ctx, "OAS 3.1 'dependentSchemas' detected.",
                        "Ensure your toolchain supports 'dependentSchemas'.");
        } catch (Exception ignored) {}

        // x-extensions
        if (schema.getExtensions() != null) {
            schema.getExtensions().forEach((key, val) -> {
                if (!key.startsWith("x-"))
                    r.warn(ctx, "Extension key '" + key + "' does not start with 'x-'. Non-standard extension.",
                            "All extensions must be prefixed with 'x-'.");
            });
        }

        // OAS 3.1 — check unevaluatedProperties/Items via reflection
        checkOas31Fields(r, schema, ctx);

        // OAS 3.1 — const keyword (via extensions or reflection)
        if (schema.getExtensions() != null && schema.getExtensions().containsKey("const"))
            r.info(ctx, "OAS 3.1 'const' keyword detected (value: " + schema.getExtensions().get("const") + ").",
                    "Ensure your toolchain supports 'const'. It constrains the field to a single exact value.");
        // Also try via direct getter (some parser versions)
        try {
            java.lang.reflect.Method getConst = schema.getClass().getMethod("getConst");
            Object constVal = getConst.invoke(schema);
            if (constVal != null)
                r.info(ctx, "OAS 3.1 'const' value: '" + constVal + "'.",
                        "Ensure your toolchain supports 'const'. It constrains the field to this exact value.");
        } catch (Exception ignored) {}

        // XML property validation
        if (schema.getXml() != null) {
            XML xml = schema.getXml();
            if (xml.getWrapped() != null && xml.getWrapped() && !"array".equals(type))
                r.warn(ctx + ".xml", "xml.wrapped is only meaningful for array schemas, but type is '" + type + "'.",
                        "Remove 'wrapped: true' or change the schema type to 'array'.");
        }

        // OAS 3.1 — patternProperties via reflection
        try {
            java.lang.reflect.Method gpp = schema.getClass().getMethod("getPatternProperties");
            Object ppObj = gpp.invoke(schema);
            if (ppObj instanceof Map && !((Map<?,?>) ppObj).isEmpty()) {
                r.info(ctx, "OAS 3.1 'patternProperties' defined with " + ((Map<?,?>) ppObj).size() + " pattern(s).",
                        "Ensure your validator supports 'patternProperties'. Each key must be a valid regex.");
                for (Object key : ((Map<?,?>) ppObj).keySet()) {
                    try { java.util.regex.Pattern.compile(String.valueOf(key)); }
                    catch (java.util.regex.PatternSyntaxException e) {
                        r.error(ctx + ".patternProperties", "Invalid regex pattern '" + key + "': " + e.getMessage(),
                                "Fix the regex syntax in patternProperties key.");
                    }
                }
            }
        } catch (Exception ignored) {}

        // OAS 3.1 — propertyNames via reflection
        try {
            java.lang.reflect.Method gpn = schema.getClass().getMethod("getPropertyNames");
            Object pnObj = gpn.invoke(schema);
            if (pnObj instanceof Schema) {
                r.info(ctx, "OAS 3.1 'propertyNames' constraint defined.",
                        "Ensure your validator supports 'propertyNames'. It constrains the keys of the object.");
                validateSchema(r, (Schema<?>) pnObj, ctx + ".propertyNames", idx, depth + 1);
            }
        } catch (Exception ignored) {}

        // OAS 3.1 — prefixItems (tuple validation) via reflection
        try {
            java.lang.reflect.Method gpi = schema.getClass().getMethod("getPrefixItems");
            Object piObj = gpi.invoke(schema);
            if (piObj instanceof List && !((List<?>) piObj).isEmpty()) {
                List<?> prefixItems = (List<?>) piObj;
                r.info(ctx, "OAS 3.1 'prefixItems' (tuple validation) with " + prefixItems.size() + " positional schema(s).",
                        "Ensure your validator supports tuple validation via 'prefixItems'.");
                for (int i = 0; i < prefixItems.size(); i++) {
                    Object item = prefixItems.get(i);
                    if (item instanceof Schema)
                        validateSchema(r, (Schema<?>) item, ctx + ".prefixItems[" + i + "]", idx, depth + 1);
                }
            }
        } catch (Exception ignored) {}

        // OAS 3.1 — minContains / maxContains (array constraints)
        if ("array".equals(type) || schema.getItems() != null) {
            try {
                java.lang.reflect.Method gMinC = schema.getClass().getMethod("getMinContains");
                java.lang.reflect.Method gMaxC = schema.getClass().getMethod("getMaxContains");
                Object minC = gMinC.invoke(schema);
                Object maxC = gMaxC.invoke(schema);
                if (minC instanceof Integer && (Integer) minC < 0)
                    r.error(ctx, "minContains cannot be negative.", "Set minContains >= 0.");
                if (maxC instanceof Integer && (Integer) maxC < 0)
                    r.error(ctx, "maxContains cannot be negative.", "Set maxContains >= 0.");
                if (minC instanceof Integer && maxC instanceof Integer && (Integer) minC > (Integer) maxC)
                    r.error(ctx, "minContains (" + minC + ") > maxContains (" + maxC + ").",
                            "Ensure minContains <= maxContains.");
                if ((minC != null || maxC != null) && schema.getExtensions() != null
                        && !schema.getExtensions().containsKey("contains") && schema.getItems() == null)
                    r.warn(ctx, "minContains/maxContains without 'contains' keyword has no effect.",
                            "Add a 'contains' schema for minContains/maxContains to apply.");
            } catch (Exception ignored) {}
        }

        // OAS 3.1 — contentEncoding / contentMediaType
        if (schema.getExtensions() != null) {
            if (schema.getExtensions().containsKey("contentEncoding"))
                r.info(ctx, "OAS 3.1 'contentEncoding: " + schema.getExtensions().get("contentEncoding") + "' found.",
                        "Ensure your toolchain handles content encoding (e.g. base64) correctly.");
            if (schema.getExtensions().containsKey("contentMediaType"))
                r.info(ctx, "OAS 3.1 'contentMediaType: " + schema.getExtensions().get("contentMediaType") + "' found.",
                        "Ensure your toolchain interprets the embedded content media type correctly.");
        }

        // readOnly fields in required list — warn if likely to appear in request body context
        if (schema.getProperties() != null && schema.getRequired() != null) {
            for (Object reqFieldObj : schema.getRequired()) {
                String reqField = String.valueOf(reqFieldObj);
                Object propObj = schema.getProperties().get(reqField);
                if (propObj instanceof Schema && Boolean.TRUE.equals(((Schema<?>) propObj).getReadOnly()))
                    r.warn(ctx + ".properties." + reqField,
                            "Field '" + reqField + "' is 'readOnly: true' but also listed as 'required'. "
                            + "Clients must not send it in requests, but servers must include it in responses.",
                            "If this schema is used for request bodies, consider removing '" + reqField
                            + "' from 'required' or removing 'readOnly'. For response-only schemas, this is valid.");
                if (propObj instanceof Schema && Boolean.TRUE.equals(((Schema<?>) propObj).getWriteOnly()))
                    r.info(ctx + ".properties." + reqField,
                            "Field '" + reqField + "' is 'writeOnly: true' and 'required'. "
                            + "Servers must not include it in responses, but clients must send it in requests.",
                            "If this schema is used for response bodies, the field will be omitted despite being 'required'. "
                            + "Consider splitting into separate request/response schemas if confusing.");
            }
        }
    }

    private static void checkOas31Fields(ValidationReport r, Schema<?> schema, String ctx) {
        try {
            java.lang.reflect.Method up = schema.getClass().getMethod("getUnevaluatedProperties");
            Object val = up.invoke(schema);
            if (val instanceof Schema)
                r.info(ctx, "OAS 3.1 'unevaluatedProperties' defined.", "Ensure your validator supports this keyword.");
            else if (Boolean.FALSE.equals(val))
                r.info(ctx, "OAS 3.1 'unevaluatedProperties: false' — strict mode.", "No action needed if intentional.");
        } catch (Exception ignored) {}
        try {
            java.lang.reflect.Method ui = schema.getClass().getMethod("getUnevaluatedItems");
            Object val = ui.invoke(schema);
            if (val != null)
                r.info(ctx, "OAS 3.1 'unevaluatedItems' defined.", "Ensure your validator supports this keyword.");
        } catch (Exception ignored) {}
    }

    // =========================================================================
    // LAYER 10 — $REF INTEGRITY
    // =========================================================================
    private static void validateRefIntegrity(ValidationReport r, ComponentIndex idx, Set<String> allRefs) {
        for (String ref : allRefs) {
            if (!ref.startsWith("#/")) {
                r.warn("REF", "External $ref '" + ref + "' — cannot validate external file references.",
                        "Ensure the referenced file is accessible and valid. Run the spec through https://editor.swagger.io for full resolution.");
                continue;
            }
            checkRef(r, "REF_INTEGRITY", ref, idx);
        }
    }

    private static void checkRef(ValidationReport r, String ctx, String ref, ComponentIndex idx) {
        if (ref == null || !ref.startsWith("#/components/")) return;
        String[] parts = ref.replace("#/components/", "").split("/", 2);
        if (parts.length < 2) {
            r.error(ctx, "$ref '" + ref + "' is malformed — expected '#/components/<section>/<name>'.",
                    "Fix the $ref path. Example: '#/components/schemas/MySchema'.");
            return;
        }
        String section = parts[0], name = parts[1];
        boolean found;
        switch (section) {
            case "schemas":        found = idx.schemas        != null && idx.schemas.contains(name); break;
            case "responses":      found = idx.responses      != null && idx.responses.contains(name); break;
            case "parameters":     found = idx.parameters     != null && idx.parameters.contains(name); break;
            case "examples":       found = idx.examples       != null && idx.examples.contains(name); break;
            case "requestBodies":  found = idx.requestBodies  != null && idx.requestBodies.contains(name); break;
            case "headers":        found = idx.headers        != null && idx.headers.contains(name); break;
            case "securitySchemes":found = idx.securitySchemes!= null && idx.securitySchemes.contains(name); break;
            case "links":          found = idx.links          != null && idx.links.contains(name); break;
            case "callbacks":      found = idx.callbacks      != null && idx.callbacks.contains(name); break;
            case "pathItems":      found = idx.pathItems      != null && idx.pathItems.contains(name); break;
            default:
                r.warn(ctx, "$ref '" + ref + "' points to unknown components section '" + section + "'.",
                        "Valid sections: schemas, responses, parameters, examples, requestBodies, headers, securitySchemes, links, callbacks.");
                return;
        }
        if (!found)
            r.error(ctx, "$ref '" + ref + "' points to non-existent component '" + name + "' in '" + section + "'.",
                    "Define '" + name + "' under 'components/" + section + "' or fix the $ref path.");
    }

    private static Set<String> collectAllRefs(OpenAPI api, ValidationReport report) {
        Set<String> refs = new LinkedHashSet<>();
        try {
            com.fasterxml.jackson.databind.ObjectMapper om = new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode tree = om.valueToTree(api);
            collectRefsFromNode(tree, refs);
        } catch (Exception ex) {
            if (report != null)
                report.warn("REF_COLLECTION", "Could not fully collect $refs from the spec: "
                        + ex.getClass().getSimpleName() + " — " + (ex.getMessage() != null ? ex.getMessage() : "(no message)"),
                        "Some $ref integrity and unused-component checks may be incomplete. "
                        + "Ensure the spec is valid YAML/JSON.");
        }
        return refs;
    }

    private static void collectRefsFromNode(com.fasterxml.jackson.databind.JsonNode node, Set<String> refs) {
        if (node == null) return;
        if (node.isObject()) {
            com.fasterxml.jackson.databind.JsonNode refNode = node.get("$ref");
            if (refNode != null && refNode.isTextual()) refs.add(refNode.asText());
            node.fields().forEachRemaining(e -> collectRefsFromNode(e.getValue(), refs));
        } else if (node.isArray()) {
            node.forEach(child -> collectRefsFromNode(child, refs));
        }
    }

    // =========================================================================
    // LAYER 11 — CYCLIC REF DETECTION
    // =========================================================================
    private static void validateCyclicRefs(ValidationReport r, OpenAPI api) {
        if (api.getComponents() == null || api.getComponents().getSchemas() == null) return;
        api.getComponents().getSchemas().forEach((name, schema) -> {            Set<String> path = new LinkedHashSet<>();
            path.add("#/components/schemas/" + name);
            detectCycle(r, schema, api.getComponents().getSchemas(), path, 0);
        });
    }

    private static void detectCycle(ValidationReport r, Schema<?> schema,
                                      Map<String, Schema> schemas, Set<String> path, int depth) {
        if (schema == null || depth > MAX_DEPTH) return;
        if (schema.get$ref() != null) {
            String ref = schema.get$ref();
            if (ref.startsWith("#/components/schemas/")) {
                if (path.contains(ref)) {
                    String cycle = String.join(" → ", path) + " → " + ref;
                    r.warn("CYCLE", "Circular $ref chain detected: " + cycle,
                            "Circular references are valid in OAS but some tools cannot handle them. "
                            + "Add 'maxItems', 'maxDepth', or break the cycle with a terminating condition. "
                            + "In Karate, set MAX_DEPTH guard in sample JSON generation.");
                    return;
                }
                Set<String> newPath = new LinkedHashSet<>(path);
                newPath.add(ref);
                String refName = ref.replace("#/components/schemas/", "");
                detectCycle(r, schemas.get(refName), schemas, newPath, depth + 1);
            }
            return;
        }
        // Descend
        if (schema.getProperties() != null)
            schema.getProperties().forEach((k, v) -> detectCycle(r, v, schemas, path, depth + 1));
        if (schema.getAllOf() != null) schema.getAllOf().forEach(s -> detectCycle(r, s, schemas, path, depth + 1));
        if (schema.getOneOf() != null) schema.getOneOf().forEach(s -> detectCycle(r, s, schemas, path, depth + 1));
        if (schema.getAnyOf() != null) schema.getAnyOf().forEach(s -> detectCycle(r, s, schemas, path, depth + 1));
        if (schema.getItems() != null) detectCycle(r, schema.getItems(), schemas, path, depth + 1);
        if (schema.getAdditionalProperties() instanceof Schema)
            detectCycle(r, (Schema<?>) schema.getAdditionalProperties(), schemas, path, depth + 1);
    }

    // =========================================================================
    // LAYER 12 — UNUSED COMPONENTS
    // =========================================================================
    private static void validateUnusedComponents(ValidationReport r, OpenAPI api,
                                                   @SuppressWarnings("unused") ComponentIndex idx,
                                                   Set<String> allRefs) {
        if (api.getComponents() == null || api.getComponents().getSchemas() == null) return;
        Set<String> referencedSchemas = new HashSet<>();
        for (String ref : allRefs) {
            if (ref.startsWith("#/components/schemas/"))
                referencedSchemas.add(ref.replace("#/components/schemas/", ""));
        }
        for (String name : api.getComponents().getSchemas().keySet()) {
            if (!referencedSchemas.contains(name))
                r.info("UNUSED", "Schema 'components/schemas/" + name + "' is defined but never referenced by any $ref.",
                        "If intentional (e.g. used by code generators), ignore. Otherwise remove the unused schema to keep the spec clean.");
        }
        // Unused responses
        if (api.getComponents().getResponses() != null) {
            Set<String> refResponses = new HashSet<>();
            for (String ref : allRefs)
                if (ref.startsWith("#/components/responses/"))
                    refResponses.add(ref.replace("#/components/responses/", ""));
            for (String name : api.getComponents().getResponses().keySet())
                if (!refResponses.contains(name))
                    r.info("UNUSED", "Response 'components/responses/" + name + "' is defined but never referenced.",
                            "Remove unused component responses or reference them in your operations.");
        }
        // Unused parameters
        if (api.getComponents().getParameters() != null) {
            Set<String> refParams = new HashSet<>();
            for (String ref : allRefs)
                if (ref.startsWith("#/components/parameters/"))
                    refParams.add(ref.replace("#/components/parameters/", ""));
            for (String name : api.getComponents().getParameters().keySet())
                if (!refParams.contains(name))
                    r.info("UNUSED", "Parameter 'components/parameters/" + name + "' is defined but never referenced.",
                            "Remove unused component parameters or reference them in your operations.");
        }
        // Unused headers
        if (api.getComponents().getHeaders() != null) {
            Set<String> refHeaders = new HashSet<>();
            for (String ref : allRefs)
                if (ref.startsWith("#/components/headers/"))
                    refHeaders.add(ref.replace("#/components/headers/", ""));
            for (String name : api.getComponents().getHeaders().keySet())
                if (!refHeaders.contains(name))
                    r.info("UNUSED", "Header 'components/headers/" + name + "' is defined but never referenced.",
                            "Remove unused component headers or reference them in response headers.");
        }
        // Unused requestBodies
        if (api.getComponents().getRequestBodies() != null) {
            Set<String> refRBs = new HashSet<>();
            for (String ref : allRefs)
                if (ref.startsWith("#/components/requestBodies/"))
                    refRBs.add(ref.replace("#/components/requestBodies/", ""));
            for (String name : api.getComponents().getRequestBodies().keySet())
                if (!refRBs.contains(name))
                    r.info("UNUSED", "RequestBody 'components/requestBodies/" + name + "' is defined but never referenced.",
                            "Remove unused component request bodies or reference them in operations.");
        }
        // Unused examples
        if (api.getComponents().getExamples() != null) {
            Set<String> refExamples = new HashSet<>();
            for (String ref : allRefs)
                if (ref.startsWith("#/components/examples/"))
                    refExamples.add(ref.replace("#/components/examples/", ""));
            for (String name : api.getComponents().getExamples().keySet())
                if (!refExamples.contains(name))
                    r.info("UNUSED", "Example 'components/examples/" + name + "' is defined but never referenced.",
                            "Remove unused component examples or reference them in media types.");
        }
        // Unused links
        if (api.getComponents().getLinks() != null) {
            Set<String> refLinks = new HashSet<>();
            for (String ref : allRefs)
                if (ref.startsWith("#/components/links/"))
                    refLinks.add(ref.replace("#/components/links/", ""));
            for (String name : api.getComponents().getLinks().keySet())
                if (!refLinks.contains(name))
                    r.info("UNUSED", "Link 'components/links/" + name + "' is defined but never referenced.",
                            "Remove unused component links or reference them in response links.");
        }
        // Unused callbacks
        if (api.getComponents().getCallbacks() != null) {
            Set<String> refCallbacks = new HashSet<>();
            for (String ref : allRefs)
                if (ref.startsWith("#/components/callbacks/"))
                    refCallbacks.add(ref.replace("#/components/callbacks/", ""));
            for (String name : api.getComponents().getCallbacks().keySet())
                if (!refCallbacks.contains(name))
                    r.info("UNUSED", "Callback 'components/callbacks/" + name + "' is defined but never referenced.",
                            "Remove unused component callbacks or reference them in operations.");
        }
    }

    // =========================================================================
    // LAYER 13 — WEBHOOKS (OAS 3.1)
    // =========================================================================
    private static void validateWebhooks(ValidationReport r, OpenAPI api,
                                          @SuppressWarnings("unused") ComponentIndex idx) {
        try {
            java.lang.reflect.Method getWebhooks = api.getClass().getMethod("getWebhooks");
            Object whObj = getWebhooks.invoke(api);
            if (!(whObj instanceof Map)) return;
            @SuppressWarnings("unchecked") Map<String, PathItem> webhooks = (Map<String, PathItem>) whObj;
            if (webhooks.isEmpty()) return;
            r.info("WEBHOOKS", "Found " + webhooks.size() + " webhook(s) (OAS 3.1).", "—");
            webhooks.forEach((name, pathItem) -> {
                String wctx = "webhooks[" + name + "]";
                if (pathItem.readOperationsMap().isEmpty())
                    r.warn(wctx, "Webhook '" + name + "' has no operations defined.",
                            "Add at least one HTTP method (typically POST) to the webhook.");
                pathItem.readOperationsMap().forEach((method, op) -> {
                    String octx = wctx + "." + method.name();
                    if (op.getRequestBody() == null)
                        r.warn(octx, "Webhook operation has no requestBody.",
                                "Webhooks typically POST a payload. Add a requestBody.");
                    if (op.getResponses() == null || op.getResponses().isEmpty())
                        r.warn(octx, "Webhook operation has no responses defined.",
                                "Define expected responses (e.g. 200 OK) for the webhook callback.");
                    if (op.getOperationId() == null)
                        r.info(octx, "Webhook operation has no operationId.",
                                "Add an operationId for webhook operations.");
                });
            });
        } catch (Exception ignored) { /* OAS 3.0 — no webhooks */ }
    }

    // =========================================================================
    // LAYER 14 — OPERATION-LEVEL & PATH-LEVEL SERVERS
    // =========================================================================
    private static void validateOperationServers(ValidationReport r, OpenAPI api) {
        if (api.getPaths() == null) return;
        api.getPaths().forEach((path, pathItem) -> {
            String pctx = "paths[" + path + "]";
            // Path-level servers
            if (pathItem.getServers() != null) {
                for (int i = 0; i < pathItem.getServers().size(); i++) {
                    Server s = pathItem.getServers().get(i);
                    String sctx = pctx + ".servers[" + i + "]";
                    if (s.getUrl() == null || s.getUrl().trim().isEmpty())
                        r.error(sctx, "Path-level server URL is missing.", "Provide a URL.");
                    if (s.getUrl() != null && s.getUrl().startsWith("http://")
                            && !s.getUrl().contains("localhost") && !s.getUrl().contains("127.0.0.1"))
                        r.warn(sctx, "Path-level server uses HTTP: '" + s.getUrl() + "'.", "Use HTTPS in production.");
                }
            }
            // Operation-level servers
            pathItem.readOperationsMap().forEach((method, op) -> {
                if (op.getServers() != null) {
                    for (int i = 0; i < op.getServers().size(); i++) {
                        Server s = op.getServers().get(i);
                        String sctx = pctx + "." + method.name() + ".servers[" + i + "]";
                        if (s.getUrl() == null || s.getUrl().trim().isEmpty())
                            r.error(sctx, "Operation-level server URL is missing.", "Provide a URL.");
                        if (s.getUrl() != null && s.getUrl().startsWith("http://")
                                && !s.getUrl().contains("localhost") && !s.getUrl().contains("127.0.0.1"))
                            r.warn(sctx, "Operation-level server uses HTTP.", "Use HTTPS in production.");
                    }
                }
            });
        });
    }

    // =========================================================================
    // LAYER 15 — DEFAULT VALUE TYPE CONSISTENCY (component schemas)
    // =========================================================================
    private static void validateDefaultValues(ValidationReport r, OpenAPI api) {
        // Additional check: example values on schema match type
        if (api.getComponents() == null || api.getComponents().getSchemas() == null) return;
        api.getComponents().getSchemas().forEach((name, schema) -> {
            String ctx = "components/schemas[" + name + "]";
            if (schema.getExample() != null && schema.getType() != null) {
                Object ex = schema.getExample();
                String type = schema.getType();
                boolean mismatch = false;
                if ("integer".equals(type) && !(ex instanceof Integer) && !(ex instanceof Long)) mismatch = true;
                if ("number".equals(type) && !(ex instanceof Number)) mismatch = true;
                if ("boolean".equals(type) && !(ex instanceof Boolean)) mismatch = true;
                if ("string".equals(type) && !(ex instanceof String)) mismatch = true;
                if (mismatch)
                    r.warn(ctx, "schema 'example' value '" + ex + "' (" + ex.getClass().getSimpleName()
                            + ") does not match declared type '" + type + "'.",
                            "Ensure the example value matches the schema type.");
            }
        });
    }

    // =========================================================================
    // LAYER 16 — NULLABLE + REQUIRED CONFLICT
    // =========================================================================
    private static void validateNullableRequiredConflicts(ValidationReport r, OpenAPI api) {
        if (api.getComponents() == null || api.getComponents().getSchemas() == null) return;
        api.getComponents().getSchemas().forEach((name, schema) -> {
            if (schema.getProperties() == null || schema.getRequired() == null) return;
            String ctx = "components/schemas[" + name + "]";
            for (Object reqFieldObj : schema.getRequired()) {
                String reqField = String.valueOf(reqFieldObj);
                Object propObj = schema.getProperties().get(reqField);
                if (propObj instanceof Schema) {
                    Schema<?> propSchema = (Schema<?>) propObj;
                    if (Boolean.TRUE.equals(propSchema.getNullable()))
                        r.warn(ctx + ".properties." + reqField,
                                "Field '" + reqField + "' is both 'required' and 'nullable: true'. "
                                + "This means the field must be present but can be null.",
                                "If intentional, document clearly. If the field should always have a value, remove 'nullable: true'.");
                }
            }
        });
    }

    // =========================================================================
    // LAYER 17 — SECURITY SCOPES VALIDATION
    // =========================================================================
    private static void validateSecurityScopes(ValidationReport r, OpenAPI api) {
        if (api.getComponents() == null || api.getComponents().getSecuritySchemes() == null) return;
        // Collect all defined scopes per scheme
        Map<String, Set<String>> definedScopes = new HashMap<>();
        api.getComponents().getSecuritySchemes().forEach((name, ss) -> {
            if (ss.getType() != null && "oauth2".equals(ss.getType().toString()) && ss.getFlows() != null) {
                Set<String> scopes = new HashSet<>();
                OAuthFlows flows = ss.getFlows();
                if (flows.getClientCredentials() != null && flows.getClientCredentials().getScopes() != null)
                    scopes.addAll(flows.getClientCredentials().getScopes().keySet());
                if (flows.getAuthorizationCode() != null && flows.getAuthorizationCode().getScopes() != null)
                    scopes.addAll(flows.getAuthorizationCode().getScopes().keySet());
                if (flows.getImplicit() != null && flows.getImplicit().getScopes() != null)
                    scopes.addAll(flows.getImplicit().getScopes().keySet());
                if (flows.getPassword() != null && flows.getPassword().getScopes() != null)
                    scopes.addAll(flows.getPassword().getScopes().keySet());
                definedScopes.put(name, scopes);
            }
        });
        if (definedScopes.isEmpty()) return;

        // Check used scopes in global security
        if (api.getSecurity() != null)
            checkScopeUsage(r, api.getSecurity(), definedScopes, "global security");

        // Check used scopes in operation security
        if (api.getPaths() != null) {
            api.getPaths().forEach((path, pi) -> pi.readOperationsMap().forEach((method, op) -> {
                if (op.getSecurity() != null)
                    checkScopeUsage(r, op.getSecurity(), definedScopes,
                            "paths[" + path + "]." + method.name() + ".security");
            }));
        }
    }

    private static void checkScopeUsage(ValidationReport r, List<SecurityRequirement> reqs,
                                          Map<String, Set<String>> definedScopes, String ctx) {
        for (SecurityRequirement sr : reqs) {
            sr.forEach((schemeName, usedScopes) -> {
                Set<String> defined = definedScopes.get(schemeName);
                if (defined != null && usedScopes != null) {
                    for (String scope : usedScopes) {
                        if (!defined.contains(scope))
                            r.error(ctx, "Scope '" + scope + "' used with scheme '" + schemeName
                                    + "' but not defined in any OAuth2 flow of that scheme.",
                                    "Add scope '" + scope + "' to the flows in 'components/securitySchemes/" + schemeName + "' or remove it from the security requirement.");
                    }
                }
            });
        }
    }

    // =========================================================================
    // LAYER 18 — PATH ITEM $REF VALIDATION
    // =========================================================================
    private static void validatePathItemRefs(ValidationReport r, OpenAPI api, ComponentIndex idx) {
        if (api.getPaths() == null) return;
        api.getPaths().forEach((path, pathItem) -> {
            if (pathItem.get$ref() != null) {
                String ref = pathItem.get$ref();
                if (ref.startsWith("#/components/pathItems/")) {
                    if (idx.pathItems == null || !idx.pathItems.contains(ref.replace("#/components/pathItems/", "")))
                        r.error("paths[" + path + "]", "PathItem $ref '" + ref + "' points to non-existent component.",
                                "Define the path item under 'components/pathItems' or fix the $ref.");
                } else if (!ref.startsWith("http") && !ref.startsWith("#/")) {
                    r.info("paths[" + path + "]", "PathItem has external $ref: '" + ref + "'.",
                            "Ensure the external file is accessible.");
                }
            }
        });
    }

    // =========================================================================
    // LAYER 19 — CONTENT-TYPE CONSISTENCY
    // =========================================================================
    private static void validateContentTypeConsistency(ValidationReport r, OpenAPI api) {
        if (api.getPaths() == null) return;

        // ── Path collision detection ────────────────────────────────────────────
        Map<String, String> normalizedPaths = new LinkedHashMap<>();
        for (String path : api.getPaths().keySet()) {
            // Normalize: replace all {paramName} with a single placeholder
            String normalized = path.replaceAll("\\{[^}]+}", "{_}");
            String existing = normalizedPaths.put(normalized, path);
            if (existing != null)
                r.warn("PATHS", "Path collision: '" + existing + "' and '" + path
                        + "' are equivalent (differ only in path parameter names).",
                        "Use the same parameter name in both paths or merge them into one path.");
        }

        api.getPaths().forEach((path, pathItem) -> pathItem.readOperationsMap().forEach((method, op) -> {
            String ctx = "paths[" + path + "]." + method.name();
            String m = method.name();

            // POST/PUT/PATCH without application/json is unusual (warn only)
            if (("POST".equals(m) || "PUT".equals(m) || "PATCH".equals(m))
                    && op.getRequestBody() != null && op.getRequestBody().getContent() != null) {
                boolean hasJson = op.getRequestBody().getContent().keySet().stream()
                        .anyMatch(mt -> mt.contains("json"));
                if (!hasJson) {
                    boolean hasForm = op.getRequestBody().getContent().keySet().stream()
                            .anyMatch(mt -> mt.contains("form") || mt.contains("multipart"));
                    if (!hasForm)
                        r.info(ctx + ".requestBody", m + " requestBody has no 'application/json' content type. "
                                + "Declared: " + op.getRequestBody().getContent().keySet(),
                                "If this is intentional (e.g. XML-only, binary), ignore. "
                                + "Otherwise add 'application/json' as a content type.");
                }
            }

            // GET/DELETE with requestBody is unusual
            if (("GET".equals(m) || "DELETE".equals(m) || "HEAD".equals(m))
                    && op.getRequestBody() != null)
                r.warn(ctx, m + " operation has a requestBody. This is unusual and may not be supported by all HTTP clients.",
                        "Consider using query parameters instead, or document the body requirement clearly.");

            // POST without 201 response
            if ("POST".equals(m) && op.getResponses() != null) {
                boolean has201 = op.getResponses().containsKey("201");
                boolean has200 = op.getResponses().containsKey("200");
                if (!has201 && !has200)
                    r.info(ctx + ".responses", "POST operation has neither 200 nor 201 response.",
                            "Consider adding '201 Created' for resource creation operations.");
            }

            // DELETE without 204
            if ("DELETE".equals(m) && op.getResponses() != null) {
                boolean has204 = op.getResponses().containsKey("204");
                boolean has200 = op.getResponses().containsKey("200");
                if (!has204 && !has200)
                    r.info(ctx + ".responses", "DELETE operation has neither 200 nor 204 response.",
                            "Consider adding '204 No Content' for successful deletion.");
            }
        }));
    }

    // =========================================================================
    // LAYER 20 — LINK operationId RESOLUTION
    // =========================================================================
    private static void validateLinkOperationIds(ValidationReport r, OpenAPI api) {
        // Collect all operation IDs
        Set<String> allOpIds = new HashSet<>();
        if (api.getPaths() != null) {
            api.getPaths().forEach((path, pi) -> pi.readOperationsMap().values().forEach(op -> {
                if (op.getOperationId() != null) allOpIds.add(op.getOperationId());
            }));
        }
        if (allOpIds.isEmpty()) return;

        // Check response links
        if (api.getPaths() != null) {
            api.getPaths().forEach((path, pi) -> pi.readOperationsMap().forEach((method, op) -> {
                if (op.getResponses() != null) {
                    op.getResponses().forEach((code, resp) -> {
                        if (resp != null && resp.get$ref() == null && resp.getLinks() != null) {
                            resp.getLinks().forEach((lName, link) -> {
                                if (link.get$ref() == null && link.getOperationId() != null
                                        && !allOpIds.contains(link.getOperationId()))
                                    r.error("paths[" + path + "]." + method.name() + ".responses[" + code
                                            + "].links[" + lName + "]",
                                            "Link operationId '" + link.getOperationId() + "' does not match any operation in the spec.",
                                            "Fix the operationId to reference an existing operation: " + allOpIds);
                            });
                        }
                    });
                }
            }));
        }
        // Check component links
        if (api.getComponents() != null && api.getComponents().getLinks() != null) {
            api.getComponents().getLinks().forEach((lName, link) -> {
                if (link.get$ref() == null && link.getOperationId() != null
                        && !allOpIds.contains(link.getOperationId()))
                    r.error("COMPONENTS/links[" + lName + "]",
                            "Link operationId '" + link.getOperationId() + "' does not match any operation in the spec.",
                            "Fix the operationId to reference an existing operation.");
            });
        }
    }

    // =========================================================================
    // LAYER 21 — OAS 3.1 JSON SCHEMA DIALECT ($schema / $id)
    // =========================================================================
    private static void validateOas31JsonSchemaDialect(ValidationReport r, OpenAPI api) {
        String ver = api.getOpenapi();
        if (ver == null || !ver.startsWith("3.1")) return;

        // Check for jsonSchemaDialect at root level via reflection
        try {
            java.lang.reflect.Method gjsd = api.getClass().getMethod("getJsonSchemaDialect");
            Object dialect = gjsd.invoke(api);
            if (dialect instanceof String) {
                r.info("OAS31", "jsonSchemaDialect set to: '" + dialect + "'.",
                        "Ensure your JSON Schema validator supports this dialect.");
                if (!((String) dialect).contains("json-schema.org"))
                    r.warn("OAS31", "jsonSchemaDialect '" + dialect + "' is not a standard JSON Schema dialect.",
                            "Use 'https://json-schema.org/draft/2020-12/schema' for OAS 3.1 compatibility.");
            }
        } catch (Exception ignored) {}

        // Check for nullable via type arrays (OAS 3.1: type: ["string","null"])
        if (api.getComponents() != null && api.getComponents().getSchemas() != null) {
            api.getComponents().getSchemas().forEach((name, schema) -> {
                if (Boolean.TRUE.equals(schema.getNullable())) {
                    r.warn("components/schemas[" + name + "]",
                            "OAS 3.1 detected but schema uses OAS 3.0 'nullable: true'. In OAS 3.1, use 'type: [\""
                            + (schema.getType() != null ? schema.getType() : "string") + "\", \"null\"]' instead.",
                            "Replace 'nullable: true' with a type array including 'null' for OAS 3.1 compliance.");
                }
            });
        }
    }

    // =========================================================================
    // HELPERS
    // =========================================================================
    private static Set<String> extractTemplateParams(String path) {
        Set<String> params = new LinkedHashSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{([^}]+)}").matcher(path);
        while (m.find()) params.add(m.group(1));
        return params;
    }

    private static String safe(Object o) { return o == null ? "(unnamed)" : o.toString(); }

    private static void printUsage() {
        System.out.println("Usage: java SwaggerValidator [options] [input-file]");
        System.out.println();
        System.out.println("Arguments:");
        System.out.println("  input-file            Path to OpenAPI YAML or JSON file");
        System.out.println("                        Default: src/main/resources/openapi.yaml");
        System.out.println();
        System.out.println("Options:");
        System.out.println("  --output, -o <file>   Write report to file");
        System.out.println("  --json-report, -j     Also write JSON summary");
        System.out.println("  --help, -h            Show this help");
        System.out.println();
        System.out.println("Exit code: 0 = passed, 1 = errors found");
    }

    // =========================================================================
    // COMPONENT INDEX — fast lookup for $ref resolution
    // =========================================================================
    static class ComponentIndex {
        Set<String> schemas, responses, parameters, examples, requestBodies,
                    headers, securitySchemes, links, callbacks, pathItems;

        ComponentIndex(OpenAPI api) {
            Components c = api.getComponents();
            if (c == null) return;
            schemas         = keySet(c.getSchemas());
            responses       = keySet(c.getResponses());
            parameters      = keySet(c.getParameters());
            examples        = keySet(c.getExamples());
            requestBodies   = keySet(c.getRequestBodies());
            headers         = keySet(c.getHeaders());
            securitySchemes = keySet(c.getSecuritySchemes());
            links           = keySet(c.getLinks());
            callbacks       = keySet(c.getCallbacks());
            // OAS 3.1 pathItems via reflection
            try {
                java.lang.reflect.Method gpi = c.getClass().getMethod("getPathItems");
                Object piMap = gpi.invoke(c);
                if (piMap instanceof Map) {
                    pathItems = new HashSet<>();
                    for (Object key : ((Map<?,?>) piMap).keySet())
                        pathItems.add(String.valueOf(key));
                }
            } catch (Exception ignored) {}
        }

        private static <V> Set<String> keySet(Map<String, V> map) {
            return map != null ? new HashSet<>(map.keySet()) : Collections.emptySet();
        }

        String summary() {
            return "  schemas=" + sz(schemas) + "  responses=" + sz(responses)
                    + "  parameters=" + sz(parameters) + "  examples=" + sz(examples)
                    + "\n  requestBodies=" + sz(requestBodies) + "  headers=" + sz(headers)
                    + "  securitySchemes=" + sz(securitySchemes) + "  links=" + sz(links)
                    + "  callbacks=" + sz(callbacks) + "  pathItems=" + sz(pathItems);
        }
        private static int sz(Set<?> s) { return s == null ? 0 : s.size(); }
    }

    // =========================================================================
    // VALIDATION REPORT
    // =========================================================================
    public static class ValidationReport {
        final String inputPath;
        final List<Issue> issues = new ArrayList<>();
        int errorCount = 0, warnCount = 0, infoCount = 0;
        ComponentIndex componentIndex;

        ValidationReport(String inputPath) { this.inputPath = inputPath; }

        void error(String location, String message, String fix) {
            issues.add(new Issue("ERROR", location, message, fix)); errorCount++;
        }
        void warn(String location, String message, String fix) {
            issues.add(new Issue("WARN", location, message, fix)); warnCount++;
        }
        void info(String location, String message, String fix) {
            issues.add(new Issue("INFO", location, message, fix)); infoCount++;
        }

        public boolean hasErrors() { return errorCount > 0; }

        public void printFull(PrintStream out) {
            out.println("════════════════════════════════════════════════════════════════════");
            out.println(" OpenAPI Validation Report");
            out.println(" File   : " + inputPath);
            out.println(" Date   : " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
            out.println("════════════════════════════════════════════════════════════════════");

            // Component coverage
            out.println();
            out.println("── Component Coverage ──────────────────────────────────────────────");
            if (componentIndex != null) out.println(componentIndex.summary());
            out.println();

            // Issues grouped by severity
            String[] severities = {"ERROR", "WARN", "INFO"};
            for (String sev : severities) {
                List<Issue> sevIssues = issues.stream().filter(i -> i.severity.equals(sev)).collect(Collectors.toList());
                if (sevIssues.isEmpty()) continue;
                out.println("── " + sev + " (" + sevIssues.size() + ") "
                        + "────────────────────────────────────────────────────────────");
                for (int i = 0; i < sevIssues.size(); i++) {
                    Issue iss = sevIssues.get(i);
                    out.println();
                    out.println("  [" + (i + 1) + "] Location : " + iss.location);
                    out.println("      Problem  : " + iss.message);
                    out.println("      How to fix: " + iss.fix.replace("\n", "\n               "));
                }
                out.println();
            }

            // Summary
            out.println("════════════════════════════════════════════════════════════════════");
            out.println(" SUMMARY");
            out.println("  ❌ Errors   : " + errorCount);
            out.println("  ⚠  Warnings : " + warnCount);
            out.println("  ℹ  Info     : " + infoCount);
            out.println("  Total Issues: " + issues.size());
            out.println();
            out.println("  Result: " + (hasErrors() ? "❌ FAILED — fix all ERRORs before using this spec in production."
                                                    : "✅ PASSED — no blocking errors found."));
            out.println("════════════════════════════════════════════════════════════════════");
        }

        @SuppressWarnings("unused")
        public void printSummary(PrintStream out) {
            out.println("[SwaggerValidator] " + (hasErrors() ? "FAILED" : "PASSED")
                    + " — errors=" + errorCount + " warnings=" + warnCount + " info=" + infoCount);
        }

        public void writeJson(Writer w) throws IOException {
            w.write("{\n");
            w.write("  \"file\": \"" + escape(inputPath) + "\",\n");
            w.write("  \"timestamp\": \"" + new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss").format(new Date()) + "\",\n");
            w.write("  \"summary\": { \"errors\": " + errorCount + ", \"warnings\": " + warnCount + ", \"info\": " + infoCount + " },\n");
            if (componentIndex != null) {
                w.write("  \"componentCoverage\": {\n");
                w.write("    \"schemas\": "        + ComponentIndex.sz(componentIndex.schemas) + ",\n");
                w.write("    \"responses\": "      + ComponentIndex.sz(componentIndex.responses) + ",\n");
                w.write("    \"parameters\": "     + ComponentIndex.sz(componentIndex.parameters) + ",\n");
                w.write("    \"examples\": "       + ComponentIndex.sz(componentIndex.examples) + ",\n");
                w.write("    \"requestBodies\": "  + ComponentIndex.sz(componentIndex.requestBodies) + ",\n");
                w.write("    \"headers\": "        + ComponentIndex.sz(componentIndex.headers) + ",\n");
                w.write("    \"securitySchemes\": "+ ComponentIndex.sz(componentIndex.securitySchemes) + ",\n");
                w.write("    \"links\": "          + ComponentIndex.sz(componentIndex.links) + ",\n");
                w.write("    \"callbacks\": "      + ComponentIndex.sz(componentIndex.callbacks) + ",\n");
                w.write("    \"pathItems\": "      + ComponentIndex.sz(componentIndex.pathItems) + "\n");
                w.write("  },\n");
            }
            w.write("  \"issues\": [\n");
            for (int i = 0; i < issues.size(); i++) {
                Issue iss = issues.get(i);
                w.write("    { \"severity\": \"" + iss.severity + "\","
                      + " \"location\": \"" + escape(iss.location) + "\","
                      + " \"message\": \""  + escape(iss.message)  + "\","
                      + " \"fix\": \""      + escape(iss.fix)       + "\" }");
                if (i < issues.size() - 1) w.write(",");
                w.write("\n");
            }
            w.write("  ]\n}\n");
        }

        private static String escape(String s) {
            if (s == null) return "";
            return s.replace("\\", "\\\\").replace("\"", "\\\"")
                    .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
        }
    }

    // ── Issue ─────────────────────────────────────────────────────────────────
    public static class Issue {
        public final String severity, location, message, fix;
        Issue(String severity, String location, String message, String fix) {
            this.severity = severity; this.location = location;
            this.message  = message;  this.fix       = fix;
        }
        @Override public String toString() {
            return "[" + severity + "] " + location + " — " + message;
        }
    }
}

