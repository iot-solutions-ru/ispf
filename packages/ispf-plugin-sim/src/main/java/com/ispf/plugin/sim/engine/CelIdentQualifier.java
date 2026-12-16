package com.ispf.plugin.sim.engine;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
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
    private static final Set<String> COMPREHENSIONS = Set.of("exists", "all", "filter", "map");

    private CelIdentQualifier() {
    }

    static String qualify(String expression, String prefix) {
        if (expression == null || expression.isBlank()) {
            return expression;
        }
        StringBuilder out = new StringBuilder(expression.length() + 16);
        boolean inSingle = false;
        boolean inDouble = false;
        int parenDepth = 0;
        // Binder name → paren depth at which the comprehension opened (exit when depth falls below).
        Deque<BinderScope> binders = new ArrayDeque<>();
        Set<String> activeBinders = new HashSet<>();
        String pendingComprehension = null;

        for (int i = 0; i < expression.length(); ) {
            char c = expression.charAt(i);
            if (inSingle) {
                out.append(c);
                if (c == '\\' && i + 1 < expression.length()) {
                    out.append(expression.charAt(++i));
                } else if (c == '\'') {
                    inSingle = false;
                }
                i++;
                continue;
            }
            if (inDouble) {
                out.append(c);
                if (c == '\\' && i + 1 < expression.length()) {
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
                        activeBinders.add(binder);
                    }
                    pendingComprehension = null;
                }
                continue;
            }
            if (c == ')') {
                parenDepth = Math.max(0, parenDepth - 1);
                while (!binders.isEmpty() && binders.peek().openDepth > parenDepth) {
                    activeBinders.remove(binders.pop().name);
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
                // r"..." / b'...' raw or bytes literal prefixes — do not qualify.
                boolean stringPrefix = (ident.equals("r") || ident.equals("R") || ident.equals("b") || ident.equals("B"))
                        && j < expression.length()
                        && (expression.charAt(j) == '"' || expression.charAt(j) == '\'');
                if (COMPREHENSIONS.contains(ident) && isFunction) {
                    pendingComprehension = ident;
                }
                boolean isBinder = activeBinders.contains(ident);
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

    private record BinderScope(String name, int openDepth) {
    }
}
