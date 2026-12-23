package com.safesphere.app

import android.Manifest
import android.content.Intent
import android.location.LocationManager
import androidx.core.net.toUri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.*
import androidx.navigation.fragment.findNavController
import kotlinx.coroutines.*

class DevicePage : Fragment(R.layout.device_page) {
    private val vm by activityViewModels<Dashboard>()
    private val request=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        vm.sharing(results.values.any { it })
        if(results.values.none { it }) vm.message="Location denied. SOS is still available."
    }
    private val nearby=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.task("Relay enabled") { vm.app.relay.enable() }
    }
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val gps=findNavController().currentDestination?.id==R.id.location
        val app=vm.app
        val status=view.findViewById<TextView>(R.id.readings)
        val change=view.findViewById<TextView>(R.id.change)
        val relay=view.findViewById<TextView>(R.id.relay)
        if(gps) relay.visibility=View.GONE
        relay.setOnClickListener {
            if(vm.store.state.value.relay==null) nearby.launch(app.relay.permissions)
            else vm.task("Relay disabled") { app.relay.disable() }
        }
        val result=view.findViewById<TextView>(R.id.result)
        view.findViewById<TextView>(R.id.title).text=if(gps) "Location sharing" else "Connection checks"
        view.findViewById<View>(R.id.back).setOnClickListener { findNavController().popBackStack() }
        view.findViewById<View>(R.id.permissions).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, ("package:"+app.packageName).toUri()))
        }
        change.setOnClickListener {
            if(gps) {
                if(vm.store.state.value.shareLocation) vm.sharing(false)
                else request.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION))
            } else vm.task("Signed in · API reachable") { vm.api.me().runCall() }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if(gps && vm.store.state.value.shareLocation) vm.gps()
                while(isActive) {
                    val s=vm.store.state.value
                    val service=app.getSystemService(LocationManager::class.java)
                    val enabled=service.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    val access=when {
                        app.granted(Manifest.permission.ACCESS_FINE_LOCATION) -> "Precise"
                        app.granted(Manifest.permission.ACCESS_COARSE_LOCATION) -> "Approximate"
                        else -> "Denied"
                    }
                    status.text=buildString {
                        appendLine("GPS · "+if(enabled) "Enabled" else "Disabled")
                        appendLine("Location permission · "+access)
                        if(gps) {
                            appendLine("Sharing · "+if(s.shareLocation) "On" else "Off")
                            if(s.shareLocation) appendLine(vm.point?.let { it.label()+"\n"+stamp(it.capturedAt) } ?: "No current fix")
                            append("\nWhen enabled, SOS can include your position. Updates continue while the app is open and the emergency is active. Stopping prevents new updates. Previously shared locations remain available.")
                        } else {
                            appendLine("Network · "+if(app.online()) "Connected" else "Offline")
                            appendLine("Push · "+if(app.firebase && s.push) "Registered" else "Off")
                            appendLine("SMS · "+(SmsAlertSender.blocked(app,s.autoSms) ?: "Available"))
                            appendLine("Bluetooth · "+app.relay.status())
                            appendLine("With relay on, keep the app open. Nearby phones may carry encrypted alerts for up to 15 minutes. This phone can forward alerts using your data.")
                            append("Awaiting server · "+s.events.count { it.detail==null && it.active })
                        }
                    }
                    change.text=if(!gps) "Check server" else if(s.shareLocation) "Stop sharing" else "Allow location sharing"
                    relay.text=if(s.relay==null) "Enable Bluetooth relay" else "Disable Bluetooth relay"
                    relay.isEnabled=!vm.busy
                    change.isEnabled=!vm.busy
                    if(vm.message.isNotEmpty()) { result.text=vm.message; vm.message="" }
                    delay(750)
                }
            }
        }
    }
}
