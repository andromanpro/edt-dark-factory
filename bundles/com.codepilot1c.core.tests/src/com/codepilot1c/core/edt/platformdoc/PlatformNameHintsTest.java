// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.edt.platformdoc;

import static org.junit.Assert.*;
import java.util.List;
import org.junit.Test;

public class PlatformNameHintsTest {
    @Test public void abbreviationsMustExistInTheActualIndex() {
        var hints = new PlatformNameHints("Округлить");
        List.of("ОткрытьФорму", "СтрДлина", "Округлить").forEach(hints::consider);
        assertTrue(hints.names().isEmpty());
        hints.consider("Окр");
        assertEquals(List.of("Окр"), hints.names());
        var failure = PlatformDocumentationException.missingGlobal("miss", hints.names());
        assertEquals(PlatformDocumentationErrorCode.GLOBAL_SYMBOL_NOT_FOUND, failure.getCode());
        assertEquals(List.of("Окр"), failure.getSuggestions());
    }

    @Test public void memberSuggestionsAreBoundedAndCaseInsensitive() {
        var hints = new PlatformNameHints("getCout");
        List.of("GetCount", "GetCost", "Find", "getCoutTwo", "GetCout3", "GetCout4", "GetCout5").forEach(hints::consider);
        assertEquals(5,hints.names().size());
        assertEquals("GetCount",hints.names().get(0));
        assertFalse(hints.names().contains("Find"));
        assertFalse(hints.relevant(null));
        assertFalse(new PlatformNameHints("П").relevant("Печать"));
        assertFalse(new PlatformNameHints("А".repeat(110)).relevant("Абв"));
    }
}
