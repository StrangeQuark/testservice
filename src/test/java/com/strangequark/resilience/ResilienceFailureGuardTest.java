package com.strangequark.resilience;

import org.junit.jupiter.api.Test;
import org.opentest4j.TestAbortedException;

import static org.junit.jupiter.api.Assertions.*;

public class ResilienceFailureGuardTest {
    @Test
    public void healthyRunCanContinueTest() {
        ResilienceFailureGuard guard = new ResilienceFailureGuard();
        assertDoesNotThrow(() -> guard.beforeEach(null));
        assertDoesNotThrow(() -> guard.beforeEach(null));
    }

    @Test
    public void failureAbortsRemainingScenariosTest() {
        ResilienceFailureGuard guard = new ResilienceFailureGuard();
        guard.testFailed(null, new AssertionError("Failure during test or cleanup"));
        assertThrows(TestAbortedException.class, () -> guard.beforeEach(null));
        assertThrows(TestAbortedException.class, () -> guard.beforeEach(null));
    }
}
