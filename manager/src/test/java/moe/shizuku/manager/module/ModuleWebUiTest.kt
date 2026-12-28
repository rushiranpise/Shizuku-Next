package moe.shizuku.manager.module

import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * What a module's WebUI may do, and what it is told.
 *
 * A module's page has a bridge back into an app that runs commands as shell, so the rules have to
 * hold on their own: the shell bridge only when the module asked for one, access is Full and the
 * module is on, and a service only under Full access with background actions allowed. The answers
 * are the format's, read back here as JSON rather than compared as strings, so a page parsing them
 * gets what the documentation says it will.
 */
class ModuleWebUiTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** A module on disk, made afresh each call so a test can ask for more than one. */
    private fun module(
        id: String = "my-module",
        bridge: Boolean = true,
        enabled: Boolean = true
    ): AdbModule {
        val dir = File(folder.root, id).apply { mkdirs() }
        File(dir, ModuleProp.FILE_NAME)
            .writeText("id=$id\nname=My Module\nusesShellBridge=$bridge\n")

        val marker = File(dir, AdbModule.DISABLE_MARKER)
        if (enabled) marker.delete() else marker.writeText("")

        return AdbModule(ModuleProp.parse(File(dir, ModuleProp.FILE_NAME).readText())!!, dir)
    }

    private fun field(json: String, name: String): String? =
        (Json.parseToJsonElement(json) as? JsonObject)?.get(name)?.jsonPrimitive?.content

    private fun fakeProcess(): Process = object : Process() {
        override fun getOutputStream() = java.io.ByteArrayOutputStream()
        override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
        override fun waitFor() = 0
        override fun exitValue(): Int = throw IllegalThreadStateException("still running")
        override fun destroy() {}
    }

    /** In-memory [SharedPreferences] double for exercising the real record storage format. */
    private fun fakePreferences(): SharedPreferences {
        val values = mutableMapOf<String, Any?>()
        fun editor(): SharedPreferences.Editor = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "putString" -> {
                    values[args[0] as String] = args[1]
                    proxy
                }
                "putStringSet" -> {
                    values[args[0] as String] =
                        (args[1] as? Set<*>)?.map { it.toString() }?.toSet()
                    proxy
                }
                "remove" -> {
                    values.remove(args[0] as String)
                    proxy
                }
                "commit" -> true
                "apply" -> Unit
                else -> throw AssertionError("Unexpected editor method: ${method.name}")
            }
        } as SharedPreferences.Editor

        return Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getString" -> values[args[0] as String] ?: args[1]
                "getStringSet" ->
                    (values[args[0] as String] as? Set<*>)?.map { it.toString() }?.toSet()
                        ?: args[1]
                "contains" -> values.containsKey(args[0] as String)
                "edit" -> editor()
                else -> throw AssertionError("Unexpected preferences method: ${method.name}")
            }
        } as SharedPreferences
    }

    /** A field of a nested object, which is where the format's pages read their permissions. */
    private fun nested(json: String, parent: String, name: String): String? =
        ((Json.parseToJsonElement(json) as? JsonObject)?.get(parent) as? JsonObject)
            ?.get(name)?.jsonPrimitive?.content

    @Test
    fun `the shell bridge needs the module to ask, full access, and the module on`() {
        assertTrue(ModuleWebUi.canUseShellBridge(module(), ModuleAccessMode.FULL))
        assertFalse(ModuleWebUi.canUseShellBridge(module(enabled = false), ModuleAccessMode.FULL))

        assertFalse(ModuleWebUi.canUseShellBridge(module(), ModuleAccessMode.SAFE))
        assertFalse(ModuleWebUi.canUseShellBridge(module(bridge = false), ModuleAccessMode.FULL))
        assertFalse(ModuleWebUi.canUseShellBridge(module(bridge = false, enabled = false), ModuleAccessMode.FULL))
    }

    @Test
    fun `a trusted module gets the bridge without asking, and nothing else does`() {
        // The format's own rule: a page is told the bridge is there when the module declared it or
        // the user trusted it. A page that is told otherwise says the bridge is missing and names
        // Full access and Full Trust as the way out, which is what this app used to leave a user
        // staring at with both of them already on.
        assertTrue(ModuleWebUi.canUseShellBridge(module(bridge = false), ModuleAccessMode.FULL, trusted = true))

        // Trust is not a way round the other two: switched off is switched off, and Safe is Safe.
        assertFalse(ModuleWebUi.canUseShellBridge(module(bridge = false, enabled = false), ModuleAccessMode.FULL, trusted = true))
        assertFalse(ModuleWebUi.canUseShellBridge(module(bridge = false), ModuleAccessMode.SAFE, trusted = true))

        // A module that did not ask and is not trusted is still refused, which is the whole point.
        assertFalse(ModuleWebUi.canUseShellBridge(module(bridge = false), ModuleAccessMode.FULL, trusted = false))
    }

    @Test
    fun `a service needs full access, background allowed, and the module on`() {
        assertTrue(ModuleWebUi.canRunService(module(), ModuleAccessMode.FULL, true))

        assertFalse(ModuleWebUi.canRunService(module(), ModuleAccessMode.SAFE, true))
        assertFalse(ModuleWebUi.canRunService(module(), ModuleAccessMode.FULL, false))
        assertFalse(ModuleWebUi.canRunService(module(enabled = false), ModuleAccessMode.FULL, true))
    }

    @Test
    fun `auto-starting a service also requires a service script and trust`() {
        val withService = module(id = "with-service").also {
            File(it.directory, ModuleProp.SERVICE_SCRIPT).writeText("#!/system/bin/sh\n")
        }
        val noService = module(id = "no-service")
        val disabled = module(id = "disabled", enabled = false).also {
            File(it.directory, ModuleProp.SERVICE_SCRIPT).writeText("#!/system/bin/sh\n")
        }

        assertTrue(
            ModuleWebUi.canAutoStartService(withService, ModuleAccessMode.FULL, true, trusted = true)
        )
        assertFalse(
            ModuleWebUi.canAutoStartService(withService, ModuleAccessMode.FULL, true, trusted = false)
        )
        assertFalse(
            ModuleWebUi.canAutoStartService(withService, ModuleAccessMode.SAFE, true, trusted = true)
        )
        assertFalse(
            ModuleWebUi.canAutoStartService(withService, ModuleAccessMode.FULL, false, trusted = true)
        )
        assertFalse(
            ModuleWebUi.canAutoStartService(noService, ModuleAccessMode.FULL, true, trusted = true)
        )
        assertFalse(
            ModuleWebUi.canAutoStartService(disabled, ModuleAccessMode.FULL, true, trusted = true)
        )
    }

    @Test
    fun `auto-start launches only eligible modules once per session and resets after stop`() =
        runBlocking {
            val root = folder.newFolder("modules")
            fun makeModule(id: String, withService: Boolean = true, enabled: Boolean = true) {
                val dir = File(root, id).apply { mkdirs() }
                File(dir, ModuleProp.FILE_NAME).writeText("id=$id\nname=$id\n")
                if (withService) File(dir, ModuleProp.SERVICE_SCRIPT).writeText("#!/system/bin/sh\n")
                if (!enabled) File(dir, AdbModule.DISABLE_MARKER).writeText("")
            }

            makeModule("eligible")
            makeModule("untrusted")
            makeModule("disabled", enabled = false)
            makeModule("no-service", withService = false)

            var serverSession = "boot-1:100:50"
            var storedSession: String? = null
            var storedIds = mutableSetOf<String>()
            val completedInSession: (String) -> Set<String> = { key ->
                if (key == storedSession) storedIds.toSet() else emptySet()
            }
            val recordInSession: (String, String) -> Unit = { key, id ->
                if (key != storedSession) {
                    storedSession = key
                    storedIds = mutableSetOf()
                }
                storedIds.add(id)
            }

            AdbModuleManager.onSessionEnded()
            val started = mutableListOf<String>()
            val trusted = setOf("eligible", "disabled", "no-service")
            val logs = mutableListOf<Pair<Boolean, String>>()

            // First call in session starts only eligible module.
            AdbModuleManager.autoStartServicesInRoot(
                root = root,
                currentSession = AdbModuleManager.currentSessionId(),
                mode = ModuleAccessMode.FULL,
                background = true,
                isTrusted = { it in trusted },
                starter = {
                    started += it.id
                    ModuleActionResult(0, "Started.", "")
                },
                log = { warn, msg -> logs += warn to msg },
                resolveServerSession = { serverSession },
                completedInServerSession = completedInSession,
                recordCompletedInServerSession = recordInSession
            )
            assertEquals(listOf("eligible"), started)

            // Safe mode or background off never starts anything.
            AdbModuleManager.onSessionEnded()
            serverSession = "boot-1:101:50"
            val blocked = mutableListOf<String>()
            AdbModuleManager.autoStartServicesInRoot(
                root = root,
                currentSession = AdbModuleManager.currentSessionId(),
                mode = ModuleAccessMode.SAFE,
                background = true,
                isTrusted = { it in trusted },
                starter = { blocked += it.id; ModuleActionResult(0, "Started.", "") },
                log = { warn, msg -> logs += warn to msg },
                resolveServerSession = { serverSession },
                completedInServerSession = completedInSession,
                recordCompletedInServerSession = recordInSession
            )
            assertTrue(blocked.isEmpty())

            // Running twice in the same session does not relaunch, and a failure is retried.
            AdbModuleManager.onSessionEnded()
            serverSession = "boot-1:102:50"
            var attempts = 0
            val runIds = mutableListOf<String>()
            val failFirst: suspend (AdbModule) -> ModuleActionResult = { m ->
                runIds += m.id
                if (attempts++ == 0) ModuleActionResult(-1, "", "not ready")
                else ModuleActionResult(0, "Started.", "")
            }
            val session = AdbModuleManager.currentSessionId()
            AdbModuleManager.autoStartServicesInRoot(
                root, session, ModuleAccessMode.FULL, true, { it in trusted }, failFirst,
                log = { warn, msg -> logs += warn to msg },
                resolveServerSession = { serverSession },
                completedInServerSession = completedInSession,
                recordCompletedInServerSession = recordInSession
            )
            assertEquals(listOf("eligible"), runIds)

            AdbModuleManager.autoStartServicesInRoot(
                root, session, ModuleAccessMode.FULL, true, { it in trusted }, failFirst,
                log = { warn, msg -> logs += warn to msg },
                resolveServerSession = { serverSession },
                completedInServerSession = completedInSession,
                recordCompletedInServerSession = recordInSession
            )
            assertEquals(listOf("eligible", "eligible"), runIds)

            // Third call in same session is skipped after success.
            AdbModuleManager.autoStartServicesInRoot(
                root, session, ModuleAccessMode.FULL, true, { it in trusted }, failFirst,
                log = { warn, msg -> logs += warn to msg },
                resolveServerSession = { serverSession },
                completedInServerSession = completedInSession,
                recordCompletedInServerSession = recordInSession
            )
            assertEquals(listOf("eligible", "eligible"), runIds)

            // After session ends, the new session starts it once again.
            AdbModuleManager.onSessionEnded()
            serverSession = "boot-1:103:50"
            AdbModuleManager.autoStartServicesInRoot(
                root, AdbModuleManager.currentSessionId(), ModuleAccessMode.FULL, true, { it in trusted }, failFirst,
                log = { warn, msg -> logs += warn to msg },
                resolveServerSession = { serverSession },
                completedInServerSession = completedInSession,
                recordCompletedInServerSession = recordInSession
            )
            assertEquals(listOf("eligible", "eligible", "eligible"), runIds)
        }

    @Test
    fun `parseServerSessionKey validates boot id, pid, and start time`() {
        assertEquals(
            "abc-123:4567:89012",
            AdbModuleManager.parseServerSessionKey("abc-123:4567:89012\n")
        )
        assertNull(AdbModuleManager.parseServerSessionKey(null))
        assertNull(AdbModuleManager.parseServerSessionKey(""))
        assertNull(AdbModuleManager.parseServerSessionKey("abc-123:4567:"))
        assertNull(AdbModuleManager.parseServerSessionKey(":4567:89012"))
        assertNull(AdbModuleManager.parseServerSessionKey("abc-123:0:89012"))
        assertNull(AdbModuleManager.parseServerSessionKey("abc-123:notnum:89012"))
        assertNull(AdbModuleManager.parseServerSessionKey("abc-123:4567:-1"))
        assertNull(AdbModuleManager.parseServerSessionKey("abc-123:4567"))
    }

    @Test
    fun `auto-start skips modules persisted for the same server session and reruns on a new server`() =
        runBlocking {
            val root = folder.newFolder("persisted-modules")
            val dir = File(root, "eligible").apply { mkdirs() }
            File(dir, ModuleProp.FILE_NAME).writeText("id=eligible\nname=eligible\n")
            File(dir, ModuleProp.SERVICE_SCRIPT).writeText("#!/system/bin/sh\n")

            var storedSession: String? = null
            var storedIds = mutableSetOf<String>()
            var currentServer = "boot-1:100:50"
            val runs = mutableListOf<String>()

            suspend fun runScan(result: ModuleActionResult) {
                AdbModuleManager.autoStartServicesInRoot(
                    root = root,
                    currentSession = AdbModuleManager.currentSessionId(),
                    mode = ModuleAccessMode.FULL,
                    background = true,
                    isTrusted = { true },
                    starter = {
                        runs += it.id
                        result
                    },
                    log = { _, _ -> },
                    resolveServerSession = { currentServer },
                    completedInServerSession = { key -> if (key == storedSession) storedIds.toSet() else emptySet() },
                    recordCompletedInServerSession = { key, id ->
                        if (key != storedSession) {
                            storedSession = key
                            storedIds = mutableSetOf()
                        }
                        storedIds.add(id)
                    }
                )
            }

            // Failed attempt is not persisted, so a later scan retries.
            AdbModuleManager.onSessionEnded()
            runScan(ModuleActionResult(-1, "", "boom"))
            assertEquals(listOf("eligible"), runs)
            assertTrue(storedIds.isEmpty())

            // Successful attempt is persisted against boot-1:100:50.
            AdbModuleManager.onSessionEnded()
            runScan(ModuleActionResult(0, "Started.", ""))
            assertEquals(listOf("eligible", "eligible"), runs)
            assertEquals("boot-1:100:50", storedSession)
            assertEquals(setOf("eligible"), storedIds)

            // Simulated manager process recreation while the same server stays running:
            // in-memory state resets via onSessionEnded, yet persisted session prevents re-execution.
            AdbModuleManager.onSessionEnded()
            runScan(ModuleActionResult(0, "Started.", ""))
            assertEquals(listOf("eligible", "eligible"), runs)

            // Genuinely new server session starts the module once again.
            currentServer = "boot-1:200:90"
            AdbModuleManager.onSessionEnded()
            runScan(ModuleActionResult(0, "Started.", ""))
            assertEquals(listOf("eligible", "eligible", "eligible"), runs)
            assertEquals("boot-1:200:90", storedSession)
        }

    @Test
    fun `late completion from an ended session cannot overwrite current session records`() =
        runBlocking {
            val root = folder.newFolder("stale-completion-modules")
            val dir = File(root, "eligible").apply { mkdirs() }
            File(dir, ModuleProp.FILE_NAME).writeText("id=eligible\nname=eligible\n")
            File(dir, ModuleProp.SERVICE_SCRIPT).writeText("#!/system/bin/sh\n")

            var storedSession: String? = null
            var storedIds = mutableSetOf<String>()
            val k1Started = CountDownLatch(1)
            val allowK1Finish = CountDownLatch(1)
            val recordedCalls = CopyOnWriteArrayList<Pair<String, String>>()

            val record: (String, String) -> Unit = { key, id ->
                recordedCalls.add(key to id)
                if (key != storedSession) {
                    storedSession = key
                    storedIds = mutableSetOf()
                }
                storedIds.add(id)
            }
            val completed: (String) -> Set<String> = { key ->
                if (key == storedSession) storedIds.toSet() else emptySet()
            }

            // Start scan for K1 and pause inside starter before returning and recording completion.
            AdbModuleManager.onSessionEnded()
            val k1Session = AdbModuleManager.currentSessionId()
            val k1Error = AtomicReference<Throwable?>(null)
            val k1ReturnedSuccess = AtomicBoolean(false)
            val k1Thread = Thread {
                try {
                    runBlocking {
                        AdbModuleManager.autoStartServicesInRoot(
                            root = root,
                            currentSession = k1Session,
                            mode = ModuleAccessMode.FULL,
                            background = true,
                            isTrusted = { true },
                            starter = {
                                k1Started.countDown()
                                assertTrue(allowK1Finish.await(5, TimeUnit.SECONDS))
                                k1ReturnedSuccess.set(true)
                                ModuleActionResult(0, "Started.", "")
                            },
                            log = { _, _ -> },
                            resolveServerSession = { "boot-1:100:50" },
                            completedInServerSession = completed,
                            recordCompletedInServerSession = record
                        )
                    }
                } catch (t: Throwable) {
                    k1Error.set(t)
                }
            }
            k1Thread.start()
            assertTrue(k1Started.await(5, TimeUnit.SECONDS))

            // Shizuku restarts as K2 and records completion for K2.
            AdbModuleManager.onSessionEnded()
            val k2Session = AdbModuleManager.currentSessionId()
            AdbModuleManager.autoStartServicesInRoot(
                root = root,
                currentSession = k2Session,
                mode = ModuleAccessMode.FULL,
                background = true,
                isTrusted = { true },
                starter = { ModuleActionResult(0, "Started.", "") },
                log = { _, _ -> },
                resolveServerSession = { "boot-1:200:90" },
                completedInServerSession = completed,
                recordCompletedInServerSession = record
            )
            assertEquals("boot-1:200:90", storedSession)
            assertEquals(setOf("eligible"), storedIds)

            // Let K1 resume and reach completion recording; K2 records must survive.
            allowK1Finish.countDown()
            k1Thread.join(5000)
            assertFalse("K1 scan thread did not finish", k1Thread.isAlive)
            assertNull(k1Error.get())
            assertTrue("K1 starter did not return a successful result", k1ReturnedSuccess.get())

            assertEquals("boot-1:200:90", storedSession)
            assertEquals(setOf("eligible"), storedIds)
            assertEquals(listOf("boot-1:200:90" to "eligible"), recordedCalls.toList())
        }

    @Test
    fun `auto-start skips modules when the server session key is unavailable`() = runBlocking {
        val root = folder.newFolder("missing-server-session")
        val dir = File(root, "eligible").apply { mkdirs() }
        File(dir, ModuleProp.FILE_NAME).writeText("id=eligible\nname=eligible\n")
        File(dir, ModuleProp.SERVICE_SCRIPT).writeText("#!/system/bin/sh\n")

        AdbModuleManager.onSessionEnded()
        val started = mutableListOf<String>()
        val logs = mutableListOf<Pair<Boolean, String>>()
        AdbModuleManager.autoStartServicesInRoot(
            root = root,
            currentSession = AdbModuleManager.currentSessionId(),
            mode = ModuleAccessMode.FULL,
            background = true,
            isTrusted = { true },
            starter = {
                started += it.id
                ModuleActionResult(0, "Started.", "")
            },
            log = { warn, msg -> logs += warn to msg },
            resolveServerSession = { null }
        )

        assertTrue("auto-start must not run without a server session key", started.isEmpty())
        assertTrue(logs.any { it.first && it.second.contains("server session") })
    }

    @Test
    fun `recording a completion does not hold the session lock`() {
        AdbModuleManager.onSessionEnded()
        val session = AdbModuleManager.currentSessionId()
        val recordEntered = CountDownLatch(1)
        val releaseRecord = CountDownLatch(1)
        val recordError = AtomicReference<Throwable?>(null)
        val recorder = Thread {
            try {
                AdbModuleManager.recordAutoStartCompletion(session, "boot-1:100:50", "slow") { _, _ ->
                    recordEntered.countDown()
                    releaseRecord.await(5, TimeUnit.SECONDS)
                }
            } catch (t: Throwable) {
                recordError.set(t)
            }
        }
        recorder.start()
        try {
            assertTrue(recordEntered.await(5, TimeUnit.SECONDS))
            val rolloverFinished = CountDownLatch(1)
            val rollover = Thread {
                AdbModuleManager.onSessionEnded()
                rolloverFinished.countDown()
            }
            rollover.start()
            assertTrue(
                "session rollover waited for completion persistence",
                rolloverFinished.await(2, TimeUnit.SECONDS)
            )
            rollover.join(5000)
        } finally {
            releaseRecord.countDown()
        }
        recorder.join(5000)
        assertNull(recordError.get())
    }

    @Test
    fun `session rollover waits for an admitted launch and stale launches are rejected`() {
        val mod = module(id = "admitted-launch")
        val fakeProcess = fakeProcess()

        AdbModuleManager.onSessionEnded()
        val session = AdbModuleManager.currentSessionId()
        val launchEntered = CountDownLatch(1)
        val releaseLaunch = CountDownLatch(1)
        val attempt = AtomicReference<AdbModuleManager.ServiceStartAttempt>()
        val launchThread = Thread {
            attempt.set(
                AdbModuleManager.launchServiceIfNotRunning(mod, session) {
                    launchEntered.countDown()
                    releaseLaunch.await(5, TimeUnit.SECONDS)
                    fakeProcess
                }
            )
        }
        launchThread.start()
        try {
            assertTrue(launchEntered.await(5, TimeUnit.SECONDS))
            val rolloverFinished = CountDownLatch(1)
            val rollover = Thread {
                AdbModuleManager.onSessionEnded()
                rolloverFinished.countDown()
            }
            rollover.start()
            try {
                assertFalse(
                    "session rollover completed while a launch from the old session was admitted",
                    rolloverFinished.await(300, TimeUnit.MILLISECONDS)
                )
            } finally {
                releaseLaunch.countDown()
            }
            assertTrue(rolloverFinished.await(5, TimeUnit.SECONDS))
            launchThread.join(5000)
            rollover.join(5000)
            assertTrue(attempt.get() is AdbModuleManager.ServiceStartAttempt.Started)
        } finally {
            releaseLaunch.countDown()
            launchThread.join(5000)
            AdbModuleManager.stopService(mod)
        }

        val staleAttempt = AdbModuleManager.launchServiceIfNotRunning(mod, session) {
            throw AssertionError("stale session must not launch")
        }
        assertEquals(AdbModuleManager.ServiceStartAttempt.SessionEnded, staleAttempt)
    }

    @Test
    fun `completion records stay per server session and late writes do not replace the new session`() {
        val prefs = fakePreferences()
        ModuleSettings.recordAutoStartedModule(prefs, "boot-1:100:50", "mod-a")
        assertEquals(setOf("mod-a"), ModuleSettings.autoStartedModuleIds(prefs, "boot-1:100:50"))
        assertEquals(emptySet<String>(), ModuleSettings.autoStartedModuleIds(prefs, "boot-1:200:90"))

        // K2 records its own module; a late K1 write must not replace K2's record.
        ModuleSettings.recordAutoStartedModule(prefs, "boot-1:200:90", "mod-b")
        ModuleSettings.recordAutoStartedModule(prefs, "boot-1:100:50", "mod-c")
        assertEquals(setOf("mod-b"), ModuleSettings.autoStartedModuleIds(prefs, "boot-1:200:90"))
        assertEquals(
            setOf("mod-a", "mod-c"),
            ModuleSettings.autoStartedModuleIds(prefs, "boot-1:100:50")
        )
    }

    @Test
    fun `completion records keep the newest server sessions and drop the oldest`() {
        val prefs = fakePreferences()
        val sessions = (0..9).map { "boot-1:${100 + it}:50" }
        sessions.forEachIndexed { index, key ->
            ModuleSettings.recordAutoStartedModule(prefs, key, "mod-$index")
        }

        assertEquals(emptySet<String>(), ModuleSettings.autoStartedModuleIds(prefs, sessions.first()))
        sessions.drop(2).forEachIndexed { index, key ->
            assertEquals(
                setOf("mod-${index + 2}"),
                ModuleSettings.autoStartedModuleIds(prefs, key)
            )
        }
    }

    @Test
    fun `legacy single-session completion records migrate on the next write`() {
        val prefs = fakePreferences()
        prefs.edit()
            .putString("module_auto_start_session", "boot-1:100:50")
            .putStringSet("module_auto_start_ids", setOf("old"))
            .commit()

        assertEquals(setOf("old"), ModuleSettings.autoStartedModuleIds(prefs, "boot-1:100:50"))
        assertEquals(emptySet<String>(), ModuleSettings.autoStartedModuleIds(prefs, "boot-1:200:90"))

        ModuleSettings.recordAutoStartedModule(prefs, "boot-1:100:50", "new")
        assertEquals(
            setOf("old", "new"),
            ModuleSettings.autoStartedModuleIds(prefs, "boot-1:100:50")
        )
        assertFalse(prefs.contains("module_auto_start_session"))
        assertFalse(prefs.contains("module_auto_start_ids"))
    }

    @Test
    fun `auto-start reservations stay owned by their originating session`() {
        AdbModuleManager.onSessionEnded()
        val oldSession = AdbModuleManager.currentSessionId()
        assertEquals(true, AdbModuleManager.tryReserveAutoStart(oldSession, "mod-a"))
        assertEquals(false, AdbModuleManager.tryReserveAutoStart(oldSession, "mod-a"))

        // Session rolls over to a new session.
        AdbModuleManager.onSessionEnded()
        val newSession = AdbModuleManager.currentSessionId()

        // Stale session cannot reserve into the new session's set.
        assertNull(AdbModuleManager.tryReserveAutoStart(oldSession, "mod-b"))
        assertEquals(true, AdbModuleManager.tryReserveAutoStart(newSession, "mod-b"))

        // New session owns mod-a; old session failure cleanup must not clear it.
        assertEquals(true, AdbModuleManager.tryReserveAutoStart(newSession, "mod-a"))
        AdbModuleManager.releaseAutoStart(oldSession, "mod-a")
        assertEquals(false, AdbModuleManager.tryReserveAutoStart(newSession, "mod-a"))

        // New session cleanup does release its own reservation.
        AdbModuleManager.releaseAutoStart(newSession, "mod-a")
        assertEquals(true, AdbModuleManager.tryReserveAutoStart(newSession, "mod-a"))
    }

    @Test
    fun `launchServiceIfNotRunning serializes concurrent starts for the same module`() {
        val mod = module(id = "serial-mod")
        val launchCount = AtomicInteger(0)
        val enteredLaunch = CountDownLatch(1)
        val startedGate = CountDownLatch(1)
        val fakeProcess = fakeProcess()

        val results = CopyOnWriteArrayList<AdbModuleManager.ServiceStartAttempt>()
        val threads = (1..2).map {
            Thread {
                val attempt = AdbModuleManager.launchServiceIfNotRunning(mod) {
                    launchCount.incrementAndGet()
                    enteredLaunch.countDown()
                    startedGate.await(2, TimeUnit.SECONDS)
                    fakeProcess
                }
                results.add(attempt)
            }
        }
        threads.forEach { it.start() }
        assertTrue(enteredLaunch.await(2, TimeUnit.SECONDS))
        startedGate.countDown()
        threads.forEach { it.join(5000) }

        try {
            assertEquals(1, launchCount.get())
            assertEquals(1, results.count { it is AdbModuleManager.ServiceStartAttempt.Started })
            assertEquals(1, results.count { it is AdbModuleManager.ServiceStartAttempt.AlreadyRunning })
        } finally {
            AdbModuleManager.stopService(mod)
        }
    }

    @Test
    fun `the info object says who the module is and what it is allowed`() {
        val info = ModuleWebUi.moduleInfoJson(module(), ModuleAccessMode.FULL, trusted = true)

        assertEquals("my-module", field(info, "id"))
        assertEquals("My Module", field(info, "name"))
        assertEquals("true", field(info, "enabled"))
        assertEquals("full", field(info, "accessMode"))
        assertEquals("true", field(info, "trusted"))
        assertEquals("true", field(info, "shellBridge"))

        // Everything a page needs to find its own files, as the format documents it.
        assertEquals(module().name, field(info, "name"))
        assertTrue(field(info, "moduleDir")!!.endsWith("my-module"))
    }

    @Test
    fun `the permissions object says what the format's pages ask about`() {
        val declared = ModuleWebUi.moduleInfoJson(
            module = module(),
            mode = ModuleAccessMode.FULL,
            trusted = false,
            backgroundAllowed = true
        )

        assertEquals("true", field(declared, "ok"))
        assertEquals("true", nested(declared, "permissions", "action"))
        assertEquals("true", nested(declared, "permissions", "service"))
        assertEquals("true", nested(declared, "permissions", "webBridge"))
        assertEquals("true", nested(declared, "permissions", "declaresShellBridge"))

        // Answers a page can act on rather than wait on: this bridge has no network and no file
        // loader, so a page told otherwise would wait for a download that never comes.
        assertEquals("false", nested(declared, "permissions", "webNetwork"))
        assertEquals("false", nested(declared, "permissions", "webDownload"))

        // A module that never asked for the bridge, trusted: the answer their pages decide on.
        val trusted = ModuleWebUi.moduleInfoJson(
            module = module(bridge = false),
            mode = ModuleAccessMode.FULL,
            trusted = true
        )
        assertEquals("true", nested(trusted, "permissions", "webBridge"))
        assertEquals("false", nested(trusted, "permissions", "declaresShellBridge"))
    }

    @Test
    fun `an exec result is ok only when it exited zero in time`() {
        val ok = ModuleWebUi.execResultJson(ModuleActionResult(0, "hello", ""), timedOut = false)
        assertEquals("true", field(ok, "ok"))
        assertEquals("0", field(ok, "exitCode"))
        assertEquals("hello", field(ok, "stdout"))
        assertEquals("false", field(ok, "timedOut"))

        val failed = ModuleWebUi.execResultJson(ModuleActionResult(1, "", "no"), timedOut = false)
        assertEquals("false", field(failed, "ok"))

        // Out of time is not success, whatever it exited with, and it says so separately.
        val timedOut = ModuleWebUi.execResultJson(
            ModuleActionResult(ModuleRunLimits.TIMEOUT_EXIT_CODE, "", ""),
            timedOut = true
        )
        assertEquals("false", field(timedOut, "ok"))
        assertEquals("true", field(timedOut, "timedOut"))
    }

    @Test
    fun `a refused command says why instead of pretending to have run`() {
        val refused = ModuleWebUi.refusedJson("This module has no shell bridge.")

        assertEquals("false", field(refused, "ok"))
        assertEquals("-1", field(refused, "exitCode"))
        assertEquals("This module has no shell bridge.", field(refused, "stderr"))
    }

    @Test
    fun `the result is JSON a page can parse, not a string it has to`() {
        val element = Json.parseToJsonElement(
            ModuleWebUi.execResultJson(ModuleActionResult(0, "out", "err"), timedOut = false)
        ) as JsonObject

        assertTrue((element["ok"] as JsonPrimitive).boolean)
        assertEquals(0, (element["exitCode"] as JsonPrimitive).int)
        assertTrue((element["timedOut"] as JsonPrimitive).content.toBoolean().not())
    }

    @Test
    fun `options this bridge cannot honour are refused by name`() {
        assertNull(unsupportedOption(null))
        assertNull(unsupportedOption(""))
        assertNull(unsupportedOption("{}"))
        // The timeout is not one of them: it is the option this bridge does honour.
        assertNull(unsupportedOption("""{"timeoutSeconds":30}"""))

        assertEquals("stdin", unsupportedOption("""{"stdin":"hello\n"}"""))
        assertEquals("cwd", unsupportedOption("""{"cwd":"webui"}"""))
        assertEquals("env", unsupportedOption("""{"env":{"FOO":"bar"}}"""))
    }

    @Test
    fun `a timeout is the script's when none was asked for`() {
        assertEquals(
            ModuleRunLimits.SCRIPT_TIMEOUT_SECONDS,
            timeoutOf(ModuleWebUi.optionsFrom(null))
        )
        assertEquals(
            ModuleRunLimits.SCRIPT_TIMEOUT_SECONDS,
            timeoutOf(ModuleWebUi.optionsFrom(""))
        )
        assertEquals(
            ModuleRunLimits.SCRIPT_TIMEOUT_SECONDS,
            timeoutOf(ModuleWebUi.optionsFrom("{}"))
        )
        // A page that sent options without a timeout is asking for nothing in particular, and so
        // is one that sent a null where a number goes.
        assertEquals(
            ModuleRunLimits.SCRIPT_TIMEOUT_SECONDS,
            timeoutOf(ModuleWebUi.optionsFrom("""{"timeoutSeconds":null}"""))
        )
    }

    @Test
    fun `a timeoutSeconds is clamped to the range the format documents`() {
        assertEquals(30, timeoutOf(ModuleWebUi.optionsFrom("""{"timeoutSeconds":30}""")))
        assertEquals(1, timeoutOf(ModuleWebUi.optionsFrom("""{"timeoutSeconds":0}""")))
        assertEquals(1, timeoutOf(ModuleWebUi.optionsFrom("""{"timeoutSeconds":-5}""")))

        assertEquals(600, timeoutOf(ModuleWebUi.optionsFrom("""{"timeoutSeconds":600}""")))
        assertEquals(600, timeoutOf(ModuleWebUi.optionsFrom("""{"timeoutSeconds":100000}""")))
    }

    @Test
    fun `a timeout that is not a whole number is refused, not rounded`() {
        val fraction = ModuleWebUi.optionsFrom("""{"timeoutSeconds":12.5}""")
        assertTrue(fraction is ModuleWebUi.Options.Refused)
        assertTrue(
            (fraction as ModuleWebUi.Options.Refused).reason.contains("timeoutSeconds")
        )

        assertTrue(
            ModuleWebUi.optionsFrom("""{"timeoutSeconds":"300"}""") is ModuleWebUi.Options.Refused
        )
        assertTrue(ModuleWebUi.optionsFrom("{not json") is ModuleWebUi.Options.Refused)
    }

    @Test
    fun `an option this bridge will not honour is refused by name, timeout or not`() {
        val refused = ModuleWebUi.optionsFrom("""{"timeoutSeconds":30,"stdin":"hello"}""")

        assertTrue(refused is ModuleWebUi.Options.Refused)
        assertEquals(
            "This bridge does not support the stdin option.",
            (refused as ModuleWebUi.Options.Refused).reason
        )
    }

    /** The timeout a parsed options object means, failing loudly when it was refused. */
    private fun timeoutOf(options: ModuleWebUi.Options): Int {
        assertTrue("expected options to be honoured, not refused", options is ModuleWebUi.Options.Supported)

        return (options as ModuleWebUi.Options.Supported).timeoutSeconds
    }
}
