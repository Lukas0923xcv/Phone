package io.github.lukas0923xcv.phonelauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The files that build and publish the app. An APK reaches the phone only when every test job has
 * passed, the signing key reaches only the steps that sign, and the build pulls in nothing from
 * outside that could change under it.
 */
class BuildFilesTest {

    private val module = File(System.getProperty("phone.app.dir") ?: ".").canonicalFile
    private val repo = module.parentFile
    private val workflowFile = File(repo, ".github/workflows/build.yml")
    private val workflow: List<String> by lazy {
        assertTrue("missing $workflowFile", workflowFile.isFile)
        workflowFile.readLines()
    }
    private val gradle: String by lazy { File(module, "build.gradle.kts").readText() }

    /** The lines of each job, by its key. A job starts at a key indented by two spaces under "jobs:". */
    private val jobs: Map<String, List<String>> by lazy {
        val start = workflow.indexOf("jobs:")
        assertTrue(start >= 0)
        val out = LinkedHashMap<String, MutableList<String>>()
        var current: MutableList<String>? = null
        for (line in workflow.drop(start + 1)) {
            val key = Regex("^  ([a-z-]+):$").find(line)?.groupValues?.get(1)
            if (key != null) {
                current = ArrayList()
                out[key] = current
            } else {
                current?.add(line)
            }
        }
        out
    }

    private fun job(name: String): List<String> = jobs[name] ?: error("the workflow has no job $name")

    /** The names of a job's steps, in order. */
    private fun steps(name: String): List<String> =
        job(name).mapNotNull { Regex("^      - name: (.+)$").find(it)?.groupValues?.get(1) }

    /** The lines of one step of a job. */
    private fun step(jobName: String, stepName: String): List<String> {
        val lines = job(jobName)
        val start = lines.indexOf("      - name: $stepName")
        assertTrue("the job $jobName has no step '$stepName'", start >= 0)
        return lines.drop(start).let { rest -> rest.take(1) + rest.drop(1).takeWhile { !it.startsWith("      - name:") } }
    }

    private fun code(lines: List<String>): List<String> = lines.filterNot { it.trimStart().startsWith("#") }

    // When it runs

    @Test
    fun `the workflow runs on a push to main and by hand, on nothing else`() {
        val start = workflow.indexOf("on:")
        val block = workflow.drop(start + 1).takeWhile { it.isBlank() || it.startsWith(" ") }.filter { it.isNotBlank() }
        assertEquals(listOf("  push:", "    branches:", "      - main", "  workflow_dispatch:"), block)
    }

    @Test
    fun `nothing in the workflow runs code from a pull request with the secrets at hand`() {
        val text = code(workflow).joinToString("\n")
        assertFalse("pull_request_target" in text)
        assertFalse("pull_request" in text)
        assertFalse("workflow_run" in text)
        assertFalse("issue_comment" in text)
    }

    @Test
    fun `a newer push stops the run of an older one`() {
        val start = workflow.indexOf("concurrency:")
        assertTrue(start >= 0)
        assertEquals("  group: build-\${{ github.ref }}", workflow[start + 1])
        assertEquals("  cancel-in-progress: true", workflow[start + 2])
    }

    // What the jobs may do

    @Test
    fun `there are four jobs`() {
        assertEquals(listOf("build", "emulator", "release-check", "publish"), jobs.keys.toList())
    }

    @Test
    fun `by default a job may only read the repository`() {
        val start = workflow.indexOf("permissions:")
        assertTrue("no permissions at the top", start >= 0 && start < workflow.indexOf("jobs:"))
        assertEquals("  contents: read", workflow[start + 1])
        assertTrue(workflow[start + 2].isBlank())
    }

    @Test
    fun `only the publishing job may write, and only releases`() {
        for ((name, lines) in jobs) {
            val writes = code(lines).filter { Regex(":\\s*write\\b").containsMatchIn(it) || "write-all" in it }
            if (name == "publish") assertEquals(listOf("      contents: write"), writes)
            else assertTrue("the job $name asks for write access: $writes", writes.isEmpty())
        }
    }

    @Test
    fun `every job has a name and runs on a fresh Linux machine`() {
        for ((name, lines) in jobs) {
            assertTrue("$name has no name", lines.any { it.startsWith("    name: ") })
            assertTrue("$name does not say where it runs", "    runs-on: ubuntu-latest" in lines)
        }
    }

    @Test
    fun `the emulator jobs give up after an hour`() {
        for (name in listOf("emulator", "release-check")) assertTrue("    timeout-minutes: 60" in job(name))
    }

    // Publishing

    @Test
    fun `the APK is published only after every other job has passed`() {
        val needs = job("publish").single { it.trimStart().startsWith("needs:") }
        val named = needs.substringAfter('[').substringBefore(']').split(',').map { it.trim() }.toSet()
        assertEquals(jobs.keys - "publish", named)
    }

    @Test
    fun `nothing is published from another branch or without the real key`() {
        assertTrue("    if: needs.build.outputs.signed == 'true' && github.ref == 'refs/heads/main'" in job("publish"))
    }

    @Test
    fun `the publishing job does not ignore a failed job`() {
        val text = code(job("publish")).joinToString("\n")
        assertFalse("always()" in text)
        assertFalse("failure()" in text)
        assertFalse("continue-on-error" in text)
    }

    @Test
    fun `no job carries on after a failed step`() {
        assertTrue(code(workflow).none { "continue-on-error" in it })
    }

    @Test
    fun `the publishing job builds nothing, it hands on the APK that was tested`() {
        assertEquals(listOf("Download the signed APK", "Publish 'latest' release"), steps("publish"))
        val text = code(job("publish")).joinToString("\n")
        assertFalse("gradlew" in text)
        assertFalse("actions/checkout" in text)
        assertTrue("name: phone-launcher" in text)
    }

    @Test
    fun `a failed upload is tried again, and the job fails when none gets through`() {
        val lines = code(step("publish", "Publish 'latest' release")).map { it.trim() }
        val loop = lines.indexOfFirst { it.startsWith("for attempt in ") }
        assertTrue("the upload is tried once only", loop >= 0)
        assertTrue(lines[loop].removePrefix("for attempt in ").removeSuffix("; do").split(' ').size >= 3)
        val delete = lines.indexOfFirst { it.startsWith("gh release delete latest") }
        val create = lines.indexOfFirst { it.startsWith("if gh release create latest phone-launcher.apk") }
        val done = lines.indexOf("done")
        // Both inside the loop: a release left half made by a failed try is cleared away before the next one.
        assertTrue(delete in (loop + 1) until create)
        assertTrue(create in (loop + 1) until done)
        assertEquals("exit 0", lines[lines.indexOf("then") + 1])
        // After the last try the step ends with an error, so the run is red and not quietly without a download.
        assertEquals("exit 1", lines[done + 1])
        assertEquals(1, lines.count { it.startsWith("gh release delete") })
        assertEquals(1, lines.count { "gh release create" in it })
    }

    @Test
    fun `the release is made for the commit that was tested`() {
        val text = step("publish", "Publish 'latest' release").joinToString("\n")
        assertTrue("--target \"\$GITHUB_SHA\"" in text)
        assertTrue("--title \"Phone Launcher \$VERSION\"" in text)
        assertTrue("VERSION: \${{ needs.build.outputs.version }}" in text)
    }

    @Test
    fun `the APK that is published is the one the build job checked and uploaded`() {
        val upload = step("build", "Upload APK as workflow artifact")
        assertTrue("          name: phone-launcher" in upload)
        assertTrue("          path: app/build/outputs/apk/release/app-release.apk" in upload)
        assertTrue("          if-no-files-found: error" in upload)
        assertTrue("        if: steps.signing.outputs.available == 'true'" in upload)
    }

    @Test
    fun `the release names the commit it was built from`() {
        val publish = step("publish", "Publish 'latest' release").joinToString("\n")
        assertTrue("--target \"\$GITHUB_SHA\"" in publish)
        assertTrue("--title \"Phone Launcher \$VERSION\"" in publish)
        assertTrue("VERSION: \${{ needs.build.outputs.version }}" in publish)
    }

    // Secrets

    @Test
    fun `a secret is only ever handed to a step as a variable, never written into a command`() {
        val withSecrets = code(workflow).filter { "secrets." in it }
        assertTrue(withSecrets.isNotEmpty())
        for (line in withSecrets) {
            assertTrue("a secret outside a variable: $line", Regex("^ {10}[A-Z_0-9]+: \\$\\{\\{ secrets\\.[A-Z_0-9]+ }}$").matches(line))
        }
    }

    @Test
    fun `the signing key reaches only the two steps that sign`() {
        for ((name, lines) in jobs) {
            if (name != "build") assertTrue("the job $name sees the signing key", code(lines).none { "secrets.KEYSTORE" in it })
        }
        val holders = steps("build").filter { stepName -> step("build", stepName).any { "secrets.KEYSTORE" in it } }
        assertEquals(listOf("Restore signing key", "Build release APK"), holders)
    }

    @Test
    fun `the workflow uses three secrets and no more`() {
        val names = code(workflow).flatMap { Regex("secrets\\.([A-Z_0-9]+)").findAll(it).map { m -> m.groupValues[1] } }.toSet()
        assertEquals(setOf("KEYSTORE_BASE64", "KEYSTORE_PASSWORD", "GITHUB_TOKEN"), names)
    }

    @Test
    fun `no step prints a secret`() {
        for (line in code(workflow)) {
            val echoes = Regex("echo\\s+\"?\\$\\{?(KEYSTORE_PASSWORD|GH_TOKEN|GITHUB_TOKEN)").containsMatchIn(line)
            assertFalse("a secret is printed: $line", echoes)
        }
        // The keystore itself goes through echo once, straight into the decoder and a file.
        val restored = code(workflow).filter { "echo \"\$KEYSTORE_BASE64\"" in it }
        assertEquals(2, restored.size)
        for (line in restored) assertTrue(line.trim() == "echo \"\$KEYSTORE_BASE64\" | base64 -d > release.jks")
    }

    @Test
    fun `the release check signs with a key made on the spot`() {
        val signing = step("release-check", "Build and sign the release APK with a throwaway key").joinToString("\n")
        assertTrue("KEYSTORE_PASSWORD: throwaway-check-only" in signing)
        assertTrue("keytool -genkeypair -keystore throwaway.jks" in signing)
        assertTrue("-alias phonelauncher" in signing)
        assertTrue("apksigner" in signing)
    }

    @Test
    fun `keys never get into the repository`() {
        val ignored = File(repo, ".gitignore").readLines().map { it.trim() }
        for (pattern in listOf("*.jks", "*.keystore", "*.p12", "local.properties")) assertTrue(pattern, pattern in ignored)
        val keys = repo.walkTopDown().onEnter { it.name != ".git" && it.name != "build" && it.name != ".gradle" }
            .filter { it.isFile && it.extension in setOf("jks", "keystore", "p12", "pem", "key") }.toList()
        // CI restores release.jks into the checkout for the build. It is ignored, so it cannot be committed.
        assertTrue("key files in the repository: $keys", keys.all { it.name == "release.jks" || it.name == "throwaway.jks" })
    }

    // Actions from outside

    @Test
    fun `an action that does not come from GitHub is pinned to a commit`() {
        val used = code(workflow).mapNotNull { Regex("^\\s+uses: (\\S+)$").find(it)?.groupValues?.get(1) }
        assertTrue(used.size >= 10)
        for (action in used) {
            if (action.startsWith("actions/")) continue
            assertTrue("$action can change under the build", Regex("^[\\w.-]+/[\\w.-]+@[0-9a-f]{40}$").matches(action))
        }
    }

    @Test
    fun `the actions are the five the build needs`() {
        val used = code(workflow).mapNotNull { Regex("^\\s+uses: ([^@\\s]+)@").find(it)?.groupValues?.get(1) }.toSet()
        assertEquals(
            setOf(
                "actions/checkout", "actions/setup-java", "actions/upload-artifact", "actions/download-artifact",
                "reactivecircus/android-emulator-runner",
            ),
            used,
        )
    }

    @Test
    fun `both emulator jobs use the same pinned emulator action`() {
        val pins = code(workflow).filter { "android-emulator-runner@" in it }.map { it.trim() }
        assertEquals(2, pins.size)
        assertEquals(1, pins.toSet().size)
    }

    // What is tested before an APK exists

    @Test
    fun `the tests run before the release APK is built`() {
        val order = steps("build")
        val build = order.indexOf("Build release APK")
        assertTrue(build > 0)
        for (before in listOf("Self-test of the stand-in for Claude", "Self-test of the emulator test", "Unit tests and lint")) {
            assertTrue("'$before' runs after the release build", order.indexOf(before) in 0 until build)
        }
    }

    @Test
    fun `the permissions and the signature are checked before the APK is handed on`() {
        val order = steps("build")
        val upload = order.indexOf("Upload APK as workflow artifact")
        assertEquals(order.size - 1, upload)
        assertTrue(order.indexOf("Check the permissions the APK asks for") in 0 until upload)
        assertTrue(order.indexOf("Verify signature") in 0 until upload)
    }

    @Test
    fun `unit tests and lint both run, and a failure stops the build`() {
        val line = step("build", "Unit tests and lint").single { it.trimStart().startsWith("run:") }
        assertTrue("testDebugUnitTest" in line)
        assertTrue("lintDebug" in line)
        assertFalse("--continue" in line)
        assertFalse("|| true" in line)
        assertTrue("abortOnError = true" in gradle)
    }

    @Test
    fun `no test step swallows its own failure`() {
        for (line in code(workflow)) {
            if ("|| true" !in line) continue
            // Deleting the old release fails when there is none yet, which is fine.
            assertEquals("gh release delete latest --cleanup-tag --yes --repo \"\$GITHUB_REPOSITORY\" || true", line.trim())
        }
    }

    @Test
    fun `the emulator test runs on Android 13, 14 and 16, each to its end`() {
        val lines = job("emulator")
        assertTrue("        api-level: [33, 34, 36]" in lines)
        assertTrue("      fail-fast: false" in lines)
    }

    @Test
    fun `the oldest emulator is the oldest Android the app installs on`() {
        val levels = job("emulator").single { it.trimStart().startsWith("api-level: [") }
            .substringAfter('[').substringBefore(']').split(',').map { it.trim().toInt() }
        val minSdk = Regex("minSdk = (\\d+)").find(gradle)!!.groupValues[1].toInt()
        val targetSdk = Regex("targetSdk = (\\d+)").find(gradle)!!.groupValues[1].toInt()
        assertEquals(minSdk, levels.min())
        assertEquals(targetSdk, levels.max())
    }

    @Test
    fun `the emulator jobs test the APK they have just built`() {
        val debug = step("emulator", "Run the smoke test on an emulator")
        assertTrue("          script: python3 ci/smoke_test.py app/build/outputs/apk/debug/app-debug.apk smoke-out" in debug)
        assertTrue(steps("emulator").indexOf("Build debug APK") < steps("emulator").indexOf("Run the smoke test on an emulator"))
        val release = step("release-check", "Run the smoke test against the release APK")
        assertTrue("          script: python3 ci/smoke_test.py app/build/outputs/apk/release/app-release.apk smoke-out" in release)
    }

    @Test
    fun `the release check tells the test which app it installs`() {
        val applicationId = Regex("applicationId = \"([^\"]+)\"").find(gradle)!!.groupValues[1]
        assertTrue("      SMOKE_APP_ID: $applicationId" in job("release-check"))
        assertTrue(code(job("emulator")).none { "SMOKE_APP_ID" in it })
    }

    @Test
    fun `the debug and the release test run on the same kind of phone`() {
        fun settings(lines: List<String>) = lines.map { it.trim() }
            .filter { it.startsWith("target:") || it.startsWith("arch:") || it.startsWith("profile:") ||
                it.startsWith("disable-animations:") || it.startsWith("emulator-options:") }
        val debug = settings(step("emulator", "Run the smoke test on an emulator"))
        val release = settings(step("release-check", "Run the smoke test against the release APK"))
        assertEquals(5, debug.size)
        assertEquals(debug, release)
    }

    @Test
    fun `screenshots and logs are kept when a test fails`() {
        for (name in listOf("emulator", "release-check")) {
            val keep = step(name, "Keep screenshots and logs")
            assertTrue("        if: always()" in keep)
            assertTrue("          path: smoke-out" in keep)
        }
    }

    @Test
    fun `the README counts the steps of the emulator test as the test lists them`() {
        val script = File(repo, "ci/smoke_test.py").readText()
        val list = script.substringAfter("\n    steps = [\n").substringBefore("\n    ]\n").lines()
        val steps = list.count { it.trimStart().startsWith("(\"") }
        assertEquals("a line of the list of steps is no step", list.size, steps)
        assertTrue("the list of steps was not found", steps > 20)
        val readme = File(repo, "README.md").readText()
        assertTrue("the README does not say 'It has $steps steps.'", "It has $steps steps." in readme)
        // Every step that talks to the stand-in for Claude has its line in the README's list.
        val withClaude = list.count { "claude)" in it }
        val words = mapOf(10 to "Ten", 11 to "Eleven", 12 to "Twelve", 13 to "Thirteen", 14 to "Fourteen", 15 to "Fifteen")
        val opening = "${words[withClaude]} steps are about Claude and the notification cleanup:\n"
        assertTrue("the README does not say '$opening'", opening in readme)
        val lines = readme.substringAfter(opening).substringBefore("\nThese steps talk to").lines().filter { it.isNotBlank() }
        assertEquals(withClaude, lines.size)
        assertTrue(lines.all { it.startsWith("- ") })
    }

    @Test
    fun `every script the workflow runs is in the repository`() {
        val text = code(workflow).joinToString("\n")
        val scripts = Regex("\\b(ci/[\\w.-]+\\.(?:py|sh))\\b").findAll(text).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("ci/fake_claude.py", "ci/smoke_selftest.py", "ci/smoke_test.py", "ci/check-permissions.sh"), scripts)
        for (script in scripts) assertTrue("missing $script", File(repo, script).isFile)
        assertTrue(File(repo, "gradlew").isFile)
        assertTrue(File(repo, "ci/expected-permissions.txt").isFile)
    }

    @Test
    fun `no step downloads a script and runs it`() {
        for (line in code(workflow)) {
            assertFalse("a download is piped into a shell: $line", Regex("(curl|wget)[^|]*\\|\\s*(sudo\\s+)?(ba)?sh").containsMatchIn(line))
        }
        assertTrue(code(workflow).none { "curl " in it || "wget " in it })
    }

    // The version

    @Test
    fun `the version is the number of commits, so every build installs over the last`() {
        assertTrue("commandLine(\"git\", \"rev-list\", \"--count\", \"HEAD\")" in gradle)
        assertTrue("versionCode = commitCount" in gradle)
        assertTrue("versionName = \"1.0.\$commitCount\"" in gradle)
        val noted = step("build", "Note the version name").joinToString("\n")
        assertTrue("name=1.0.\$(git rev-list --count HEAD)" in noted)
    }

    @Test
    fun `every job that builds fetches the whole history, or the count would be one`() {
        for (name in listOf("build", "emulator", "release-check")) {
            val checkout = step(name, "Checkout repository")
            assertTrue("the job $name counts commits on a shallow copy", "          fetch-depth: 0" in checkout)
        }
    }

    // The Gradle files

    @Test
    fun `the app ships with no library from outside`() {
        val start = gradle.indexOf("dependencies {")
        assertTrue(start >= 0)
        val block = gradle.substring(start, gradle.indexOf("\n}", start)).lines().drop(1).map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("//") }
        assertTrue(block.isNotEmpty())
        for (line in block) assertTrue("the app would ship with: $line", line.startsWith("testImplementation("))
    }

    @Test
    fun `the release build runs the code the tests ran`() {
        assertTrue("isMinifyEnabled = false" in gradle)
        assertFalse("isShrinkResources = true" in gradle)
        assertFalse("proguardFiles" in gradle)
    }

    @Test
    fun `the app keeps its name, so an update never becomes a second app`() {
        val id = "io.github.lukas0923xcv.phonelauncher"
        assertTrue("namespace = \"$id\"" in gradle)
        assertTrue("applicationId = \"$id\"" in gradle)
        assertTrue("applicationIdSuffix = \".debug\"" in gradle)
        val smoke = File(repo, "ci/smoke_test.py").readText()
        assertTrue("NAMESPACE = \"$id\"" in smoke)
        assertTrue("os.environ.get(\"SMOKE_APP_ID\", NAMESPACE + \".debug\")" in smoke)
    }

    @Test
    fun `the release is signed with the key CI restores, under the alias the key was made with`() {
        assertTrue("rootProject.file(\"release.jks\")" in gradle)
        assertTrue("keyAlias = \"phonelauncher\"" in gradle)
        assertTrue("System.getenv(\"KEYSTORE_PASSWORD\")" in gradle)
        assertFalse("a password in the build file", Regex("(storePassword|keyPassword) = \"").containsMatchIn(gradle))
    }

    @Test
    fun `libraries come from Google and Maven Central only`() {
        val settings = File(repo, "settings.gradle.kts").readText()
        val repositories = Regex("\\b(google|mavenCentral|gradlePluginPortal|mavenLocal|jcenter|maven)\\s*[({]").findAll(settings)
            .map { it.groupValues[1] }.toSet()
        assertEquals(setOf("google", "mavenCentral", "gradlePluginPortal"), repositories)
        assertTrue("RepositoriesMode.FAIL_ON_PROJECT_REPOS" in settings)
        assertFalse("repositories {" in gradle)
    }

    @Test
    fun `Gradle itself is fetched from its makers over HTTPS`() {
        val wrapper = File(repo, "gradle/wrapper/gradle-wrapper.properties").readLines()
        val url = wrapper.single { it.startsWith("distributionUrl=") }.substringAfter('=').replace("\\:", ":")
        assertTrue(url, Regex("^https://services\\.gradle\\.org/distributions/gradle-[\\d.]+-bin\\.zip$").matches(url))
        assertTrue("validateDistributionUrl=true" in wrapper)
    }

    @Test
    fun `the tests run against Android's class library without a phone`() {
        assertTrue("unitTests.isReturnDefaultValues = true" in gradle)
    }
}
