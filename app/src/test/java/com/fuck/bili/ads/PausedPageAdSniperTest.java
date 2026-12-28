package com.fuck.bili.ads;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.lang.reflect.Method;

public class PausedPageAdSniperTest {

    interface PausedPageAdResult {
        final class NoAd implements PausedPageAdResult {
            static final NoAd INSTANCE = new NoAd();
        }

        final class Ready implements PausedPageAdResult {
        }
    }

    interface PausedPageAdRequest {
    }

    interface PausedPagePlayerOrientation {
    }

    interface Continuation {
    }

    static final class FakeFlow {
        public Object request(PausedPageAdRequest request, Continuation continuation) {
            return null;
        }

        public PausedPageAdResult fromViewEndPage(byte[] payload, PausedPagePlayerOrientation orientation) {
            return null;
        }
    }

    static final class NotAFlow {
        public Object request(String value, Object continuation) {
            return null;
        }
    }

    @Test
    public void findsSuspendRequestBySignature() {
        Method request = PausedPageAdSniper.findRequestMethod(FakeFlow.class);
        assertNotNull(request);
        assertTrue(request.getParameterTypes()[0] == PausedPageAdRequest.class);
        assertNull(PausedPageAdSniper.findRequestMethod(NotAFlow.class));
        assertNull(PausedPageAdSniper.findRequestMethod(null));
    }

    @Test
    public void findsViewEndPageMethodAndNoAdSingleton() {
        Method fromEnd = PausedPageAdSniper.findFromViewEndPageMethod(FakeFlow.class);
        assertNotNull(fromEnd);
        assertTrue(fromEnd.getParameterTypes()[0] == byte[].class);
        Object noAd = PausedPageAdSniper.findNoAd(fromEnd.getReturnType());
        assertSame(PausedPageAdResult.NoAd.INSTANCE, noAd);
        assertNull(PausedPageAdSniper.findFromViewEndPageMethod(NotAFlow.class));
    }

    @Test
    public void rejectsClassesThatAreNotPauseAdFlows() {
        assertNull(PausedPageAdSniper.findNoAd(String.class));
        assertNull(PausedPageAdSniper.findNoAd(null));
    }
}
