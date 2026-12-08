package io.github.lukas0923xcv.phonelauncher

import io.github.lukas0923xcv.phonelauncher.safety.SafetyState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * What the app tells Android about itself: which permissions it asks for, which screens and
 * services other apps can reach, and what stays out of backups. The promises of the README
 * ("installing changes nothing", the list of permissions) are checked here against the manifest.
 */
class ManifestTest {

    private val module = File(System.getProperty("phone.app.dir") ?: ".").canonicalFile
    private val repo = module.parentFile
    private val main = File(module, "src/main")
    private val res = File(main, "res")
    private val android = "http://schemas.android.com/apk/res/android"
    private val packageName = "io.github.lukas0923xcv.phonelauncher"

    private fun parse(file: File): Element {
        assertTrue("missing $file", file.isFile)
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private val manifest: Element by lazy { parse(File(main, "AndroidManifest.xml")) }
    private val application: Element by lazy { children(manifest, "application").single() }

    private fun children(parent: Element, tag: String): List<Element> {
        val out = ArrayList<Element>()
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.takeIf { it.tagName == tag }?.let { out += it }
        return out
    }

    private fun everything(parent: Element): List<Element> {
        val out = ArrayList<Element>()
        val nodes = parent.getElementsByTagName("*")
        for (i in 0 until nodes.length) out += nodes.item(i) as Element
        return out
    }

    private fun attr(element: Element, name: String): String? =
        element.getAttributeNS(android, name).takeIf { element.hasAttributeNS(android, name) }

    private fun name(element: Element): String = attr(element, "name") ?: error("<${element.tagName}> without a name")

    private val components: List<Element> by lazy {
        listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { children(application, it) }
    }

    private fun component(shortName: String): Element =
        components.singleOrNull { name(it) == shortName } ?: error("$shortName is not in the manifest")

    private fun actions(component: Element): Set<String> =
        children(component, "intent-filter").flatMap { children(it, "action") }.map { name(it) }.toSet()

    private fun categories(component: Element): Set<String> =
        children(component, "intent-filter").flatMap { children(it, "category") }.map { name(it) }.toSet()

    private val permissions: List<String> by lazy { children(manifest, "uses-permission").map { name(it) } }

    // Permissions

    @Test
    fun `the manifest asks for exactly the permissions the build allows`() {
        val allowed = File(repo, "ci/expected-permissions.txt").readLines().filter { it.isNotBlank() }
        assertEquals(allowed.sorted(), permissions.sorted())
    }

    @Test
    fun `no permission is asked for twice`() {
        assertEquals(permissions.size, permissions.toSet().size)
    }

    @Test
    fun `the list of allowed permissions is sorted the way the build compares it`() {
        val allowed = File(repo, "ci/expected-permissions.txt").readLines().filter { it.isNotBlank() }
        assertEquals(allowed.sorted(), allowed)
        assertEquals(allowed.size, allowed.toSet().size)
    }

    @Test
    fun `the README names every permission, and no other`() {
        val readme = File(repo, "README.md").readLines()
        val start = readme.indexOfFirst { it.startsWith("Phone Launcher asks for these permissions") }
        assertTrue("the README has no list of permissions", start >= 0)
        val named = readme.drop(start + 1).dropWhile { !it.startsWith("|") }.takeWhile { it.startsWith("|") }
            .mapNotNull { Regex("^\\| `([A-Z_]+)` \\|").find(it)?.groupValues?.get(1) }
        assertEquals(permissions.map { it.substringAfterLast('.') }.sorted(), named.sorted())
    }

    @Test
    fun `the app asks for nothing that reads messages, contacts, the place or the microphone`() {
        val refused = listOf(
            "CONTACTS", "SMS", "CALL_LOG", "LOCATION", "RECORD_AUDIO", "CAMERA", "READ_PHONE", "EXTERNAL_STORAGE",
            "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO", "SYSTEM_ALERT_WINDOW", "REQUEST_INSTALL_PACKAGES", "BLUETOOTH",
            "ACCOUNTS", "CALENDAR", "BODY_SENSORS", "POST_NOTIFICATIONS", "FOREGROUND_SERVICE", "BOOT_COMPLETED",
            "WAKE_LOCK", "PACKAGE_USAGE_STATS",
        )
        for (permission in permissions) {
            assertTrue("$permission is not expected", refused.none { permission.contains(it) })
        }
    }

    // What makes the app a home screen

    @Test
    fun `installing the app changes nothing, since the home screen entry ships switched off`() {
        assertEquals("false", attr(component(".HomeAlias"), "enabled"))
    }

    @Test
    fun `only the alias offers itself as a home screen`() {
        val home = components.filter { "android.intent.category.HOME" in categories(it) }
        assertEquals(listOf(".HomeAlias"), home.map { name(it) })
    }

    @Test
    fun `the alias is a complete home screen entry and leads to the home screen`() {
        val alias = component(".HomeAlias")
        assertEquals(setOf("android.intent.action.MAIN"), actions(alias))
        assertEquals(setOf("android.intent.category.HOME", "android.intent.category.DEFAULT"), categories(alias))
        assertEquals("true", attr(alias, "exported"))
        assertEquals(".home.HomeActivity", attr(alias, "targetActivity"))
    }

    @Test
    fun `the home screen can only be reached through the alias`() {
        val home = component(".home.HomeActivity")
        assertEquals("false", attr(home, "exported"))
        assertTrue(children(home, "intent-filter").isEmpty())
    }

    @Test
    fun `the home screen is one task that the keyboard resizes and that never turns`() {
        val home = component(".home.HomeActivity")
        assertEquals("singleTask", attr(home, "launchMode"))
        // adjustResize keeps the Claude input row above the keyboard.
        assertEquals("adjustResize", attr(home, "windowSoftInputMode"))
        assertEquals("nosensor", attr(home, "screenOrientation"))
        assertEquals("true", attr(home, "stateNotNeeded"))
        assertEquals("", attr(home, "taskAffinity"))
    }

    @Test
    fun `the alias comes after the screen it stands for`() {
        // Android reads the manifest from top to bottom and refuses an alias whose target it has not seen.
        val names = components.map { name(it) }
        assertTrue(names.indexOf(".home.HomeActivity") < names.indexOf(".HomeAlias"))
    }

    @Test
    fun `the app icon opens the switch, not the home screen`() {
        val launcher = components.filter { "android.intent.category.LAUNCHER" in categories(it) }
        assertEquals(listOf(".safety.SwitchActivity"), launcher.map { name(it) })
        assertEquals("singleTop", attr(launcher.single(), "launchMode"))
    }

    // What other apps can reach

    @Test
    fun `every part of the app says whether other apps can reach it`() {
        for (c in components) assertNotNull("${name(c)} does not say whether it is exported", attr(c, "exported"))
    }

    @Test
    fun `only the parts Android itself has to start are open to other apps`() {
        val open = components.filter { attr(it, "exported") == "true" }.map { name(it) }.toSet()
        assertEquals(
            setOf(
                ".safety.SwitchActivity", ".home.PinItemActivity", ".HomeAlias",
                ".notify.CleanupService", ".safety.SwitchTileService", ".home.LockService",
            ),
            open,
        )
    }

    @Test
    fun `whatever is open to other apps says what it is for`() {
        for (c in components.filter { attr(it, "exported") == "true" }) {
            assertTrue("${name(c)} is open without an intent filter", children(c, "intent-filter").isNotEmpty())
        }
    }

    @Test
    fun `every service can only be bound by Android`() {
        val services = children(application, "service")
        assertEquals(3, services.size)
        val systemOnly = mapOf(
            ".notify.CleanupService" to "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
            ".safety.SwitchTileService" to "android.permission.BIND_QUICK_SETTINGS_TILE",
            ".home.LockService" to "android.permission.BIND_ACCESSIBILITY_SERVICE",
        )
        for (service in services) assertEquals(name(service), systemOnly[name(service)], attr(service, "permission"))
    }

    @Test
    fun `each service answers to the one request Android sends it`() {
        assertEquals(
            setOf("android.service.notification.NotificationListenerService"),
            actions(component(".notify.CleanupService")),
        )
        assertEquals(setOf("android.service.quicksettings.action.QS_TILE"), actions(component(".safety.SwitchTileService")))
        assertEquals(
            setOf("android.accessibilityservice.AccessibilityService"),
            actions(component(".home.LockService")),
        )
    }

    @Test
    fun `the screen for pinned shortcuts and widgets takes both requests`() {
        assertEquals(
            setOf("android.content.pm.action.CONFIRM_PIN_SHORTCUT", "android.content.pm.action.CONFIRM_PIN_APPWIDGET"),
            actions(component(".home.PinItemActivity")),
        )
    }

    @Test
    fun `there is no receiver and no provider`() {
        // Nothing starts the app behind the user's back, and nothing hands its data to other apps.
        assertTrue(children(application, "receiver").isEmpty())
        assertTrue(children(application, "provider").isEmpty())
    }

    @Test
    fun `the screens of the launcher stay out of the list of recent apps`() {
        for (activity in children(application, "activity").filter { name(it) != ".home.HomeActivity" }) {
            assertEquals(name(activity), "true", attr(activity, "excludeFromRecents"))
        }
    }

    // The manifest and the code agree

    @Test
    fun `every screen and service in the manifest has its class`() {
        val kotlin = File(main, "kotlin/" + packageName.replace('.', '/'))
        val named = components.filter { it.tagName != "activity-alias" }.map { name(it) } +
            (attr(application, "name") ?: error("the application has no class"))
        for (short in named) {
            assertTrue("$short must start with a dot", short.startsWith("."))
            val file = File(kotlin, short.removePrefix(".").replace('.', '/') + ".kt")
            assertTrue("$short has no file $file", file.isFile)
            val simple = short.substringAfterLast('.')
            assertTrue("$file does not declare $simple", Regex("class $simple\\b").containsMatchIn(file.readText()))
        }
    }

    @Test
    fun `no part of the app is listed twice`() {
        val names = components.map { name(it) }
        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun `every resource the manifest points at exists`() {
        val strings = everything(parse(File(res, "values/strings.xml"))).map { it.getAttribute("name") }.toSet()
        val styles = everything(parse(File(res, "values/themes.xml"))).filter { it.tagName == "style" }
            .map { it.getAttribute("name") }.toSet()
        val references = (everything(manifest) + manifest).flatMap { element ->
            (0 until element.attributes.length).map { element.attributes.item(it).nodeValue }
        }.filter { it.startsWith("@") }
        assertTrue(references.size > 10)
        for (reference in references) {
            val (type, entry) = reference.removePrefix("@").split('/', limit = 2)
            val found = when (type) {
                "string" -> entry in strings
                "style" -> entry in styles
                "xml" -> File(res, "xml/$entry.xml").isFile
                "drawable" -> File(res, "drawable/$entry.xml").isFile
                "mipmap" -> res.listFiles().orEmpty().any { it.name.startsWith("mipmap") && File(it, "$entry.xml").isFile }
                else -> false
            }
            assertTrue("$reference does not exist", found)
        }
    }

    @Test
    fun `the dark theme has every theme the manifest uses at the top`() {
        val light = everything(parse(File(res, "values/themes.xml"))).filter { it.tagName == "style" }
            .map { it.getAttribute("name") }.toSet()
        val dark = everything(parse(File(res, "values-night/themes.xml"))).filter { it.tagName == "style" }
            .map { it.getAttribute("name") }.toSet()
        assertTrue("a dark theme without a light one: ${dark - light}", light.containsAll(dark))
        assertTrue("Theme.PhoneLauncher" in dark)
    }

    // The lock service

    @Test
    fun `the lock service may not read the screen and listens to nothing`() {
        val service = parse(File(res, "xml/lock_service.xml"))
        assertEquals("false", attr(service, "canRetrieveWindowContent"))
        assertFalse("the lock service asks for events", service.hasAttributeNS(android, "accessibilityEventTypes"))
        assertFalse(service.hasAttributeNS(android, "canPerformGestures"))
        assertFalse(service.hasAttributeNS(android, "canRequestTouchExplorationMode"))
        assertFalse(service.hasAttributeNS(android, "canRequestFilterKeyEvents"))
        assertFalse(service.hasAttributeNS(android, "accessibilityFlags"))
        assertNotNull(attr(service, "description"))
        assertNotNull(attr(service, "summary"))
    }

    // Backups

    private class Exclusion(val domain: String, val path: String) {
        override fun toString() = "$domain:$path"
    }

    private fun exclusions(parent: Element): List<Exclusion> =
        children(parent, "exclude").map { Exclusion(it.getAttribute("domain"), it.getAttribute("path")) }

    /** The name of the preferences file a class keeps, as its source says it. */
    private fun preferencesFileOf(path: String): String {
        val source = File(main, "kotlin/" + packageName.replace('.', '/') + "/" + path).readText()
        assertTrue("$path does not open its preferences by FILE", "getSharedPreferences(FILE," in source)
        return Regex("const val FILE = \"([a-z_]+)\"").findAll(source).single().groupValues[1]
    }

    private val expectedExclusions: Set<String> by lazy {
        setOf(
            "sharedpref:${SafetyState.FILE}.xml", "sharedpref:${preferencesFileOf("ai/ApiKeyStore.kt")}.xml",
            "file:claude/cleaned.json", "file:claude/filter.json",
        )
    }

    @Test
    fun `the crash memory is read from the file the backup rules name`() {
        assertEquals(SafetyState.FILE, preferencesFileOf("safety/SafetyState.kt"))
    }

    @Test
    fun `the settings themselves are part of a backup`() {
        val settings = preferencesFileOf("settings/Prefs.kt")
        assertTrue(expectedExclusions.none { it == "sharedpref:$settings.xml" })
        assertTrue(settings != SafetyState.FILE && settings != preferencesFileOf("ai/ApiKeyStore.kt"))
    }

    @Test
    fun `the key, the crash memory and the notification texts stay out of cloud backups and transfers`() {
        val rules = parse(File(res, "xml/data_extraction_rules.xml"))
        val cloud = exclusions(children(rules, "cloud-backup").single()).map { it.toString() }.toSet()
        val transfer = exclusions(children(rules, "device-transfer").single()).map { it.toString() }.toSet()
        assertEquals(expectedExclusions, cloud)
        assertEquals(expectedExclusions, transfer)
    }

    @Test
    fun `older backups leave out the same files`() {
        val old = exclusions(parse(File(res, "xml/backup_rules.xml"))).map { it.toString() }.toSet()
        assertEquals(expectedExclusions, old)
    }

    @Test
    fun `the files left out of backups are the ones the code writes`() {
        val kotlin = File(main, "kotlin").walkTopDown().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        assertTrue("\"claude/filter.json\"" in kotlin)
        assertTrue("File(dir, \"cleaned.json\")" in kotlin)
        assertTrue("filesDir, \"claude\")" in kotlin)
    }

    @Test
    fun `the manifest names both sets of backup rules`() {
        assertEquals("@xml/data_extraction_rules", attr(application, "dataExtractionRules"))
        assertEquals("@xml/backup_rules", attr(application, "fullBackupContent"))
    }

    // Test hooks

    @Test
    fun `the crash markers of the emulator test do nothing in a release build`() {
        val home = File(main, "kotlin/" + packageName.replace('.', '/') + "/home/HomeActivity.kt").readText()
        val start = home.indexOf("private fun failOnPurposeIfAsked()")
        assertTrue(start >= 0)
        val body = home.substring(start, home.indexOf("\n    }\n", start))
        val guard = body.indexOf("if (!debuggable) return")
        assertTrue("the markers are read without asking whether this is a debug build", guard >= 0)
        for (marker in listOf("crash_on_start", "crash_once", "kill_on_start")) {
            assertTrue("$marker is read before the check", body.indexOf(marker) > guard)
            assertEquals("$marker is read somewhere else too", 1, Regex("\"$marker\"").findAll(home).count())
        }
        assertTrue("FLAG_DEBUGGABLE" in body)
    }

    @Test
    fun `no other file of the app reads the markers`() {
        val files = File(main, "kotlin").walkTopDown().filter { it.extension == "kt" && it.name != "HomeActivity.kt" }
        for (file in files) {
            val text = file.readText()
            for (marker in listOf("crash_on_start", "crash_once", "kill_on_start")) {
                assertFalse("${file.name} mentions $marker", marker in text)
            }
        }
    }

    @Test
    fun `the manifest does not switch on debugging or clear text traffic`() {
        assertFalse(application.hasAttributeNS(android, "debuggable"))
        assertFalse(application.hasAttributeNS(android, "usesCleartextTraffic"))
        assertFalse(application.hasAttributeNS(android, "networkSecurityConfig"))
        assertFalse(application.hasAttributeNS(android, "testOnly"))
    }

    // The debug build

    @Test
    fun `only the debug build may talk without encryption, and only to the test machine`() {
        val debug = parse(File(module, "src/debug/AndroidManifest.xml"))
        val debugApplication = children(debug, "application").single()
        assertEquals("@xml/debug_network", attr(debugApplication, "networkSecurityConfig"))
        assertTrue("the debug manifest adds permissions", children(debug, "uses-permission").isEmpty())
        assertTrue("the debug manifest adds screens or services", everything(debugApplication).isEmpty())

        val config = parse(File(module, "src/debug/res/xml/debug_network.xml"))
        assertTrue("clear text is allowed for every host", children(config, "base-config").isEmpty())
        val domains = children(config, "domain-config").single()
        assertEquals("true", domains.getAttribute("cleartextTrafficPermitted"))
        val hosts = children(domains, "domain")
        assertEquals(setOf("10.0.2.2", "127.0.0.1", "localhost"), hosts.map { it.textContent.trim() }.toSet())
        for (host in hosts) assertEquals("false", host.getAttribute("includeSubdomains"))
    }

    @Test
    fun `the hosts the debug build may reach in clear text are the ones the code accepts`() {
        val endpoint = File(main, "kotlin/" + packageName.replace('.', '/') + "/ai/ClaudeEndpoint.kt").readText()
        val line = endpoint.lines().single { "TEST_HOSTS = setOf(" in it }
        val inCode = Regex("\"([^\"]+)\"").findAll(line).map { it.groupValues[1] }.toSet()
        val config = parse(File(module, "src/debug/res/xml/debug_network.xml"))
        val inConfig = children(children(config, "domain-config").single(), "domain").map { it.textContent.trim() }.toSet()
        assertEquals(inConfig, inCode)
    }

    @Test
    fun `the release build has no folder of its own that could add exceptions`() {
        assertFalse(File(module, "src/release").exists())
        val folders = File(module, "src").listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.toSet()
        assertEquals(setOf("main", "debug", "test"), folders)
    }
}
