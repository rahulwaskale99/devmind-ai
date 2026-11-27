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
    public static final String APP_PORT = "8080";

    private static final String MAVEN = "mvn -B -ntp -Dmaven.repo.local=" + WORK_DIR
            + "/.m2/repository -Duser.home=" + WORK_DIR + " -f " + WORK_DIR + "/pom.xml";

    private ExecutionScripts() {
    }

    public static String build() {
        return "set -eu\n"
                + "cp -a " + SOURCE_DIR + "/. " + WORK_DIR + "/\n"
                + "exec " + MAVEN + " -DskipTests package";
    }

    public static String test(String selector) {
        return "set -eu\nexec " + MAVEN + " -o test -Dtest='" + selector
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
