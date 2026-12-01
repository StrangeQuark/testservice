package com.strangequark.utility;

import com.microsoft.playwright.APIResponse;
import com.strangequark.authservice.AuthFunctions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(ExtentTestWatcher.class)
public class AuthHelperTests {
    private APIResponse response(int status, String body) {
        return (APIResponse) Proxy.newProxyInstance(APIResponse.class.getClassLoader(), new Class<?>[]{APIResponse.class},
                (proxy, method, args) -> switch(method.getName()) {
                    case "ok" -> status >= 200 && status < 300;
                    case "status" -> status;
                    case "text" -> body;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    public void failedAuthenticationIsNotReturnedAsTokenTest() {
        assertThrows(RuntimeException.class, () -> new AuthFunctions(null)
                .extractJwt(response(401, "{\"error\":\"Unauthorized\"}")));
    }

    @Test
    public void missingAuthenticationTokenIsRejectedTest() {
        AuthFunctions auth = new AuthFunctions(null);
        assertAll(
                () -> assertThrows(IllegalStateException.class, () -> auth.extractJwt(response(200, "{}"))),
                () -> assertThrows(IllegalStateException.class, () -> auth.extractJwt(response(200, "{\"jwtToken\":null}"))),
                () -> assertThrows(IllegalStateException.class, () -> auth.extractJwt(response(200, "{\"jwtToken\":\"\"}")))
        );
    }

    @Test
    public void authenticationTokenIsReadFromJsonTest() {
        assertEquals("test-jwt", new AuthFunctions(null)
                .extractJwt(response(200, "{\"jwtToken\":\"test-jwt\"}")));
    }
}
