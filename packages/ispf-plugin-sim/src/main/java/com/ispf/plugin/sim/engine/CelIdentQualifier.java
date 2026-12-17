package com.ispf.plugin.sim.engine;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Rewrites bare sim attribute identifiers to {@code prefix.ident} for CEL evaluation.
 * Leaves functions, numeric exponents, string/bytes prefixes, and comprehension binders alone.
 */
final class CelIdentQualifier {
    private static final Set<String> RESERVED = Set.of(
            "true", "false", "null", "in", "as", "break", "const", "continue", "else",
            "for", "function", "if", "import", "let", "loop", "package", "namespace",
            "return", "var", "void", "while", "context", "self", "parent", "input", "payload"
    );
    private static final Set<String> COMPREHENSIONS = Set.of(
            "exists", "exists_one", "all", "filter", "map"
    );

    private CelIdentQualifier() {
    }

    static String qualify(String expression, String prefix) {
        if (expression == null || expression.isBlank()) {
            return expression;
        }
        StringBuilder out = new StringBuilder(expression.length() + 16);
        boolean inSingle = false;
        boolean inDouble = false;
        boolean rawLiteral = false; // r"..." / R'...' — backslash does not escape the terminator
        int parenDepth = 0;
        Deque<BinderScope> binders = new ArrayDeque<>();
        Map<String, Integer> binderCounts = new HashMap<>();
        String pendingComprehension = null;

        for (int i = 0; i < expression.length(); ) {
            char c = expression.charAt(i);
            if (inSingle) {
                out.append(c);
                if (rawLiteral) {
                    if (c == '\'') {
                        inSingle = false;
                        rawLiteral = false;
                    }
                } else if (c == '\\' && i + 1 < expression.length()) {
                    out.append(expression.charAt(++i));
                } else if (c == '\'') {
                    inSingle = false;
                }
                i++;
                continue;
            }
            if (inDouble) {
                out.append(c);
                if (rawLiteral) {
                    if (c == '"') {
                        inDouble = false;
                        rawLiteral = false;
                    }
                } else if (c == '\\' && i + 1 < expression.length()) {
                    out.append(expression.charAt(++i));
                } else if (c == '"') {
                    inDouble = false;
                }
                i++;
                continue;
            }
            if (c == '\'') {
                inSingle = true;
                out.append(c);
                i++;
                continue;
            }
            if (c == '"') {
                inDouble = true;
                out.append(c);
                i++;
                continue;
            }
            if (c == '(') {
                parenDepth++;
                out.append(c);
                i++;
                if (pendingComprehension != null) {
                    int j = i;
                    while (j < expression.length() && Character.isWhitespace(expression.charAt(j))) {
                        j++;
                    }
                    if (j < expression.length() && (Character.isLetter(expression.charAt(j)) || expression.charAt(j) == '_')) {
                        int start = j;
                        j++;
                        while (j < expression.length()) {
                            char n = expression.charAt(j);
                            if (Character.isLetterOrDigit(n) || n == '_') {
                                j++;
                            } else {
                                break;
                            }
                        }
                        String binder = expression.substring(start, j);
                        out.append(expression, i, j);
                        i = j;
                        binders.push(new BinderScope(binder, parenDepth));
                        binderCounts.merge(binder, 1, Integer::sum);
                    }
                    pendingComprehension = null;
                }
                continue;
            }
            if (c == ')') {
                parenDepth = Math.max(0, parenDepth - 1);
                while (!binders.isEmpty() && binders.peek().openDepth > parenDepth) {
                    String name = binders.pop().name;
                    binderCounts.computeIfPresent(name, (k, v) -> v <= 1 ? null : v - 1);
                }
                out.append(c);
                i++;
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int start = i;
                i++;
                while (i < expression.length()) {
                    char n = expression.charAt(i);
                    if (Character.isLetterOrDigit(n) || n == '_') {
                        i++;
                    } else {
                        break;
                    }
                }
                String ident = expression.substring(start, i);
                boolean afterDot = start > 0 && expression.charAt(start - 1) == '.';
                boolean continuesNumber = start > 0 && (Character.isDigit(expression.charAt(start - 1))
                        || (expression.charAt(start - 1) == '.'
                        && start > 1
                        && Character.isDigit(expression.charAt(start - 2))));
                int j = i;
                while (j < expression.length() && Character.isWhitespace(expression.charAt(j))) {
                    j++;
                }
                boolean isFunction = j < expression.length() && expression.charAt(j) == '(';
                boolean stringPrefix = isStringLiteralPrefix(ident)
                        && j < expression.length()
                        && (expression.charAt(j) == '"' || expression.charAt(j) == '\'');
                if (stringPrefix) {
                    rawLiteral = ident.indexOf('r') >= 0 || ident.indexOf('R') >= 0;
                }
                if (COMPREHENSIONS.contains(ident) && isFunction) {
                    pendingComprehension = ident;
                }
                boolean isBinder = binderCounts.getOrDefault(ident, 0) > 0;
                if (!afterDot && !continuesNumber && !isFunction && !stringPrefix
                        && !RESERVED.contains(ident) && !isBinder) {
                    out.append(prefix).append('.').append(ident);
                } else {
                    out.append(ident);
                }
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static boolean isStringLiteralPrefix(String ident) {
        return switch (ident) {
            case "r", "R", "b", "B", "rb", "Rb", "rB", "RB", "br", "Br", "bR", "BR" -> true;
            default -> false;
        };
    }

    private record BinderScope(String name, int openDepth) {
    }
}
