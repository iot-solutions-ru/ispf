package com.ispf.server.tenant.matrix;

import com.ispf.core.object.ObjectType;
import org.springframework.context.ApplicationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds one cross-tenant probe per route: path variables, identity-like query parameters and request
 * body fields are filled with tenant B identifiers; everything else gets a neutral value.
 */
final class ProbeFactory {

    enum Coverage {
        /** At least one tenant B identifier is sent and every path variable is a seeded B identifier. */
        TARGETED,
        /** The route takes no identifying input; only the leak and mutation checks apply. */
        NO_INPUT,
        /** A path variable has no tenant B fixture; the route needs an allowlist entry. */
        UNSEEDED
    }

    record Route(String method, String pattern, HandlerMethod handler) {
        String key() {
            return method + " " + pattern;
        }

        boolean mutating() {
            return !"GET".equals(method) && !"HEAD".equals(method) && !"OPTIONS".equals(method);
        }
    }

    record Probe(
            Route route,
            Coverage coverage,
            String uri,
            Map<String, List<String>> query,
            String body,
            String multipartName,
            Set<String> unseeded,
            String requestText
    ) {
    }

    private static final Pattern PATH_VARIABLE = Pattern.compile("\\{(\\*?)([A-Za-z0-9_.-]+)(?::[^}]*)?}");
    private static final Set<String> NON_TENANT_IDS = Set.of(
            "driverid", "pointid", "nodeid", "functionid", "peerid", "shiftid", "locale", "format", "bucket",
            "field", "timezone", "kind", "entitykind", "haystackkind", "category", "status", "scope", "version",
            "connectorid", "messageid", "eventid", "correlationid", "requestid", "frameid", "turnid"
    );

    private final CrossTenantFixture fixture;
    static final List<String> ANY_METHOD = List.of("GET", "POST", "PUT", "PATCH", "DELETE");

    private final ObjectMapper objectMapper;
    private final DefaultParameterNameDiscoverer names = new DefaultParameterNameDiscoverer();

    ProbeFactory(CrossTenantFixture fixture, ObjectMapper objectMapper) {
        this.fixture = fixture;
        this.objectMapper = objectMapper;
    }

    /**
     * Every MVC route registered in the context (controllers and actuator), one entry per HTTP method. A mapping
     * without a method condition answers every method, so it is probed as each of {@link #ANY_METHOD}.
     */
    static List<Route> discover(ApplicationContext context) {
        Map<String, Route> routes = new LinkedHashMap<>();
        for (RequestMappingInfoHandlerMapping mapping
                : context.getBeansOfType(RequestMappingInfoHandlerMapping.class).values()) {
            for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : mapping.getHandlerMethods().entrySet()) {
                RequestMappingInfo info = entry.getKey();
                Set<String> methods = new TreeSet<>();
                info.getMethodsCondition().getMethods().forEach(m -> methods.add(m.name()));
                if (methods.isEmpty()) {
                    methods.addAll(ANY_METHOD);
                }
                for (String pattern : info.getPatternValues()) {
                    for (String method : methods) {
                        Route route = new Route(method, pattern, entry.getValue());
                        routes.putIfAbsent(route.key(), route);
                    }
                }
            }
        }
        List<Route> sorted = new ArrayList<>(routes.values());
        sorted.sort((a, b) -> a.key().compareTo(b.key()));
        return sorted;
    }

    Probe build(Route route) {
        Set<String> unseeded = new LinkedHashSet<>();
        boolean[] targeted = {false};
        Matcher matcher = PATH_VARIABLE.matcher(route.pattern());
        StringBuilder uri = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(2);
            Optional<String> seeded = pathVariable(name, route.pattern());
            String value;
            if (seeded.isPresent()) {
                value = seeded.get();
                targeted[0] = true;
            } else {
                unseeded.add(name);
                value = "xt-unseeded-" + fixture.suffix;
            }
            matcher.appendReplacement(uri, Matcher.quoteReplacement(
                    UriUtils.encodePathSegment(value, StandardCharsets.UTF_8)));
        }
        matcher.appendTail(uri);

        Map<String, List<String>> query = new LinkedHashMap<>();
        String body = null;
        String multipartName = null;
        for (MethodParameter parameter : route.handler().getMethodParameters()) {
            parameter.initParameterNameDiscovery(names);
            Class<?> type = parameter.nestedIfOptional().getNestedParameterType();
            RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
            RequestPart requestPart = parameter.getParameterAnnotation(RequestPart.class);
            if (MultipartFile.class.isAssignableFrom(type)) {
                multipartName = requestPart != null && !requestPart.name().isBlank() ? requestPart.name()
                        : requestParam != null && !requestParam.name().isBlank() ? requestParam.name()
                        : parameter.getParameterName();
                continue;
            }
            if (requestParam != null) {
                String name = !requestParam.name().isBlank() ? requestParam.name() : parameter.getParameterName();
                if (name == null || Map.class.isAssignableFrom(type)) {
                    continue;
                }
                boolean required = requestParam.required() && ValueConstants.DEFAULT_NONE.equals(requestParam.defaultValue())
                        && !parameter.isOptional();
                Optional<Object> identity = queryOverride(route.key(), name).or(() -> identity(name, route.pattern()));
                if (identity.isPresent()) {
                    targeted[0] = true;
                    query.put(name, List.of(scalar(identity.get())));
                } else if (required) {
                    query.put(name, List.of(neutralQueryValue(name, type, route.pattern())));
                }
                continue;
            }
            if (parameter.hasParameterAnnotation(RequestBody.class)) {
                Optional<Object> override = bodyOverride(route.key());
                override.ifPresent(ignored -> targeted[0] = true);
                Object sample = override.orElseGet(() -> topLevelBody(parameter.getNestedGenericParameterType(), type,
                        route.pattern(), targeted));
                body = sample instanceof String raw ? raw : write(sample);
            }
        }
        Coverage coverage = !unseeded.isEmpty() ? Coverage.UNSEEDED
                : targeted[0] ? Coverage.TARGETED : Coverage.NO_INPUT;
        StringBuilder requestText = new StringBuilder(UriUtils.decode(uri.toString(), StandardCharsets.UTF_8));
        query.forEach((name, values) -> requestText.append(' ').append(name).append('=').append(String.join(",", values)));
        if (body != null) {
            requestText.append(' ').append(body);
        }
        return new Probe(route, coverage, uri.toString(), query, body, multipartName, unseeded, requestText.toString());
    }

    AbstractMockHttpServletRequestBuilder<?> request(Probe probe, String token) {
        AbstractMockHttpServletRequestBuilder<?> builder;
        HttpMethod method = HttpMethod.valueOf(probe.route().method());
        if (probe.multipartName() != null) {
            MockMultipartHttpServletRequestBuilder multipart = MockMvcRequestBuilders.multipart(method, probe.uri());
            multipart.file(new MockMultipartFile(probe.multipartName(), "xt-probe.txt", "text/plain",
                    fixture.probeToken.getBytes(StandardCharsets.UTF_8)));
            builder = multipart;
        } else {
            var plain = MockMvcRequestBuilders.request(method, probe.uri());
            if (probe.body() != null) {
                plain.contentType(MediaType.APPLICATION_JSON).content(probe.body());
            }
            builder = plain;
        }
        probe.query().forEach((name, values) -> builder.param(name, values.toArray(String[]::new)));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    /** Hand-written bodies for routes whose synthesized body would stop at validation before any tenant check. */
    private Optional<Object> bodyOverride(String routeKey) {
        return Optional.ofNullable(switch (routeKey) {
            case "POST /api/v1/platform/packages/import" -> CrossTenantFixture.bundle(fixture.platformAppId, fixture.probeToken);
            case "POST /api/v1/workflows/instances/{instanceId}/signal" ->
                    Map.of("signal", CrossTenantFixture.WORKFLOW_SIGNAL, "operatorId", fixture.probeToken);
            case "POST /api/v1/workflows/signal" -> Map.of("workflowPath", fixture.bWorkflowPath,
                    "signal", CrossTenantFixture.WORKFLOW_SIGNAL, "operatorId", fixture.probeToken);
            default -> null;
        });
    }

    /**
     * Query values the generic filler would not aim at tenant B, or would reject before the tenant check.
     * Archive export parses {@code format} only after the scoped read, so a real format lets a leaked
     * payload leave as CSV instead of dying in {@code ReportExportFormat.parse}.
     */
    private Optional<Object> queryOverride(String routeKey, String name) {
        if ("POST /api/v1/platform/packages/import".equals(routeKey) && "packageId".equals(name)) {
            return Optional.of(fixture.platformAppId);
        }
        if ("GET /api/v1/reports/by-path/archive/{id}/export".equals(routeKey) && "format".equals(name)) {
            return Optional.of("csv");
        }
        return Optional.empty();
    }

    Optional<String> pathVariable(String name, String pattern) {
        String lower = name.toLowerCase(Locale.ROOT);
        String route = pattern.toLowerCase(Locale.ROOT);
        return Optional.ofNullable(switch (lower) {
            case "tenantid" -> fixture.tenantB;
            case "username" -> fixture.usersB.get(CrossTenantFixture.Role.OPERATOR);
            case "appid" -> fixture.bAppId;
            case "sessionid" -> fixture.bSessionId;
            case "instanceid" -> fixture.bWorkflowInstanceId;
            case "docid" -> route.startsWith("/api/v1/operator-apps/") ? fixture.bAppDocId
                    : route.startsWith("/api/v1/ai/agent/sessions/") ? fixture.bSessionDocId : null;
            case "formulaid" -> fixture.bFormulaId;
            case "functionid" -> route.startsWith("/api/v1/platform/analytics/catalog/") ? fixture.bFormulaId : null;
            case "id" -> {
                if (route.startsWith("/api/v1/alarm-shelves/requests/{")) {
                    yield fixture.bShelfRequestId;
                }
                if (route.startsWith("/api/v1/alarm-shelves/{")) {
                    yield fixture.bShelfId;
                }
                if (route.startsWith("/api/v1/blueprints/{") || route.startsWith("/api/v1/instance-types/{")) {
                    yield fixture.bBlueprintId;
                }
                if (route.startsWith("/api/v1/singleton-blueprints/{")) {
                    yield fixture.bSingletonBlueprintId;
                }
                if (route.startsWith("/api/v1/mixin-blueprints/{")) {
                    yield fixture.bMixinBlueprintId;
                }
                if (route.startsWith("/api/v1/platform/change-sets/{")) {
                    yield fixture.bChangeSetId;
                }
                if (route.startsWith("/api/v1/reports/by-path/archive/")) {
                    yield fixture.bReportArchiveId;
                }
                yield null;
            }
            case "name" -> {
                if (route.startsWith("/api/v1/blueprints/by-name/") || route.startsWith("/api/v1/instance-types/by-name/")) {
                    yield fixture.bBlueprintName;
                }
                if (route.startsWith("/api/v1/singleton-blueprints/by-name/")) {
                    yield fixture.bSingletonBlueprintName;
                }
                if (route.startsWith("/api/v1/mixin-blueprints/by-name/")) {
                    yield fixture.bMixinBlueprintName;
                }
                yield route.startsWith("/api/v1/security/roles/") ? fixture.bRoleName : null;
            }
            default -> null;
        });
    }

    /** Tenant B value for a parameter or field whose name identifies a tenant resource. */
    Optional<Object> identity(String name, String pattern) {
        String n = name.toLowerCase(Locale.ROOT);
        if (NON_TENANT_IDS.contains(n)) {
            return Optional.empty();
        }
        Object value;
        if (n.contains("tenant")) {
            value = fixture.tenantB;
        } else if (n.equals("path")) {
            value = typedPath(pattern);
        } else if (n.equals("paths") || n.equals("objectpaths")) {
            value = List.of(fixture.bDevicePath, fixture.bWorkflowPath);
        } else if (n.equals("parentpath") || n.equals("parent") || n.equals("localparentpath")) {
            value = fixture.bFolders.getOrDefault(ObjectType.DEVICES, fixture.bRoot + ".devices");
        } else if (n.equals("rootpath") || n.equals("scopepath") || n.endsWith("prefix")) {
            value = fixture.bRoot;
        } else if (n.equals("workflowpath")) {
            value = fixture.bWorkflowPath;
        } else if (n.endsWith("path")) {
            value = fixture.bDevicePath;
        } else if (n.equals("username") || n.equals("user") || n.equals("operatorid") || n.equals("owner")) {
            value = fixture.usersB.get(CrossTenantFixture.Role.OPERATOR);
        } else if (n.equals("appid") || n.equals("applicationid") || n.equals("operatorappid") || n.equals("packageid")) {
            value = fixture.bAppId;
        } else if (n.equals("sessionid")) {
            value = fixture.bSessionId;
        } else if (n.equals("instanceid")) {
            value = fixture.bWorkflowInstanceId;
        } else if (n.equals("templateid") || n.contains("blueprintid") || n.equals("modelid")) {
            value = fixture.bBlueprintId;
        } else if (n.equals("shelfid")) {
            value = fixture.bShelfId;
        } else if (n.equals("scheduleid")) {
            value = fixture.bScheduleId;
        } else if (n.equals("changesetid")) {
            value = fixture.bChangeSetId;
        } else if (n.equals("formulaid")) {
            value = fixture.bFormulaId;
        } else if (n.equals("docid") || n.equals("documentid")) {
            value = fixture.bAppDocId;
        } else if (n.equals("id") || n.endsWith("id")) {
            value = fixture.bDeviceId;
        } else {
            value = null;
        }
        return Optional.ofNullable(value);
    }

    String typedPath(String pattern) {
        String route = pattern.toLowerCase(Locale.ROOT);
        if (route.startsWith("/api/v1/alert-rules")) {
            return fixture.bAlertRulePath;
        }
        if (route.startsWith("/api/v1/correlators")) {
            return fixture.bCorrelatorPath;
        }
        if (route.startsWith("/api/v1/credentials")) {
            return fixture.bCredentialPath;
        }
        if (route.startsWith("/api/v1/workflows")) {
            return fixture.bWorkflowPath;
        }
        Map<String, ObjectType> byPrefix = Map.of(
                "/api/v1/event-filters", ObjectType.EVENT_FILTER,
                "/api/v1/dashboards", ObjectType.DASHBOARD,
                "/api/v1/reports", ObjectType.REPORT,
                "/api/v1/mimics", ObjectType.MIMIC,
                "/api/v1/platform-schedules", ObjectType.SCHEDULE,
                "/api/v1/data-sources", ObjectType.DATA_SOURCE,
                "/api/v1/sql-bindings", ObjectType.BINDING,
                "/api/v1/migrations", ObjectType.MIGRATION
        );
        for (Map.Entry<String, ObjectType> entry : byPrefix.entrySet()) {
            if (route.startsWith(entry.getKey()) && fixture.bTyped.containsKey(entry.getValue())) {
                return fixture.bTyped.get(entry.getValue());
            }
        }
        return fixture.bDevicePath;
    }

    private String neutralQueryValue(String name, Class<?> type, String pattern) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.equals("name")) {
            String route = pattern.toLowerCase(Locale.ROOT);
            if (route.contains("/variables")) {
                return CrossTenantFixture.SECRET_VARIABLE;
            }
            if (route.contains("/events")) {
                return CrossTenantFixture.EVENT_NAME;
            }
        }
        if (n.equals("eventname")) {
            return CrossTenantFixture.EVENT_NAME;
        }
        if (n.equals("q")) {
            return fixture.bDeviceName;
        }
        Object neutral = neutral(type, n);
        return neutral == null ? fixture.probeToken : scalar(neutral);
    }

    private Object topLevelBody(Type genericType, Class<?> type, String pattern, boolean[] targeted) {
        if (type == String.class) {
            return "{}";
        }
        if (type == Object.class || Map.class.isAssignableFrom(type) || type.getName().startsWith("tools.jackson")
                || type.getName().startsWith("com.fasterxml")) {
            targeted[0] = true;
            Map<String, Object> generic = new LinkedHashMap<>();
            for (String key : List.of("path", "objectPath", "parentPath", "targetObjectPath", "tenantId", "id",
                    "username", "appId", "sessionId")) {
                identity(key, pattern).ifPresent(value -> generic.put(key, value));
            }
            generic.put("name", fixture.probeToken);
            generic.put("rows", List.of(Map.of("value", fixture.probeToken)));
            return generic;
        }
        return sample(genericType, type, "", pattern, 0, targeted);
    }

    /** JSON-compatible sample for a body type; identity-named fields get tenant B values. */
    Object sample(Type genericType, Class<?> type, String fieldName, String pattern, int depth, boolean[] targeted) {
        if (!fieldName.isEmpty()) {
            Optional<Object> identity = identity(fieldName, pattern);
            if (identity.isPresent()) {
                Object value = identity.get();
                if (Collection.class.isAssignableFrom(type) || type.isArray()) {
                    targeted[0] = true;
                    return value instanceof Collection<?> ? value : List.of(value);
                }
                if (type == String.class || type == Object.class || type == UUID.class) {
                    targeted[0] = true;
                    return value instanceof Collection<?> list ? String.join(",", list.stream().map(String::valueOf).toList()) : value;
                }
            }
        }
        if (type.getSimpleName().contains("DataRecord")) {
            return Map.of("rows", List.of(Map.of("value", fixture.probeToken)));
        }
        Object neutral = neutral(type, fieldName.toLowerCase(Locale.ROOT));
        if (neutral != null) {
            return neutral;
        }
        if (depth > 3) {
            return null;
        }
        if (Collection.class.isAssignableFrom(type) || type.isArray()) {
            return List.of();
        }
        if (Map.class.isAssignableFrom(type)) {
            return Map.of();
        }
        if (type == Object.class || type.isInterface() || type.getName().startsWith("java.")) {
            return null;
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        if (type.isRecord()) {
            for (RecordComponent component : type.getRecordComponents()) {
                Object value = sample(component.getGenericType(), component.getType(), component.getName(),
                        pattern, depth + 1, targeted);
                if (value != null) {
                    fields.put(component.getName(), value);
                }
            }
            return fields;
        }
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || Modifier.isTransient(field.getModifiers())
                        || field.isSynthetic()) {
                    continue;
                }
                Object value = sample(field.getGenericType(), field.getType(), field.getName(), pattern, depth + 1,
                        targeted);
                if (value != null) {
                    fields.putIfAbsent(field.getName(), value);
                }
            }
        }
        return fields;
    }

    private Object neutral(Class<?> type, String lowerName) {
        if (type == String.class) {
            if (lowerName.equals("name") || lowerName.endsWith("name")) {
                return "xtprobe" + fixture.suffix;
            }
            return lowerName.isEmpty() ? null : fixture.probeToken;
        }
        if (type == boolean.class || type == Boolean.class) {
            return false;
        }
        if (type == int.class || type == Integer.class || type == long.class || type == Long.class
                || type == short.class || type == Short.class) {
            return 10;
        }
        if (type == double.class || type == Double.class || type == float.class || type == Float.class) {
            return 1.0;
        }
        if (type == Instant.class) {
            return Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        }
        if (type == UUID.class) {
            return UUID.randomUUID().toString();
        }
        if (type.isEnum()) {
            Object[] constants = type.getEnumConstants();
            for (Object constant : constants) {
                if ("DEVICE".equals(((Enum<?>) constant).name())) {
                    return "DEVICE";
                }
            }
            return constants.length > 0 ? ((Enum<?>) constants[0]).name() : null;
        }
        return null;
    }

    String scalar(Object value) {
        if (value instanceof Collection<?> list) {
            return String.join(",", list.stream().map(String::valueOf).toList());
        }
        return String.valueOf(value);
    }

    String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
