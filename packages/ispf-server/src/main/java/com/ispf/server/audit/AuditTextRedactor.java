package com.ispf.server.audit;

import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masks credentials in free text (exception messages, remote error bodies) before it is written to
 * the append-only audit log, where it can never be removed again.
 */
public final class AuditTextRedactor {

    public static final String MASK = "[REDACTED]";

    /** {@code scheme://user:secret@host} and {@code scheme://token@host}. */
    private static final Pattern URL_USERINFO = Pattern.compile(
            "(?i)\\b([a-z][a-z0-9+.-]*://)[^/\\s@?#\"'<>]+@");

    private static final Pattern SECRET_PARAM = Pattern.compile(
            "(?i)([?&;\\s\"']"
                    + "(?:access_token|refresh_token|id_token|private_token|token|api_key|apikey|private_key|privatekey|secret_key|access_key"
                    + "|password|passwd|pwd|secret|client_secret|sig|signature|x-amz-signature|x-amz-credential)"
                    + "=)[^&\\s\"'<>#]+");

    /** JSON string fields such as {@code "token":"abc"} or {@code "apiKey" : "abc"}. Generic {@code key} is not listed. */
    private static final Pattern JSON_SECRET_FIELD = Pattern.compile(
            "(?i)(\"(?:access_token|refresh_token|id_token|private_token|token|api_?key|private_?key|secret_?key"
                    + "|access_?key|password|passwd|pwd|secret|client_?secret|credentials?)\"\\s*:\\s*\")"
                    + "(?:[^\"\\\\]|\\\\.)*\"");

    /** {@code Authorization: Bearer abc}, {@code authorization=Basic abc}, {@code "Authorization":"token abc"}. */
    private static final Pattern AUTHORIZATION = Pattern.compile(
            "(?i)\\b((?:proxy-)?authorization\"?\\s*[:=]\\s*\"?)"
                    + "(?:(bearer|basic|token|digest)\\s+)?[^\\s,;\"'<>]+");

    private static final Pattern BEARER = Pattern.compile("(?i)\\b(bearer)\\s+[A-Za-z0-9._~+/=-]{8,}");

    /** GitHub / GitLab / Bitbucket token formats that may appear without any key name. */
    private static final Pattern KNOWN_TOKEN = Pattern.compile(
            "\\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|glpat-[A-Za-z0-9_-]{20,}"
                    + "|ATBB[A-Za-z0-9]{20,})");

    private AuditTextRedactor() {
    }

    public static String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = URL_USERINFO.matcher(text).replaceAll("$1" + MASK + "@");
        result = replace(AUTHORIZATION, result, m -> m.group(1) + (m.group(2) != null ? m.group(2) + " " : "") + MASK);
        result = BEARER.matcher(result).replaceAll("$1 " + MASK);
        result = JSON_SECRET_FIELD.matcher(result).replaceAll("$1" + MASK + "\"");
        result = SECRET_PARAM.matcher(result).replaceAll("$1" + Matcher.quoteReplacement(MASK));
        result = KNOWN_TOKEN.matcher(result).replaceAll(Matcher.quoteReplacement(MASK));
        return result;
    }

    private static String replace(Pattern pattern, String text, Function<Matcher, String> replacement) {
        Matcher matcher = pattern.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement.apply(matcher)));
        }
        matcher.appendTail(out);
        return out.toString();
    }
}
