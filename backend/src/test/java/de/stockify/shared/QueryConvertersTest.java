package de.stockify.shared;

import jakarta.ws.rs.QueryParam;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class QueryConvertersTest {
    private enum Period { FY, Q1 }

    @QueryParam("period")
    Period period;

    @QueryParam("preview")
    boolean preview;

    @Test
    void invalidEnumParametersProduceBadRequest() throws Exception {
        var annotations = getClass().getDeclaredField("period").getAnnotations();
        var converter = new QueryConverters().getConverter(Period.class, Period.class, annotations);
        assertEquals(Period.Q1, converter.fromString("Q1"));
        var problem = assertThrows(ApiProblem.class, () -> converter.fromString("invalid"));
        assertEquals(400, problem.status());
        assertTrue(problem.getMessage().contains("period"));
    }

    @Test
    void invalidPreviewFlagsCannotCommitAnImport() throws Exception {
        var annotations = getClass().getDeclaredField("preview").getAnnotations();
        var converter = new QueryConverters().getConverter(boolean.class, boolean.class, annotations);
        assertTrue(converter.fromString("true"));
        assertFalse(converter.fromString("false"));
        for (String flag : new String[]{"", "1", "yes", "tru"}) {
            var problem = assertThrows(ApiProblem.class, () -> converter.fromString(flag));
            assertEquals(400, problem.status());
            assertTrue(problem.getMessage().contains("preview"));
        }
    }
}
