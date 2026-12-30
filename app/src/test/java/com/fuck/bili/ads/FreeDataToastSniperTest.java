package com.fuck.bili.ads;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Method;

import org.junit.Test;

public class FreeDataToastSniperTest {

    interface Continuation {
    }

    interface ContinuationImpl extends Continuation {
    }

    static final class FakeToastService {
        void g() {
        }

        int a() {
            return 0;
        }

        long b() {
            return 0L;
        }

        Object c(String text, ContinuationImpl continuation, boolean flag) {
            return null;
        }

        Object d(boolean flag, Continuation continuation) {
            return null;
        }

        Object e(String text, ContinuationImpl continuation) {
            return null;
        }

        Object plain(String text) {
            return text;
        }
    }

    static final class FakePlayerNetworkService {
        void m(String text, boolean flag1, boolean flag2) {
        }

        void n(int mode) {
        }

        void l(String text, boolean flag) {
        }
    }

    @Test
    public void guideTriggerMatchesOnlyNoArgVoidMethod() throws Exception {
        Method guide = FakeToastService.class.getDeclaredMethod("g");
        Method count = FakeToastService.class.getDeclaredMethod("a");
        Method show = FakeToastService.class.getDeclaredMethod("c",
                String.class, ContinuationImpl.class, boolean.class);
        assertTrue(FreeDataToastSniper.isGuideTriggerMethod(guide));
        assertFalse(FreeDataToastSniper.isGuideTriggerMethod(count));
        assertFalse(FreeDataToastSniper.isGuideTriggerMethod(show));
        assertFalse(FreeDataToastSniper.isGuideTriggerMethod(null));
    }

    @Test
    public void suspendShowMethodsAreMatchedByShapeNotName() throws Exception {
        Method showCellular = FakeToastService.class.getDeclaredMethod("c",
                String.class, ContinuationImpl.class, boolean.class);
        Method showFreeData = FakeToastService.class.getDeclaredMethod("d",
                boolean.class, Continuation.class);
        Method showToast = FakeToastService.class.getDeclaredMethod("e",
                String.class, ContinuationImpl.class);
        Method plain = FakeToastService.class.getDeclaredMethod("plain", String.class);
        Method count = FakeToastService.class.getDeclaredMethod("a");
        Method guide = FakeToastService.class.getDeclaredMethod("g");
        assertTrue(FreeDataToastSniper.isToastSuspendMethod(showCellular));
        assertTrue(FreeDataToastSniper.isToastSuspendMethod(showFreeData));
        assertTrue(FreeDataToastSniper.isToastSuspendMethod(showToast));
        assertFalse(FreeDataToastSniper.isToastSuspendMethod(plain));
        assertFalse(FreeDataToastSniper.isToastSuspendMethod(count));
        assertFalse(FreeDataToastSniper.isToastSuspendMethod(guide));
        assertFalse(FreeDataToastSniper.isToastSuspendMethod(null));
    }

    @Test
    public void legacyNetworkToastMethodIsMatched() throws Exception {
        Method toast = FakePlayerNetworkService.class.getDeclaredMethod("m",
                String.class, boolean.class, boolean.class);
        Method other = FakePlayerNetworkService.class.getDeclaredMethod("n", int.class);
        Method other2 = FakePlayerNetworkService.class.getDeclaredMethod("l",
                String.class, boolean.class);
        assertTrue(FreeDataToastSniper.isLegacyToastMethod(toast));
        assertFalse(FreeDataToastSniper.isLegacyToastMethod(other));
        assertFalse(FreeDataToastSniper.isLegacyToastMethod(other2));
        assertFalse(FreeDataToastSniper.isLegacyToastMethod(null));
    }
}
