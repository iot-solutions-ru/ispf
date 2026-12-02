package com.ispf.server.application.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ApplicationSchemaSupportTest {

    @Test
    void acceptsSimpleSelectQueries() {
        assertDoesNotThrow(() -> ApplicationSchemaSupport.validateSelectQuery("SELECT 1", "Query"));
        assertDoesNotThrow(() -> ApplicationSchemaSupport.validateSelectQuery(
                "WITH cte AS (SELECT 1) SELECT * FROM cte",
                "Query"
        ));
    }

    @Test
    void rejectsMutationStatements() {
        assertThrows(IllegalArgumentException.class, () ->
                ApplicationSchemaSupport.validateSelectQuery("DELETE FROM demo_item", "Query"));
        assertThrows(IllegalArgumentException.class, () ->
                ApplicationSchemaSupport.validateSelectQuery("SELECT 1; DROP TABLE demo_item", "Query"));
    }

    @Test
    void appIdAllowlistIsStrict() {
        for (String ok : new String[] {"demo", "erp-mes-core", "Plant_1.v2:eu", "a", "a".repeat(64)}) {
            assertTrue(ApplicationSchemaSupport.isValidAppId(ok), ok);
            assertEquals(ok, ApplicationSchemaSupport.requireValidAppId(ok));
        }
        for (String bad : new String[] {null, "", " ", "a'b", "a\\b", "a b", "a;b", "a\"b", "a/b", "a\nb",
                "caf\u00e9", "a".repeat(65)}) {
            assertFalse(ApplicationSchemaSupport.isValidAppId(bad), String.valueOf(bad));
            assertThrows(IllegalArgumentException.class, () -> ApplicationSchemaSupport.requireValidAppId(bad));
        }
    }

    @Test
    void simpleIdentifierIsValidationOnlyAndCapsAtSixtyThreeCharacters() {
        assertEquals("App_Demo", ApplicationSchemaSupport.requireSimpleIdentifier("App_Demo"));
        String longest = "a".repeat(63);
        assertEquals(longest, ApplicationSchemaSupport.requireSimpleIdentifier(longest));
        assertThrows(IllegalArgumentException.class,
                () -> ApplicationSchemaSupport.requireSimpleIdentifier("a".repeat(64)));
        for (String bad : new String[] {null, "", "1abc", "a-b", "a\"b", "a'b", "a b", "a.b"}) {
            assertThrows(IllegalArgumentException.class, () -> ApplicationSchemaSupport.requireSimpleIdentifier(bad));
        }
    }

    @Test
    void existingNamesKeepTheSameAllowlistWithoutTheSixtyThreeCharacterCap() {
        String existing = "app_" + "a".repeat(66);
        assertEquals(existing, ApplicationSchemaSupport.requireExistingSimpleIdentifier(existing));
        assertThrows(IllegalArgumentException.class,
                () -> ApplicationSchemaSupport.requireExistingSimpleIdentifier("a".repeat(256)));
        for (String bad : new String[] {null, "", "1abc", "a-b", "a\"b", "a'b", "a b", "a.b", existing + ";"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> ApplicationSchemaSupport.requireExistingSimpleIdentifier(bad));
        }
    }

    @Test
    void defaultSchemaNameStaysWithinTheIdentifierLimit() {
        assertEquals("app_erp_mes_core", ApplicationSchemaSupport.defaultSchemaName("erp-mes-core"));
        String a = ApplicationSchemaSupport.defaultSchemaName("a".repeat(64));
        String b = ApplicationSchemaSupport.defaultSchemaName("a".repeat(63) + "b");
        assertEquals(63, a.length());
        assertEquals(63, b.length());
        assertNotEquals(a, b);
        assertEquals(a, ApplicationSchemaSupport.requireSimpleIdentifier(a));
        assertEquals(59, ApplicationSchemaSupport.defaultSchemaName("a".repeat(55)).length());
        assertEquals("app_" + "a".repeat(59), ApplicationSchemaSupport.defaultSchemaName("a".repeat(59)));
    }
}
