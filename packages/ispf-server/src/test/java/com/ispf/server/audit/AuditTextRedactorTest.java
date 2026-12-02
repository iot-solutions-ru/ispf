package com.ispf.server.audit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AuditTextRedactorTest {

    @Test
    void masksUserInfoInUrls() {
        assertThat(AuditTextRedactor.redact(
                "fatal: could not read from https://deploy:ghs_s3cr3tValue@github.com/acme/app.git"))
                .isEqualTo("fatal: could not read from https://[REDACTED]@github.com/acme/app.git")
                .doesNotContain("ghs_s3cr3tValue")
                .doesNotContain("deploy:");
        assertThat(AuditTextRedactor.redact("clone https://oauth2:glpat-abc@gitlab.example.com/x.git failed"))
                .isEqualTo("clone https://[REDACTED]@gitlab.example.com/x.git failed");
        assertThat(AuditTextRedactor.redact("ssh://git:pw@host:22/repo"))
                .isEqualTo("ssh://[REDACTED]@host:22/repo");
    }

    @Test
    void masksSecretQueryParameters() {
        String redacted = AuditTextRedactor.redact(
                "GET https://api.github.com/repos/a/b/contents/bundle.json?ref=main&access_token=abc123XYZ&x=1 -> 401");

        assertThat(redacted)
                .contains("?ref=main&access_token=[REDACTED]&x=1")
                .doesNotContain("abc123XYZ");
        assertThat(AuditTextRedactor.redact("https://h/p?private_token=tok&sig=s1"))
                .isEqualTo("https://h/p?private_token=[REDACTED]&sig=[REDACTED]");
    }

    @Test
    void masksAuthorizationHeadersAndBearerTokens() {
        assertThat(AuditTextRedactor.redact("request failed, Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.e30.sig"))
                .isEqualTo("request failed, Authorization: Bearer [REDACTED]");
        assertThat(AuditTextRedactor.redact("headers={authorization=Basic dXNlcjpwYXNz, accept=json}"))
                .isEqualTo("headers={authorization=Basic [REDACTED], accept=json}");
        assertThat(AuditTextRedactor.redact("{\"Authorization\":\"token ghp_abcdefghijklmnopqrstuvwxyz0123\"}"))
                .doesNotContain("ghp_abcdefghijklmnopqrstuvwxyz0123");
        assertThat(AuditTextRedactor.redact("sent bearer abcdefgh12345678 upstream"))
                .isEqualTo("sent bearer [REDACTED] upstream");
    }

    @Test
    void masksBareProviderTokens() {
        assertThat(AuditTextRedactor.redact("token ghp_abcdefghijklmnopqrstuvwxyz0123 is expired"))
                .doesNotContain("ghp_abcdefghijklmnopqrstuvwxyz0123");
        assertThat(AuditTextRedactor.redact("github_pat_11ABCDEFG0123456789_abcdefghijklmnop rejected"))
                .isEqualTo("[REDACTED] rejected");
    }

    @Test
    void leavesOrdinaryMessagesUntouched() {
        String message = "objects[0]: parentPath is required; see https://github.com/acme/app/blob/main/bundle.json";
        assertThat(AuditTextRedactor.redact(message)).isEqualTo(message);
        assertThat(AuditTextRedactor.redact("Bundle version not found: 0.9.0")).isEqualTo("Bundle version not found: 0.9.0");
        assertThat(AuditTextRedactor.redact(null)).isNull();
    }
}
