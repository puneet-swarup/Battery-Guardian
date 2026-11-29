package com.puneet.batteryguardian.service

import com.puneet.batteryguardian.data.Settings
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * The sleep rule is the same on every implementation, so it is guarded here as
 * well as on Windows: cut the plug on the way out, remember nothing, evaluate the
 * live state on the way back.
 *
 * The Windows counterpart is SmartPlugSleepPolicyTests, which asserts that the
 * policy no longer exposes Remember or StateToRestore.
 */
class SleepContractTest {

    @Test
    fun settingsCarryNoRememberedPlugState() {
        val suspicious = Settings::class.java.declaredFields
            .map { it.name }
            .filter { it.contains("BeforeShutdown", ignoreCase = true) || it.contains("BeforeSleep", ignoreCase = true) }

        assertTrue(
            "the settings still carry a remembered plug state: $suspicious. " +
                "A state recorded before shutdown cannot know what the battery did while the phone was off.",
            suspicious.isEmpty(),
        )
    }

    @Test
    fun theShutdownReceiverIsStillRegisteredForShutdown() {
        val manifest = File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")

        assertTrue("AndroidManifest.xml not found", manifest.exists())

        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        val root = factory.newDocumentBuilder().parse(manifest).documentElement

        val receivers = root.getElementsByTagName("receiver")
        val shutdown = (0 until receivers.length)
            .map { receivers.item(it) as Element }
            .firstOrNull { it.getAttribute("android:name").endsWith("ShutdownReceiver") }

        assertTrue("ShutdownReceiver is no longer declared - the plug would not be cut on shutdown", shutdown != null)

        val actions = shutdown!!.getElementsByTagName("action")
        val handled = (0 until actions.length)
            .map { (actions.item(it) as Element).getAttribute("android:name") }

        assertTrue(
            "ShutdownReceiver no longer listens for ACTION_SHUTDOWN, so it can never run",
            handled.contains("android.intent.action.ACTION_SHUTDOWN"),
        )
    }
}
