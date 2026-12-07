package dev.cardsigner

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.cardsigner.link.Conversation
import dev.cardsigner.link.Ended
import dev.cardsigner.link.FromComputer
import dev.cardsigner.link.LinkError
import kotlin.concurrent.thread

/**
 * For now a test screen for the Bluetooth link: debug builds take the code's text from adb
 * (`--es qr CARDSIGN1:…`) and sign with the test key. The real screens (mocks S1–S12) replace it.
 */
class MainActivity : ComponentActivity() {
    private var status by mutableStateOf("Waiting for a code.")
    private var request by mutableStateOf<FromComputer.Request?>(null)
    private var conversation: Conversation? = null

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { start(intent) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("Card Signer", style = MaterialTheme.typography.headlineSmall)
                    Text(status)
                    request?.let { r ->
                        Text("${r.origin} asks for ${r.signatures} signature(s) on \"${r.title}\" (${r.pages} pages).")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = { request = null; conversation?.decline() }) { Text("Decline") }
                            Button(onClick = { request = null; signWithTestKey(r) }) { Text("Sign with the test key") }
                        }
                    }
                }
            }
        }
        start(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        start(intent)
    }

    private fun start(intent: Intent?) {
        val qr = intent?.getStringExtra("qr")?.takeIf { BuildConfig.DEBUG } ?: return
        val needed = arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
        if (needed.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            permissions.launch(needed)
            return
        }
        intent.removeExtra("qr")
        conversation?.cancel()
        val c = try {
            Conversation(this, qr, "Card Signer ${BuildConfig.VERSION_NAME}", events)
        } catch (e: LinkError) {
            status = "Not a Card Signer code."
            return
        }
        conversation = c
        status = "Waiting for ${c.computerName}…"
        c.start()
    }

    private val events = object : Conversation.Events {
        override fun onConnected(computer: String) = runOnUiThread { status = "Connected to $computer." }
        override fun onRequest(request: FromComputer.Request) = runOnUiThread { this@MainActivity.request = request }
        override fun onEnded(how: Ended) = runOnUiThread {
            request = null
            status = when (how) {
                is Ended.Done -> "Done: ${how.signed} signature(s) sent."
                Ended.Declined -> "Declined."
                is Ended.Stopped -> "The computer stopped (${how.code})."
                is Ended.Failed -> "Stopped here (${how.code})."
                is Ended.Lost -> "Connection lost (${how.reason}) after ${how.signed} signature(s)."
            }
        }
    }

    private fun signWithTestKey(r: FromComputer.Request) {
        val c = conversation ?: return
        if (!TestSigner.available(this)) { c.fail("no_signing_key"); return }
        status = "Signing…"
        thread(name = "sign") {
            try {
                val signer = TestSigner(this)
                c.sendCertificate(signer.certificate)
                for (i in 0 until r.signatures) c.sendSignature(i, signer.sign(c.nextHash(i)))
                c.finish()
            } catch (e: LinkError) {
                c.fail(e.code)
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) conversation?.cancel()
        super.onDestroy()
    }
}
