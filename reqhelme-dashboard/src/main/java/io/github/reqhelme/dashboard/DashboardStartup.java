package io.github.reqhelme.dashboard;

/** Startup checks shared by the servlet and reactive dashboards. */
final class DashboardStartup {

    static final String LOGGER_NAME = ReqHelmeDashboardAutoConfiguration.class.getName();
    static final String ACCESS_WARNING = "ReqHelme dashboard is enabled at ''{0}'' without authentication. "
            + "Anyone who can reach this path can read request diagnostics; restrict it at the network level "
            + "(firewall, ingress or proxy rules).";

    private static final System.Logger LOG = System.getLogger(LOGGER_NAME);

    private DashboardStartup() {
    }

    static void warnAboutAccess(String path) {
        LOG.log(System.Logger.Level.WARNING, ACCESS_WARNING, path);
    }

    /** Fails when an application mapping uses the dashboard path or a path below it. */
    static void checkConflict(String dashboardPath, String pattern, Object handler) {
        if (pattern.equals(dashboardPath) || pattern.startsWith(dashboardPath + "/")) {
            throw new IllegalStateException("reqhelme.dashboard.path '" + dashboardPath + "' conflicts with "
                    + handler + " mapped to '" + pattern + "'; choose another path");
        }
    }
}
