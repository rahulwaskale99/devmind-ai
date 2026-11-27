package com.devmind.ai.execution;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionScriptsTest {
    @Test
    void buildCopiesTheTrustedCacheAndRunsMavenOffline() {
        String script = ExecutionScripts.build("AppTest#works");

        assertThat(script).startsWith("set -eu\n");
        assertThat(script).contains("test -d " + ExecutionScripts.MAVEN_CACHE_DIR + "\n");
        assertThat(script).contains("cp -R " + ExecutionScripts.MAVEN_CACHE_DIR + "/. "
                + ExecutionScripts.MAVEN_REPO_DIR + "/\n");
        String cleanBuildOutput = "find " + ExecutionScripts.WORK_DIR
                + " -type d -name target -prune -exec rm -rf {} +";
        assertThat(script).contains(cleanBuildOutput + "\n");
        assertThat(script.indexOf(cleanBuildOutput)).isBetween(
                script.indexOf("cp -R " + ExecutionScripts.SOURCE_DIR + "/. "),
                script.indexOf("mvn -B -ntp -o"));
        assertThat(script).contains("mvn -B -ntp -o -Dmaven.repo.local="
                + ExecutionScripts.MAVEN_REPO_DIR + " ");
        assertThat(script).contains("-DskipTests package");
        assertThat(script).contains("test -Dtest='AppTest#works'");
    }

    @Test
    void selectedTestsRunOffline() {
        String script = ExecutionScripts.test("AppTest#works");

        assertThat(script).contains("mvn -B -ntp -o ");
        assertThat(script).contains(" test -Dtest='AppTest#works'");
        assertThat(script).contains("-Dsurefire.failIfNoSpecifiedTests=true");
    }
}
