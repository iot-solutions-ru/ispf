package com.ispf.expression;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.regex.Matcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    void unsuccessfulCallFireQueryStayLinear() {
        String spaces = " ".repeat(10_000);
        assertTimeoutPreemptively(Duration.ofMillis(200), () -> {
            assertFalse(CallRefBinding.INSTANCE.matches("call(a" + spaces));
            assertFalse(FireRefBinding.INSTANCE.matches("fire(a" + spaces));
            assertFalse(QueryRowsBinding.INSTANCE.matches("queryRows(@/a" + spaces));
            assertFalse(QueryScalarBinding.INSTANCE.matches("queryScalar(@/a" + spaces));
            assertFalse(QueryRowsBinding.INSTANCE.matches("queryRows('" + "\\'".repeat(64) + spaces));
        });
    }
}
