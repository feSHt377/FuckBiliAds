package com.fuck.bili.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.lang.reflect.Method;

/**
 * Pure-logic coverage for the structural parser-method lookup used by
 * {@link GlobalAdSniperEngine#hook} on both HD and the non-HD cache-miss fallback.
 */
public class GlobalAdSniperEngineParseMethodTest {

    /** Fake parser: only the single-response-parameter overload may be picked. */
    static class FakeParser {
        public Object parse(FakeResponse response) {
            return response;
        }

        public Object parse(FakeResponse response, String extra) {
            return response;
        }

        public Object noArgs() {
            return null;
        }
    }

    static class FakeResponse {
    }

    @Test
    public void picksSingleResponseParameterMethod() throws Exception {
        Method picked = GlobalAdSniperEngine.pickParseMethod(
                FakeParser.class.getDeclaredMethods(), FakeResponse.class);
        assertNotNull(picked);
        assertEquals("parse", picked.getName());
        assertEquals(1, picked.getParameterCount());
        assertSame(FakeResponse.class, picked.getParameterTypes()[0]);
    }

    @Test
    public void returnsNullWhenNoCandidateMatches() throws Exception {
        assertNull(GlobalAdSniperEngine.pickParseMethod(
                FakeParser.class.getDeclaredMethods(), Runnable.class));
    }
}