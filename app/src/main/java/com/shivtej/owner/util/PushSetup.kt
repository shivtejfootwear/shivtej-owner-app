package com.shivtej.owner.util

import com.google.firebase.messaging.FirebaseMessaging
import com.shivtej.owner.App
import com.shivtej.owner.net.Api
import org.json.JSONObject

/** Registers this phone with the server, so the server can push staff bill and online order alerts to it. */
object PushSetup {
    fun register(app: App) {
        if (app.prefs.ownerCode.isBlank()) return
        runCatching {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                Thread { runCatching { saveToken(app.prefs.ownerCode, token) } }.start()
            }
        }
    }

    /** Saves the phone's push token on the server (owner code checked there). Runs off the main thread. */
    fun saveToken(code: String, token: String) {
        Api.rpc("owner_save_push_token", JSONObject().put("p_code", code).put("p_token", token))
    }
}
