package com.safesphere.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class UiTest {
    @get:org.junit.Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun waitFor(label:String) {
        ui.waitUntil(15000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun click(text:String) { waitFor(text); ui.onNodeWithText(text).performScrollTo().performClick() }

    @Test fun registerSosAndResolve() {
        val app=ui.activity.application as Sphere
        check(app.store.owner==null && !app.firebase && !BuildConfig.DIRECT_SMS && BuildConfig.API_URL=="http://10.0.2.2:8080/")
        click("Create a new account")
        val fields=ui.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Simulator")
        fields[1].performTextInput(UUID.randomUUID().toString()+"@example.org")
        fields[2].performTextInput(UUID.randomUUID().toString())
        click("Create account")
        waitFor("I've saved it")
        ui.onNodeWithText("I've saved it").performClick()
        waitFor("SOS")
        ui.onNodeWithText("SOS").performClick()
        waitFor("Submitted")
        click("I'm safe · stop escalation")
        ui.onNodeWithText("I'm safe").performClick()
        waitFor("Resolved")
        ui.onNodeWithText("Timer").performClick()
        waitFor("Safety timer")
        ui.onNodeWithText("Settings").performClick()
        click("Your profile")
        click("Sign out")
        ui.onAllNodesWithText("Sign out").onLast().performClick()
        waitFor("Welcome back")
    }
}
