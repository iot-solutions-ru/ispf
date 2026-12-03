package com.ispf.expression;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlatformBindingRegistryTest {

    @Test
    void findsAllPhaseOneBindings() {
        assertTrue(PlatformBindingRegistry.matches("counterRate(ifInOctets)"));
        assertTrue(PlatformBindingRegistry.matches("selectField(temperature)"));
        assertTrue(PlatformBindingRegistry.matches("scale(temperature, 0, 100, 0, 1)"));
        assertTrue(PlatformBindingRegistry.matches("clamp(temperature, 0, 50)"));
        assertTrue(PlatformBindingRegistry.matches("format(\"%.1f\", temperature)"));
        assertTrue(PlatformBindingRegistry.matches("delta(counter)"));
    }

    @Test
    void findsAllNewBindings() {
        assertTrue(PlatformBindingRegistry.matches("rate(gauge)"));
        assertTrue(PlatformBindingRegistry.matches("counterDelta(ifInOctets)"));
        assertTrue(PlatformBindingRegistry.matches("movingAvg(gauge, 60)"));
        assertTrue(PlatformBindingRegistry.matches("movingMin(gauge, 30)"));
        assertTrue(PlatformBindingRegistry.matches("movingMax(gauge, 30)"));
        assertTrue(PlatformBindingRegistry.matches("deadband(gauge, 1.0)"));
        assertTrue(PlatformBindingRegistry.matches("hysteresis(gauge, 80, 70)"));
        assertTrue(PlatformBindingRegistry.matches("unitConvert(temperature, C, F)"));
        assertTrue(PlatformBindingRegistry.matches("read(\"root.platform.devices.foo/temperature\")"));
        assertTrue(PlatformBindingRegistry.matches("call(@/fn/myFunc)"));
        assertTrue(PlatformBindingRegistry.matches("call(@/fn/myFunc, @/inputVar)"));
        assertTrue(PlatformBindingRegistry.matches("call(root.remote/fn/myFunc)"));
        assertTrue(PlatformBindingRegistry.matches("call(root.remote/fn/myFunc, @/inputVar)"));
        assertTrue(PlatformBindingRegistry.matches("call(  @/fn/myFunc  ,  @/inputVar  )"));
        assertTrue(PlatformBindingRegistry.matches("call(@/fn/myFunc, )"));
        assertTrue(PlatformBindingRegistry.matches("fire(@/evt/thresholdExceeded)"));
        assertTrue(PlatformBindingRegistry.matches("fire(  @/evt/thresholdExceeded  )"));
        assertTrue(PlatformBindingRegistry.matches("sumRecordField(table, int)"));
        assertTrue(PlatformBindingRegistry.matches("sumRecordField(table, \"int\")"));
        assertTrue(PlatformBindingRegistry.matches("queryScalar(@/spec, \"count\")"));
        assertTrue(PlatformBindingRegistry.matches("queryScalar(  @/spec  ,  count  )"));
        assertTrue(PlatformBindingRegistry.matches("queryScalar( , count)"));
        assertTrue(PlatformBindingRegistry.matches("queryScalar(@/spec, count, field)"));
        assertTrue(PlatformBindingRegistry.matches("queryRows(@/spec)"));
        assertTrue(PlatformBindingRegistry.matches("queryRows(  @/spec  )"));
        assertTrue(PlatformBindingRegistry.matches("queryRows( )"));
        assertTrue(PlatformBindingRegistry.matches("queryRows( 'a)b' )"));
        assertTrue(PlatformBindingRegistry.matches("queryScalar( '{\"a\":1,\"b\":2}', count)"));
        assertTrue(PlatformBindingRegistry.matches("executeQuery(@/spec)"));
        assertTrue(PlatformBindingRegistry.matches("countScan(\"root.*\")"));
        assertTrue(PlatformBindingRegistry.matches("write(@/setpoint, 42)"));
    }

    @Test
    void callMatchesFunctionRefOnly() {
        assertTrue(CallRefBinding.INSTANCE.matches("call(@/fn/fn)"));
        assertFalse(CallRefBinding.INSTANCE.matches("read(\"root/foo/bar\")"));
    }

    @Test
    void callAndFireCaptureGroupsTrimWhitespace() {
        Matcher call = CallRefBinding.PATTERN.matcher("call(  @/fn/myFunc  ,  @/inputVar  )");
        assertTrue(call.matches());
        assertEquals("@/fn/myFunc", call.group(1).trim());
        assertEquals("@/inputVar", call.group(2).trim());

        Matcher callBlankInput = CallRefBinding.PATTERN.matcher("call(@/fn/myFunc, )");
        assertTrue(callBlankInput.matches());
        assertEquals("@/fn/myFunc", callBlankInput.group(1).trim());
        assertTrue(callBlankInput.group(2).isBlank());

        Matcher fire = FireRefBinding.PATTERN.matcher("fire(  @/evt/thresholdExceeded  )");
        assertTrue(fire.matches());
        assertEquals("@/evt/thresholdExceeded", fire.group(1).trim());
    }

    @Test
    void queryBindingsCaptureQuotedEscapesAndThirdArg() {
        Matcher rows = QueryRowsBinding.PATTERN.matcher("queryRows('{\"a\":\"b\\'c\"}')");
        assertTrue(rows.matches());
        assertEquals("'{\"a\":\"b\\'c\"}'", rows.group(1));

        Matcher paddedParen = QueryRowsBinding.PATTERN.matcher("queryRows( 'a)b' )");
        assertTrue(paddedParen.matches());
        assertEquals("'a)b'", paddedParen.group(1).trim());

        Matcher scalar = QueryScalarBinding.PATTERN.matcher("queryScalar(  @/spec  ,  count  ,  field  )");
        assertTrue(scalar.matches());
        assertEquals("@/spec", scalar.group(1).trim());
        assertEquals("count", scalar.group(2));
        assertEquals("field", scalar.group(3));

        Matcher paddedJson = QueryScalarBinding.PATTERN.matcher("queryScalar( '{\"a\":1,\"b\":2}', count)");
        assertTrue(paddedJson.matches());
        assertEquals("'{\"a\":1,\"b\":2}'", paddedJson.group(1).trim());
        assertEquals("count", paddedJson.group(2));
    }

    @Test
    void callBlankSecondArgMatchesButEmptyDoesNot() {
        Matcher blank = CallRefBinding.PATTERN.matcher("call(@/fn/myFunc, )");
        assertTrue(blank.matches());
        assertEquals("@/fn/myFunc", blank.group(1).trim());
        assertTrue(blank.group(2).isBlank());

        Matcher noInput = CallRefBinding.PATTERN.matcher("call(@/fn/myFunc)");
        assertTrue(noInput.matches());
        assertEquals("@/fn/myFunc", noInput.group(1).trim());
        assertNull(noInput.group(2));

        assertFalse(CallRefBinding.PATTERN.matcher("call(@/fn/myFunc,)").matches());
        assertFalse(CallRefBinding.INSTANCE.matches("call(@/fn/myFunc,)"));
    }

    @Test
    void queryBindingsCaptureNormalPaddedAndQuotedForms() {
        Matcher rows = QueryRowsBinding.PATTERN.matcher("queryRows(@/spec)");
        assertTrue(rows.matches());
        assertEquals("@/spec", rows.group(1).trim());

        Matcher execute = QueryRowsBinding.PATTERN.matcher("executeQuery( @/spec )");
        assertTrue(execute.matches());
        assertEquals("@/spec", execute.group(1).trim());

        Matcher blankRows = QueryRowsBinding.PATTERN.matcher("queryRows( )");
        assertTrue(blankRows.matches());
        assertTrue(blankRows.group(1).isBlank());

        Matcher quotedRows = QueryRowsBinding.PATTERN.matcher("queryRows( 'it\\'s, (a), b' )");
        assertTrue(quotedRows.matches());
        assertEquals("'it\\'s, (a), b'", quotedRows.group(1).trim());

        Matcher scalar = QueryScalarBinding.PATTERN.matcher("queryScalar(@/spec, \"count\")");
        assertTrue(scalar.matches());
        assertEquals("@/spec", scalar.group(1).trim());
        assertEquals("count", scalar.group(2));
        assertNull(scalar.group(3));

        Matcher quotedScalar = QueryScalarBinding.PATTERN.matcher(
                "queryScalar( '{\"a\":\"x\\'y\",\"b\":2}' ,  sum ,  \"value\"  )");
        assertTrue(quotedScalar.matches());
        assertEquals("'{\"a\":\"x\\'y\",\"b\":2}'", quotedScalar.group(1).trim());
        assertEquals("sum", quotedScalar.group(2));
        assertEquals("value", quotedScalar.group(3));

        Matcher blankScalar = QueryScalarBinding.PATTERN.matcher("queryScalar( , count)");
        assertTrue(blankScalar.matches());
        assertTrue(blankScalar.group(1).isBlank());
        assertEquals("count", blankScalar.group(2));
    }

    @Test
    void unsuccessfulCallFireQueryStayLinear() {
        // Every input ends in a non-space character so matches()' trim() keeps the long run.
        String spaces = " ".repeat(30_000);
        String escapedQuotes = "'" + "\\'".repeat(10_000) + " ".repeat(10_000) + "x";
        List<String> failing = List.of(
                "call(a" + spaces + "x",
                "call(@/fn/myFunc," + spaces + "x",
                "call(@/fn/myFunc, @/in" + spaces + "x",
                "fire(a" + spaces + "x",
                "queryRows(@/a" + spaces + "x",
                "queryRows(a" + spaces + "x",
                "queryRows(" + escapedQuotes,
                "executeQuery(@/a" + spaces + "x",
                "queryScalar(@/a" + spaces + "x",
                "queryScalar(a" + spaces + "x",
                "queryScalar(@/a, count" + spaces + "x",
                "queryScalar(" + escapedQuotes
        );
        List<PlatformBinding> bindings = List.of(
                CallRefBinding.INSTANCE,
                FireRefBinding.INSTANCE,
                QueryRowsBinding.INSTANCE,
                QueryScalarBinding.INSTANCE
        );
        List<Pattern> patterns = List.of(
                CallRefBinding.PATTERN,
                FireRefBinding.PATTERN,
                QueryRowsBinding.PATTERN,
                QueryScalarBinding.PATTERN
        );
        for (String input : failing) {
            String label = input.substring(0, 16) + "... (" + input.length() + " chars)";
            assertTimeoutPreemptively(Duration.ofMillis(500), () -> {
                for (Pattern pattern : patterns) {
                    assertFalse(pattern.matcher(input).matches(), label);
                    assertFalse(pattern.matcher(input + "   ").matches(), label);
                }
                for (PlatformBinding binding : bindings) {
                    assertFalse(binding.matches(input), label);
                }
                assertFalse(PlatformBindingRegistry.matches(input), label);
            }, label);
        }
    }

    @Test
    void quotedSpecWithManyEscapesDoesNotOverflowStack() {
        String fewEscapes = "\\'".repeat(18) + " ".repeat(2_000) + "x";
        String manyEscapes = "\\'".repeat(50_000) + "x";
        assertDoesNotThrow(() -> {
            assertFalse(QueryRowsBinding.INSTANCE.matches("queryRows('" + fewEscapes));
            assertFalse(QueryScalarBinding.INSTANCE.matches("queryScalar('" + fewEscapes));
            assertFalse(QueryRowsBinding.INSTANCE.matches("queryRows('" + manyEscapes));
            assertFalse(QueryScalarBinding.INSTANCE.matches("queryScalar('" + manyEscapes));
            assertTrue(QueryRowsBinding.INSTANCE.matches("queryRows('" + manyEscapes + "')"));
            assertTrue(QueryScalarBinding.INSTANCE.matches("queryScalar('" + manyEscapes + "', count)"));
        });
    }
}
