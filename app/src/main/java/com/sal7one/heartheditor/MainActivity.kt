package com.sal7one.heartheditor

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private lateinit var model: EditorViewModel
    private lateinit var craft: CraftViewModel
    private var deliveryToken = UUID.randomUUID().toString()
    private val aiModelsRequest = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        deliveryToken = savedInstanceState?.getString("externalDeliveryToken") ?: deliveryToken
        model = ViewModelProvider(this)[EditorViewModel::class.java]
        craft = ViewModelProvider(this)[CraftViewModel::class.java]
        val intake = ViewModelProvider(this)[IntakeHostViewModel::class.java]
        deliver(intent)
        setContent {
            EditorApp(model, craft, intake.coordinator(applicationContext, model), aiModelsRequest) { token ->
                aiModelsRequest.compareAndSet(token, null)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deliveryToken = UUID.randomUUID().toString()
        deliver(intent)
    }

    override fun onStart() {
        super.onStart()
        craft.onHostStarted()
    }

    override fun onStop() {
        if (this::craft.isInitialized) craft.onHostStopped(isChangingConfigurations)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("externalDeliveryToken", deliveryToken)
        super.onSaveInstanceState(outState)
    }

    private fun deliver(intent: Intent) {
        when (intent.action) {
            AiModelDownloadService.OPEN_AI_SETTINGS -> {
                aiModelsRequest.value = deliveryToken
                // A configuration change should restore the route instead of replaying its intent.
                intent.action = Intent.ACTION_MAIN
            }
            Intent.ACTION_VIEW -> {
                if (intent.data?.scheme.equals("hearth", ignoreCase = true))
                    intent.dataString?.let { model.receiveExternal(it, deliveryToken) }
                else deliverMedia(intent)
            }
            Intent.ACTION_SEND -> {
                if (
                    intent.type?.substringBefore(';')?.equals("text/plain", ignoreCase = true) ==
                        true && !intent.hasExtra(Intent.EXTRA_STREAM)
                ) {
                    val link = intent.getStringExtra(Intent.EXTRA_TEXT)
                    if (link == null)
                        model.rejectExternalDelivery(deliveryToken, "The shared link is missing")
                    else model.receiveExternal(link, deliveryToken, shared = true)
                } else deliverMedia(intent)
            }
            Intent.ACTION_SEND_MULTIPLE ->
                model.rejectExternalDelivery(deliveryToken, "Share one file at a time")
        }
    }

    private fun deliverMedia(intent: Intent) {
        when (val result = parseIncomingMediaIntent(intent, contentResolver::getType)) {
            is IncomingMediaIntent.Accepted ->
                craft.receive(result.uri, deliveryToken)
            is IncomingMediaIntent.EditableProject ->
                model.receiveSharedBundle(result.uri, deliveryToken)
            is IncomingMediaIntent.Rejected ->
                model.rejectExternalDelivery(deliveryToken, result.reason)
        }
    }
}
