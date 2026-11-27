package com.devmind.ai.execution;

/**
 * Container scripts are fixed templates. Scenario payloads never reach the
 * shell unvalidated: methods and paths pass the {@link HttpTargets} allowlist,
 * test selectors pass {@link TestSelectors}, and request bodies are mounted as
 * files instead of being interpolated.
 */
public final class ExecutionScripts {
    public static final String SOURCE_DIR = "/waskel/source";
    public static final String WORK_DIR = "/waskel/work";
    public static final String REQUEST_DIR = "/waskel/request";
    public static final String MAVEN_REPO_DIR = "/waskel/.m2";
    public static final String MAVEN_CACHE_DIR = "/waskel/maven-cache";
    public static final String JANSI_DIR = WORK_DIR + "/.jansi";
    public static final String APP_PORT = "8080";

    private static final String MAVEN = "mvn -B -ntp -o -Dmaven.repo.local=" + MAVEN_REPO_DIR
            + " -Duser.home=" + WORK_DIR + " -f " + WORK_DIR + "/pom.xml";

    private ExecutionScripts() {
    }

    // A fresh per-side cache prevents baseline build code from affecting the candidate.
    // Surefire resolves its provider only for a real selector, so warm it offline and ignore its result.
    public static String build(String warmupSelector) {
        StringBuilder script = new StringBuilder("set -eu\n")
                .append("test -d ").append(MAVEN_CACHE_DIR).append("\n")
                .append("cp -R ").append(MAVEN_CACHE_DIR).append("/. ").append(MAVEN_REPO_DIR).append("/\n")
                .append("mkdir -p ").append(JANSI_DIR).append("\n")
                // The work directory is owned by the host user, so archive-mode
                // cp -a cannot preserve its times; a plain recursive copy can.
                .append("cp -R ").append(SOURCE_DIR).append("/. ").append(WORK_DIR).append("/\n")
                // Uploaded snapshots may contain build output that Maven would otherwise reuse.
                .append("find ").append(WORK_DIR).append(" -type d -name target -prune -exec rm -rf {} +\n")
                .append(MAVEN).append(" -DskipTests package\n");
        if (warmupSelector != null) {
            script.append("( ").append(MAVEN).append(" test -Dtest='").append(warmupSelector)
                    .append("' -Dsurefire.failIfNoSpecifiedTests=true ) || true\n");
        }
        return script.toString();
    }

    public static String test(String selector) {
        return "set -eu\nmkdir -p " + JANSI_DIR + "\nexec " + MAVEN + " test -Dtest='" + selector
                + "' -Dsurefire.failIfNoSpecifiedTests=true";
    }

    public static String serve() {
        return "set -eu\n"
                + "cd " + WORK_DIR + "\n"
                + "JAR=$(ls target/*.jar 2>/dev/null | grep -v original | head -n 1)\n"
                + "test -n \"$JAR\"\n"
                + "exec java -jar \"$JAR\" --server.port=" + APP_PORT;
    }

    public static String request(String method, String path, String appHost, boolean withBody) {
        String data = withBody ? " --data-binary @" + REQUEST_DIR + "/body.json" : "";
        return "curl -sS --retry 40 --retry-connrefused --retry-delay 1 --connect-timeout 5 --max-time "
                + "120 -X '" + method + "' -H 'Content-Type: application/json'" + data
                + " -w '\\nWASKEL_STATUS:%{http_code}\\nWASKEL_TIME:%{time_total}\\n'"
                + " 'http://" + appHost + ":" + APP_PORT + path + "'";
    }
}
