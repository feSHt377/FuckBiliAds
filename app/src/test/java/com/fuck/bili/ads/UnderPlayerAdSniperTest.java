package com.fuck.bili.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.lang.reflect.Method;

public class UnderPlayerAdSniperTest {

    interface Function0 {
    }

    interface Function1 {
    }

    enum AdUnderPlayerScrollBehavior {
        Expand, Hide
    }

    static final class FakeUnderPlayerAdService {
        public boolean h(Object state, Function1 renderer) {
            return true;
        }

        public void g(Object state, Function1 callback1, Function1 renderer,
                      AdUnderPlayerScrollBehavior behavior, Function0 height, boolean animate) {
        }
    }

    static final class UnrelatedService {
        public boolean h(Object state, Function1 renderer) {
            return false;
        }

        public void g(Object state, String text) {
        }
    }

    @Test
    public void matchesMountGateByShape() {
        Method gate = UnderPlayerAdSniper.findShouldMountMethod(FakeUnderPlayerAdService.class);
        assertNotNull(gate);
        assertEquals("h", gate.getName());
        assertEquals(boolean.class, gate.getReturnType());
        assertNull(UnderPlayerAdSniper.findShouldMountMethod(null));
    }

    @Test
    public void matchesMountMethodByShape() {
        Method mount = UnderPlayerAdSniper.findMountMethod(FakeUnderPlayerAdService.class);
        assertNotNull(mount);
        assertEquals("g", mount.getName());
        assertEquals(void.class, mount.getReturnType());
        assertEquals(6, mount.getParameterCount());
        assertNull(UnderPlayerAdSniper.findMountMethod(UnrelatedService.class));
        assertNull(UnderPlayerAdSniper.findMountMethod(null));
    }
}
