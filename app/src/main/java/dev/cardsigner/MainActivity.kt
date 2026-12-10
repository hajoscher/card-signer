package dev.cardsigner

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.cardsigner.i18n.L
import dev.cardsigner.ui.screens.Actions
import dev.cardsigner.ui.screens.LicenceScreen
import dev.cardsigner.ui.screens.LicencesScreen
import dev.cardsigner.ui.screens.BluetoothDeniedScreen
import dev.cardsigner.ui.screens.BluetoothOffScreen
import dev.cardsigner.ui.screens.CanScreen
import dev.cardsigner.ui.screens.ChangeCanScreen
import dev.cardsigner.ui.screens.ChangeChooseScreen
import dev.cardsigner.ui.screens.ChangeDoneScreen
import dev.cardsigner.ui.screens.ChangeEntryScreen
import dev.cardsigner.ui.screens.ChangeProblemScreen
import dev.cardsigner.ui.screens.ChangeTapScreen
import dev.cardsigner.ui.screens.ConnectingScreen
import dev.cardsigner.ui.screens.DoneScreen
import dev.cardsigner.ui.screens.HomeScreen
import dev.cardsigner.ui.screens.DocumentScreen
import dev.cardsigner.ui.screens.NotFoundScreen
import dev.cardsigner.ui.screens.OpeningScreen
import dev.cardsigner.ui.screens.PdfActions
import dev.cardsigner.ui.screens.RefusedScreen
import dev.cardsigner.ui.screens.SignedScreen
import dev.cardsigner.ui.screens.PinScreen
import dev.cardsigner.ui.screens.PinSettingScreen
import dev.cardsigner.ui.screens.ProblemScreen
import dev.cardsigner.ui.screens.RequestScreen
import dev.cardsigner.ui.screens.ScanScreen
import dev.cardsigner.ui.screens.SettingsScreen
import dev.cardsigner.ui.screens.TapScreen
import dev.cardsigner.ui.theme.AppTheme

class MainActivity : ComponentActivity() {
    private val flow get() = Holder.flow(applicationContext)
    /** Bumped when settings or Recent change, so the screens read them again. */
    private var changes by mutableIntStateOf(0)
    private var pinOnce by mutableStateOf(false)

    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) bluetoothReady() else flow.bluetoothDenied()
    }
    private val enableBluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { bluetoothReady() }
    /** F1: the phone's own picker; Android hands over just this file, no storage permission. */
    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(flow::openPdf) }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Dark icons on the light screens (the scanner's dark backdrop still reads).
        val bars = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        super.onCreate(savedInstanceState)
        L.init(this)
        pinOnce = flow.settings.pinOnce
        val a = Actions(
            scan = flow::scan,
            pickPdf = { pickPdf.launch(arrayOf("application/pdf")) },
            settings = flow::openSettings,
            pinSetting = flow::openPinSetting,
            licences = flow::openLicences,
            licence = flow::openLicence,
            back = flow::back,
            close = flow::close,
            accept = flow::accept,
            decline = flow::decline,
            can = flow::canEntered,
            pin = flow::pinEntered,
            tapAgain = flow::tapAgain,
            retryConnect = ::bluetoothReady,
            turnOnBluetooth = { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
            appSettings = { startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) },
            setPinOnce = { flow.settings.pinOnce = it; pinOnce = it },
            clearRecent = { flow.settings.clearRecent(); changes++ },
            pinChange = flow::openPinChange,
            changeChosen = flow::changeChosen,
            changeEntered = flow::changeEntered,
            changeAgain = flow::changeAgain,
        )
        val p = PdfActions(
            showPage = flow::showPage,
            move = flow::movePlace,
            placeAt = flow::placeAt,
            removePlace = flow::removePlace,
            sign = flow::signPdf,
            open = ::openSigned,
            share = ::shareSigned,
        )
        if (savedInstanceState == null && flow.document == null) dev.cardsigner.pdf.PdfPages.clearLeftovers(cacheDir)
        setContent {
            AppTheme {
                BackHandler(enabled = flow.stage != Stage.Home) { flow.back() }
                when (val s = flow.stage) {
                    Stage.Home -> { changes; HomeScreen(flow.settings.recent(), a) }
                    is Stage.Scan -> ScanScreen(
                        onResult = { if (flow.scanned(it)) bluetoothReady() },
                        onClose = flow::back,
                        error = if (s.refused) L.s(R.string.scan_not_ours) else null,
                    )
                    is Stage.Connecting -> ConnectingScreen(s, a)
                    Stage.BluetoothOff -> BluetoothOffScreen(a)
                    Stage.BluetoothDenied -> BluetoothDeniedScreen(a)
                    is Stage.NotFound -> NotFoundScreen(a)
                    is Stage.Request -> RequestScreen(s, a)
                    is Stage.Can -> CanScreen(s, a)
                    is Stage.Pin -> PinScreen(s, a)
                    is Stage.Tap -> {
                        if (s.demo) LaunchedEffect(s) { flow.demoStart() } else NfcReaderMode()
                        TapScreen(s, a)
                    }
                    is Stage.Done -> DoneScreen(s, a)
                    is Stage.Problem -> ProblemScreen(s, a)
                    Stage.Licences -> LicencesScreen(a)
                    is Stage.Licence -> LicenceScreen(s.id, a)
                    Stage.Settings -> { changes; SettingsScreen(flow.settings, flow.settings.recent().size, a) }
                    Stage.PinSetting -> PinSettingScreen(pinOnce, a)
                    is Stage.ChangeChoose -> ChangeChooseScreen(s, a)
                    is Stage.ChangeCan -> ChangeCanScreen(s, a)
                    is Stage.ChangeEntry -> ChangeEntryScreen(s, a)
                    is Stage.ChangeTap -> { NfcReaderMode(); ChangeTapScreen(s, a) }
                    is Stage.ChangeDone -> ChangeDoneScreen(s, a)
                    is Stage.ChangeProblem -> ChangeProblemScreen(s, a)
                    Stage.Opening -> OpeningScreen(a)
                    is Stage.Document -> flow.document?.let { DocumentScreen(s, it, a, p) }
                    is Stage.Refused -> RefusedScreen(s, a)
                    is Stage.Signed -> SignedScreen(s, a, p)
                }
            }
        }
        if (savedInstanceState == null) opened(intent)
        debugCode(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        opened(intent)
        debugCode(intent)
    }

    /** F2: a PDF from another app's "Open with" or share menu. A card session under way is not interrupted. */
    private fun opened(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        } ?: return
        intent!!.action = null // not again when the activity is recreated
        val s = flow.stage
        if (s is Stage.Tap && s.busy) return
        flow.openPdf(uri)
    }

    /** F6: the signed copy in the phone's PDF viewer. */
    private fun openSigned() {
        val uri = flow.signedUri ?: return
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(view)
        } catch (e: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(this, L.s(R.string.signed_no_viewer), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** F6: Android's share menu; Card Signer itself sends nothing. */
    private fun shareSigned() {
        val uri = flow.signedUri ?: return
        val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, null))
    }

    /** Dev debug builds: `adb shell am start -n io.github.hajoscher.cardsigner.dev/dev.cardsigner.MainActivity --es qr 'CARDSIGN1:…'` stands in for the camera. */
    private fun debugCode(intent: Intent?) {
        if (!BuildConfig.DEBUG || !BuildConfig.COMPUTER_LINK) return
        val qr = intent?.getStringExtra("qr") ?: return
        intent.removeExtra("qr")
        if (flow.scanned(qr)) bluetoothReady()
    }

    /** After a code: the "Nearby devices" permission (S3), Bluetooth on (S8), then connect. */
    private fun bluetoothReady() {
        val needed = arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
        if (needed.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            bluetoothPermission.launch(needed)
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) flow.bluetoothOff() else flow.connect()
    }

    /** NFC reader mode only while the tap screen is shown. */
    @Composable
    private fun NfcReaderMode() {
        DisposableEffect(Unit) {
            val adapter = NfcAdapter.getDefaultAdapter(this@MainActivity)
            adapter?.enableReaderMode(
                this@MainActivity,
                { tag -> runOnUiThread { flow.onTag(tag) } },
                NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                    NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
                Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 1000) },
            )
            onDispose { adapter?.disableReaderMode(this@MainActivity) }
        }
    }

    override fun onDestroy() {
        // Leaving the app ends the request: the computer is told, the CAN and PINs are wiped.
        if (isFinishing) flow.close()
        super.onDestroy()
    }
}

/** One flow per process: it outlives the activity being recreated. */
object Holder {
    @Volatile private var instance: SignerFlow? = null
    fun flow(context: android.content.Context): SignerFlow =
        instance ?: synchronized(this) { instance ?: SignerFlow(context.applicationContext).also { instance = it } }
}
