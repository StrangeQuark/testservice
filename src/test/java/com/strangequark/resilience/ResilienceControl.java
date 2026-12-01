package com.strangequark.resilience;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Host-side control, available only through the opt-in resilience runner. */
public class ResilienceControl {
    private final String script = required("RESILIENCE_CONTROL_SCRIPT");
    private final String state = required("RESILIENCE_STATE_FILE");

    private static String required(String name) {
        String value = System.getenv(name);
        if(value == null || value.isBlank())
            throw new IllegalStateException("Run resilience tests through scripts/resilience_tests.py");
        if(!Path.of(value).isAbsolute())
            throw new IllegalStateException("Resilience control paths must be absolute");
        return value;
    }

    public void stop(String component) { command("control", "stop", component, null); }
    public void start(String component) { command("control", "start", component, null); }
    public void restart(String component) { command("control", "restart", component, null); }
    public void restore() { command("restore", null, null, null); }
    public String peers() { return command("control", "peers", null, null); }
    public String publicKey(String privateKey) { return command("control", "public-key", null, privateKey + "\n"); }

    private String command(String mode, String action, String component, String input) {
        List<String> arguments = new ArrayList<>(List.of("python3", script, mode));
        if(action != null)
            arguments.add(action);
        if(component != null)
            arguments.add(component);
        arguments.addAll(List.of("--state", state));
        try {
            Process process = new ProcessBuilder(arguments).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try {
                if(input != null)
                    process.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
                process.getOutputStream().close();
                if(!process.waitFor(240, TimeUnit.SECONDS))
                    throw new IllegalStateException("Resilience control timed out; runner restoration is required");
                if(process.exitValue() != 0)
                    throw new IllegalStateException("Resilience control failed: " + mode + " " + action);
                return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            } finally {
                if(process.isAlive())
                    process.destroyForcibly();
            }
        } catch(InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Resilience control interrupted");
        } catch(java.io.IOException ex) {
            throw new IllegalStateException("Unable to execute resilience control");
        }
    }
}
