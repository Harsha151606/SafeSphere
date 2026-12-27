package com.safesphere.app

import android.Manifest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import org.junit.*
import org.junit.runner.RunWith

private fun isolatedApplication(): Sphere {
    Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("qaDevice") == "true")
    val app = ApplicationProvider.getApplicationContext<Sphere>()
    check(BuildConfig.APPLICATION_ID == "com.safesphere.app.qa")
    check(BuildConfig.API_URL == "http://127.0.0.1:8080/" && !BuildConfig.DIRECT_SMS && !app.firebase)
    check(app.store.owner == null) { "Use the empty isolated QA application" }
    check(!app.granted(Manifest.permission.SEND_SMS))
    check(!app.granted(Manifest.permission.ACCESS_FINE_LOCATION) && !app.granted(Manifest.permission.ACCESS_COARSE_LOCATION))
    check(app.store.state.value.people.isEmpty())
    check(!app.store.state.value.autoSms && !app.store.state.value.shareLocation)
    return app
}

/** Exercise the installed app and API separately from Android window focus. */
@RunWith(AndroidJUnit4::class)
class DedicatedQueueTest {
    @Test fun isolatedQueueAndTimer() = runBlocking {
        val app = isolatedApplication()
        val id = UUID.randomUUID().toString()
        app.serial.withLock {
            val tokens = app.api.register(mapOf("name" to "Phone queue QA",
                "email" to "qa-$id@example.invalid", "password" to UUID.randomUUID().toString())).runCall()
            app.store.login(tokens)
            try {
                check(app.api.contacts().runCall().isEmpty())
                app.arm(2, 60)
                check(app.api.timers().runCall().single().graceSeconds == 60)
                app.cancel("SAFE")
                check(app.api.timers().runCall().isEmpty() && app.store.state.value.timer == null)
                app.newEvent(id)
                check(Vault(app).event(id)?.state == "PENDING")
                app.route(id)
                app.route(id)
                val event = checkNotNull(app.store.event(id))
                check(event.state == "SUBMITTED" && event.targets.isEmpty() && event.texts.isEmpty())
                check(app.api.history().runCall().single().id == id)
                app.resolve(id)
                check(app.api.alert(id).runCall().alert.state == "RESOLVED")
            } finally {
                try { app.api.logout().runCall() } finally { app.store.login(null) }
            }
            check(app.store.owner == null)
        }
    }
}

/** Explicit opt-in, separate QA package, loopback API and no carrier/provider use. */
@RunWith(AndroidJUnit4::class)
class DedicatedPhoneTest {
    @get:org.junit.Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun waitFor(matcher: SemanticsMatcher) {
        // An OEM installer can keep the activity paused while the first Compose
        // root attaches. Treat only the missing-root startup condition as pending.
        ui.waitUntil(60_000) {
            try {
                ui.onAllNodes(matcher).fetchSemanticsNodes().size == 1
            } catch (error: IllegalStateException) {
                if (error.message?.startsWith("No compose hierarchies found", ignoreCase = true) != true) throw error
                false
            }
        }
    }

    private fun waitFor(label: String) = waitFor(hasText(label))

    private fun click(label: String, scroll: Boolean = true, dialog: Boolean = false) {
        // A screen and the dialog above it can both contain "Sign out".
        val target = hasText(label) and hasClickAction() and isEnabled()
        val matcher = if (dialog) target and hasAnyAncestor(isDialog()) else target
        waitFor(matcher)
        val node = ui.onNode(matcher)
        if (scroll && !dialog) node.performScrollTo()
        ui.waitUntil(20_000) { node.isDisplayed() }
        node.assertIsEnabled().assertIsDisplayed().performClick()
    }

    @Test fun isolatedRegistrationSosResolutionAndLogout() {
        val app = isolatedApplication()

        click("Create a new account")
        waitFor("Create your account")
        val fields = ui.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Dedicated phone QA")
        fields[1].performTextInput("qa-${UUID.randomUUID()}@example.invalid")
        fields[2].performTextInput(UUID.randomUUID().toString())
        click("Create account")
        click("I've saved it", dialog = true)
        click("SOS")
        waitFor("Submitted")
        ui.runOnIdle {
            val event = app.store.state.value.events.single()
            check(event.detail != null && event.targets.isEmpty() && event.texts.isEmpty())
        }
        click("I'm safe · stop escalation")
        waitFor("Mark yourself safe?")
        click("I'm safe", dialog = true)
        waitFor("Resolved")
        val event = app.store.state.value.events.single()
        check(event.state == "RESOLVED" && event.targets.isEmpty() && event.texts.isEmpty())
        check(app.api.alert(event.id).runCall().alert.state == "RESOLVED")
        click("Timer", scroll = false)
        waitFor("Safety timer")
        click("Settings", scroll = false)
        click("Connection checks")
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.change))
            .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()))
        androidx.test.espresso.Espresso.pressBack()
        click("Your profile")
        click("Sign out")
        waitFor("Sign out?")
        click("Sign out", dialog = true)
        waitFor("Welcome back")
        ui.runOnIdle { check(app.store.owner == null) }
    }
}
