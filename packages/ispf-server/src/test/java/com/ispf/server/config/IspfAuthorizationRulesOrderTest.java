package com.ispf.server.config;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Spring Security applies the first matching rule. A rule that an earlier, broader rule with different access
 * fully covers is dead code, and the access it declares is not enforced.
 */
class IspfAuthorizationRulesOrderTest {

    private static final List<Rule> RULES = new ArrayList<>();

    @BeforeAll
    static void recordRules() {
        AuthorizeHttpRequestsConfigurer<?>.AuthorizationManagerRequestMatcherRegistry[] registry =
                new AuthorizeHttpRequestsConfigurer.AuthorizationManagerRequestMatcherRegistry[1];
        AuthorizeHttpRequestsConfigurer<?>.AuthorizedUrl authorizedUrl = mock(
                AuthorizeHttpRequestsConfigurer.AuthorizedUrl.class,
                invocation -> {
                    Rule rule = RULES.getLast();
                    rule.access = invocation.getMethod().getName() + describe(invocation.getArguments());
                    return registry[0];
                }
        );
        registry[0] = mock(
                AuthorizeHttpRequestsConfigurer.AuthorizationManagerRequestMatcherRegistry.class,
                invocation -> {
                    if (!"requestMatchers".equals(invocation.getMethod().getName())) {
                        return null;
                    }
                    Rule rule = new Rule(RULES.size());
                    for (Object argument : invocation.getArguments()) {
                        if (argument instanceof HttpMethod method) {
                            rule.method = method;
                        } else if (argument instanceof String pattern) {
                            rule.patterns.add(pattern);
                        } else if (argument instanceof String[] patterns) {
                            rule.patterns.addAll(Arrays.asList(patterns));
                        } else {
                            rule.customMatcher = true;
                        }
                    }
                    RULES.add(rule);
                    return authorizedUrl;
                }
        );
        IspfAuthorizationRules.apply(registry[0]);
        assertThat(RULES).as("recorded rules").hasSizeGreaterThan(20);
        assertThat(RULES).allSatisfy(rule -> assertThat(rule.access).as("access of rule " + rule.index).isNotNull());
    }

    @Test
    void noRuleIsShadowedByAnEarlierRuleWithDifferentAccess() {
        List<String> shadowed = new ArrayList<>();
        for (Rule later : RULES) {
            for (String pattern : later.patterns) {
                String sample = samplePath(pattern);
                RULES.stream()
                        .filter(earlier -> earlier.index < later.index)
                        .filter(earlier -> earlier.covers(later.method, sample))
                        .findFirst()
                        .filter(earlier -> !earlier.access.equals(later.access))
                        .ifPresent(earlier -> shadowed.add(later + " is unreachable behind " + earlier));
            }
        }
        assertThat(shadowed).isEmpty();
    }

    @Test
    void alarmShelfApprovalIsAdminOnly() {
        assertThat(firstMatch(HttpMethod.POST, "/api/v1/alarm-shelves/requests/r1/approve").access)
                .isEqualTo(firstMatch(HttpMethod.GET, "/api/v1/audit/events").access);
        assertThat(firstMatch(HttpMethod.POST, "/api/v1/alarm-shelves/requests/r1/reject").access)
                .isEqualTo(firstMatch(HttpMethod.GET, "/api/v1/audit/events").access);
        assertThat(firstMatch(HttpMethod.POST, "/api/v1/alarm-shelves/requests").access)
                .isNotEqualTo(firstMatch(HttpMethod.GET, "/api/v1/audit/events").access);
    }

    private static Rule firstMatch(HttpMethod method, String path) {
        return RULES.stream()
                .filter(rule -> rule.matches(method, path))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no rule for " + method + " " + path));
    }

    /** A concrete path the pattern matches: each wildcard segment becomes literal segments. */
    private static String samplePath(String pattern) {
        return pattern.replace("/**", "/s1/s2").replaceAll("\\{[^}/]+}", "s0").replace("*", "s0");
    }

    private static String describe(Object[] arguments) {
        List<String> parts = new ArrayList<>();
        for (Object argument : arguments) {
            if (argument instanceof String[] values) {
                parts.add(new TreeSet<>(Arrays.asList(values)).toString());
            } else {
                parts.add(String.valueOf(argument));
            }
        }
        return parts.toString();
    }

    private static final class Rule {
        private final int index;
        private final List<String> patterns = new ArrayList<>();
        private HttpMethod method;
        private boolean customMatcher;
        private String access;

        private Rule(int index) {
            this.index = index;
        }

        /** True when this rule takes every request of {@code otherMethod} to {@code path}. */
        boolean covers(HttpMethod otherMethod, String path) {
            if (customMatcher || (method != null && !Objects.equals(method, otherMethod))) {
                return false;
            }
            return matchesPath(path);
        }

        boolean matches(HttpMethod requestMethod, String path) {
            if (customMatcher || (method != null && !method.equals(requestMethod))) {
                return false;
            }
            return matchesPath(path);
        }

        private boolean matchesPath(String path) {
            PathContainer container = PathContainer.parsePath(path);
            for (String pattern : patterns) {
                PathPattern parsed = PathPatternParser.defaultInstance.parse(pattern);
                if (parsed.matches(container)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public String toString() {
            return "#" + index + " " + (method != null ? method + " " : "") + patterns + " " + access;
        }
    }
}
