package io.github.reqhelme.examples.demo.dto;

/**
 * What a demo endpoint did.
 *
 * @param scenario  scenario id from the catalog (examples/SCENARIOS.md)
 * @param value     what the call returned
 * @param elapsedMs wall time of the demonstrated call
 * @param note      the ReqHelme behavior to look for (logs, dashboard)
 */
public record DemoResult(String scenario, Object value, long elapsedMs, String note) {

    public static DemoResult of(String scenario, long startNanos, Object value, String note) {
        return new DemoResult(scenario, value, (System.nanoTime() - startNanos) / 1_000_000, note);
    }
}
