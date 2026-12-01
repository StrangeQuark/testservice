package com.strangequark.resilience;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestWatcher;

public class ResilienceFailureGuard implements BeforeEachCallback, TestWatcher {
    private boolean failed;

    @Override
    public void beforeEach(ExtensionContext context) {
        Assumptions.assumeFalse(failed, "Stopped after a previous resilience failure");
    }

    @Override
    public void testFailed(ExtensionContext context, Throwable cause) {
        failed = true;
    }
}
