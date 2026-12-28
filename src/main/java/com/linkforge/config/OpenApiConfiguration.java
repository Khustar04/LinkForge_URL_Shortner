package com.linkforge.config;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.DateSchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.PathParameter;
import io.swagger.v3.oas.models.parameters.QueryParameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.docs.enabled", havingValue = "true")
class OpenApiConfiguration {
    private static final String BEARER = "bearerAuth";
    private static final String REPORT = "/api/v1/urls/{shortCode}/analytics";
    private static final Set<String> PUBLIC = Set.of("health", "login", "register", "redirect");
    private static final Map<String, String> REPORTS = Map.of(
            "daily", "Daily clicks in ascending UTC date order, including zero-count days",
            "referrers", "Sanitized referrer domains",
            "browsers", "Approximate browser families",
            "devices", "Approximate device categories",
            "os", "Approximate operating system families");

    @Bean
    OpenAPI linkForgeApi() {
        var components = new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")
                .description("Paste only the accessToken returned by login. Authorization is kept in memory."));
        return new OpenAPI().components(components).servers(List.of(new Server().url("/")))
                .info(new Info().title("LinkForge REST API").version("V2").description("""
                        Create and manage short links and inspect owner-only reports. V2 is the feature release.
                        The HTTP API remains under /api/v1. Try it out sends real requests to this server.

                        Register, log in, then paste accessToken into Authorize. Private operations use the verified
                        account. Foreign links are hidden with 404. All timestamps and report days use UTC.

                        Optional Redis limits use independent first-request windows (default 60 seconds).
                        Quotas below are configurable defaults. Attempts can count even when validation fails.
                        A 429 includes Retry-After. A missing route returns 404 RESOURCE_NOT_FOUND.
                        Unsupported methods return 405 METHOD_NOT_ALLOWED with Allow.
                        """));
    }

    @Bean
    OpenApiCustomizer linkForgeOperations() {
        return api -> {
            // Springdoc prunes unreferenced schemas before customizers run.
            ReportSchemas.register(api.getComponents());
            expandReports(api.getPaths());
            api.getPaths().forEach((path, item) -> item.readOperations().forEach(op -> describe(path, op)));
        };
    }

    // One MVC handler returns different DTOs for the root and five constrained group paths.
    private static void expandReports(Paths paths) {
        if (!paths.containsKey(REPORT) || paths.remove(REPORT + "/{group}") == null) {
            return;
        }
        paths.put(REPORT, report("summary", "Lifetime clicks and inclusive UTC windows ending today"));
        REPORTS.forEach((group, summary) -> paths.put(REPORT + "/" + group, report(group, summary)));
    }

    private static PathItem report(String group, String title) {
        var operation = new Operation().operationId(group).summary(title).addTagsItem("Analytics")
                .description("Owner only, including expired links. Deleted, anonymous and foreign links are hidden. "
                        + "Successful GET redirects are recorded asynchronously on a best-effort basis when enabled. "
                        + "Counts can lag or lose events. History stays readable with recording off.");
        if (group.equals("summary")) {
            operation.setDescription(operation.getDescription() + " Today, seven and thirty days include today. "
                    + "No events yields zero counts and null lastClickedAt.");
        } else {
            operation.addParametersItem(new QueryParameter().name("from").schema(new DateSchema())
                    .description("Inclusive UTC date YYYY-MM-DD. Defaults to six days before the end, capped by the range limit."));
            operation.addParametersItem(new QueryParameter().name("to").schema(new DateSchema())
                    .description("Inclusive UTC date, default today. No future or reversed dates. Maximum 90 days by default."));
            if (!group.equals("daily")) {
                operation.setDescription(operation.getDescription() + " Top 50 by count descending then label ascending. "
                        + "otherClicks sums omitted labels. Unknown denotes unavailable or unrecognized metadata.");
            }
        }
        return new PathItem().get(operation);
    }

    private static void describe(String path, Operation op) {
        String id = op.getOperationId();
        boolean analytics = path.startsWith(REPORT);
        boolean secured = !PUBLIC.contains(id);
        if (secured) {
            op.addSecurityItem(new SecurityRequirement().addList(BEARER));
        }
        // Explicit public parameters keep framework-injected principals out of the contract.
        if (!analytics) {
            op.setParameters(null);
        }
        if (path.contains("{shortCode}")) {
            op.addParametersItem(new PathParameter().name("shortCode").required(true)
                    .description("Exact case-sensitive code or alias.").example("Guide-42")
                    .schema(new StringSchema().pattern("^[A-Za-z0-9_-]{3,16}$")));
        }
        if (id.equals("list")) {
            op.addParametersItem(page("page", 0, 10000, 0, "Zero-based page number"));
            op.addParametersItem(page("size", 1, 100, 20, "Links per page"));
        }
        var responses = new ApiResponses();
        op.setResponses(responses);
        switch (id) {
            case "health" -> success(responses, 200, ref("Health"));
            case "register" -> success(responses, 201, ref("RegisterResponse"));
            case "login" -> success(responses, 200, ref("LoginResponse"))
                    .addHeaderObject("Pragma", header("Prevents caching", "no-cache"));
            case "currentUser" -> success(responses, 200, ref("CurrentUserResponse"));
            case "create" -> success(responses, 201, ref("CreateUrlResponse"));
            case "list" -> success(responses, 200, ref("UrlPageResponse"));
            case "getLink" -> success(responses, 200, ref("CreateUrlResponse"));
            case "deleteLink" -> success(responses, 204, null);
            case "redirect" -> success(responses, 302, null)
                    .addHeaderObject("Location", header("Exact stored destination", "https://example.org/guide"));
            case "summary" -> success(responses, 200, ref("ClickSummary"));
            case "daily" -> success(responses, 200, new ArraySchema().items(ref("DailyClicks")));
            case "devices", "referrers", "browsers", "os" -> success(responses, 200, ref("Breakdown"));
            default -> throw new IllegalStateException("Missing operation documentation for " + id);
        }
        if (secured) {
            error(responses, 401, "AUTHENTICATION_REQUIRED, INVALID_TOKEN")
                    .addHeaderObject("WWW-Authenticate", header("Bearer challenge", "Bearer"));
            error(responses, 403, "ACCESS_DENIED");
        }
        if (path.contains("{shortCode}")) {
            error(responses, 404, "URL_NOT_FOUND");
        }
        if (op.getRequestBody() != null) {
            op.getRequestBody().setRequired(true);
            error(responses, 415, "UNSUPPORTED_MEDIA_TYPE");
        }
        switch (id) {
            case "register" -> {
                error(responses, 400, "INVALID_NAME, INVALID_EMAIL, INVALID_PASSWORD, MALFORMED_JSON");
                error(responses, 409, "EMAIL_ALREADY_EXISTS");
            }
            case "login" -> {
                error(responses, 400, "INVALID_LOGIN_REQUEST, MALFORMED_JSON");
                error(responses, 401, "INVALID_CREDENTIALS, INVALID_TOKEN");
            }
            case "create" -> {
                var body = op.getRequestBody().getContent().get("application/json");
                String destination = "https://example.org/guide";
                body.addExamples("Random code", new Example().value(Map.of("originalUrl", destination)));
                body.addExamples("Custom alias", new Example().value(Map.of(
                        "originalUrl", destination, "customAlias", "Guide-42")));
                body.addExamples("Temporary alias", new Example().value(Map.of(
                        "originalUrl", destination, "customAlias", "Event-42", "expiresAt", "2030-06-01T12:00:00Z")));
                error(responses, 400, "INVALID_URL, INVALID_ALIAS, RESERVED_ALIAS, INVALID_EXPIRATION, MALFORMED_JSON");
                error(responses, 409, "ALIAS_ALREADY_EXISTS");
            }
            case "list" -> error(responses, 400, "INVALID_PAGINATION");
            case "redirect" -> error(responses, 410, "URL_DELETED, URL_EXPIRED")
                    .addHeaderObject("Cache-Control", header("Never cache lifecycle errors", "no-store"));
            default -> {
                if (analytics && !id.equals("summary")) {
                    error(responses, 400, "INVALID_DATE_RANGE");
                }
            }
        }
        if (!secured && !id.equals("login")) {
            error(responses, 401, "INVALID_TOKEN (only if an invalid bearer token is supplied)");
        }
        error(responses, 405, "METHOD_NOT_ALLOWED").addHeaderObject("Allow", new Header().schema(new StringSchema()));
        error(responses, 500, "INTERNAL_ERROR");
        if (!id.equals("health")) {
            limits(op, id, analytics);
        }
        String instance = path.replace("{shortCode}", "Guide-42");
        responses.forEach((status, response) -> {
            if (status.startsWith("4") || status.startsWith("5")) {
                int value = Integer.parseInt(status);
                response.getContent().get("application/problem+json").example(Map.of(
                        "type", "about:blank", "title", HttpStatus.valueOf(value).getReasonPhrase(),
                        "status", value, "detail", exampleDetail(value), "instance", instance,
                        "errorCode", response.getDescription().split("[, ]", 2)[0]));
            }
        });
    }

    private static void limits(Operation op, String id, boolean analytics) {
        boolean closed = Set.of("register", "login", "create").contains(id);
        String quota = switch (id) {
            case "register", "login" -> "5 per client IP";
            case "redirect" -> "120 per client IP across all codes";
            case "create", "deleteLink" -> "20 per account";
            case "getLink", "list" -> "60 per account";
            default -> null;
        };
        if (analytics) {
            quota = "30 per account shared across all six reports";
        }
        if (quota != null) {
            op.setDescription(op.getDescription() + "\n\nDefault quota when enabled: " + quota + " per window. "
                    + (closed ? "Limiter outage blocks this operation with 503."
                    : "Limiter outage allows normal processing with existing access checks."));
            error(op.getResponses(), 429, "RATE_LIMIT_EXCEEDED").addHeaderObject("Retry-After",
                    new Header().description("Remaining seconds rounded up.").schema(new IntegerSchema().minimum(BigDecimal.ONE)));
        }
        error(op.getResponses(), 503, "DATABASE_UNAVAILABLE" + (closed ? ", RATE_LIMITER_UNAVAILABLE" : "")
                + (id.equals("create") ? ", SHORT_CODE_GENERATION_FAILED" : ""));
    }

    private static QueryParameter page(String name, int min, int max, int value, String description) {
        var parameter = new QueryParameter();
        var schema = new IntegerSchema();
        schema.setMinimum(BigDecimal.valueOf(min));
        schema.setMaximum(BigDecimal.valueOf(max));
        schema.setDefault(value);
        parameter.name(name).description(description).schema(schema);
        return parameter;
    }

    static Schema<?> ref(String name) {
        return new Schema<>().$ref("#/components/schemas/" + name);
    }

    private static Header header(String description, String example) {
        return new Header().description(description).schema(new StringSchema().example(example));
    }

    private static ApiResponse success(ApiResponses responses, int status, Schema<?> schema) {
        var result = new ApiResponse().description(HttpStatus.valueOf(status).getReasonPhrase());
        if (schema != null) {
            result.content(new Content().addMediaType("application/json", new MediaType().schema(schema)));
        }
        if (status == 302 || status == 204 || (status == 200 && !"#/components/schemas/Health".equals(schema.get$ref()))) {
            result.addHeaderObject("Cache-Control", header("Do not cache", "no-store"));
        }
        responses.addApiResponse(Integer.toString(status), result);
        return result;
    }

    private static String exampleDetail(int status) {
        return switch (status) {
            case 401 -> "Provide valid authentication.";
            case 404 -> "No URL exists for this short code.";
            case 429 -> "Too many requests. Please try again later.";
            case 503 -> "Database connection unavailable. Please try again.";
            default -> HttpStatus.valueOf(status).getReasonPhrase();
        };
    }

    private static ApiResponse error(ApiResponses responses, int status, String codes) {
        var result = new ApiResponse().description(codes).content(new Content().addMediaType("application/problem+json",
                new MediaType().schema(ref("ProblemDetail"))));
        responses.addApiResponse(Integer.toString(status), result);
        return result;
    }
}
