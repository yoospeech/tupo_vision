package com.keonyrus.tupovision

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Accent = Color(0xFFDDBAFF)
private val Warning = Color(0xFFFFB454)
private val OverlapColors = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF382056),
    secondary = Color(0xFFFFAFE1),
    background = Color(0xFF1E132B),
    surface = Color(0xFF2A1B39),
    onSurface = Color(0xFFF8EDFF),
    surfaceVariant = Color(0xFF40304C),
    onSurfaceVariant = Color(0xFFDFCCE9),
    outline = Color(0xFFA791B3),
)
private val OverlapBackdrop = Brush.verticalGradient(listOf(Color(0xFF291838), Color(0xFF14101E)))

open class MainActivity : ComponentActivity() {

  protected open val executive: Boolean
    get() = resources.getBoolean(R.bool.executive_only)
  private var executivePermissionResult: kotlinx.coroutines.CompletableDeferred<Unit>? = null

  private val androidPermissions =
      registerForActivityResult(RequestMultiplePermissions()) {
        Engine.refreshEnvironment()
        executivePermissionResult?.complete(Unit)
      }

  private suspend fun requestExecutivePermissions(permissions: Array<String>) {
    if (permissions.isEmpty() || executivePermissionResult != null) return
    val result = kotlinx.coroutines.CompletableDeferred<Unit>()
    executivePermissionResult = result
    try {
      androidPermissions.launch(permissions)
      result.await()
    } finally {
      executivePermissionResult = null
    }
  }

  // Camera access on the glasses is granted in the Meta AI app, which this launcher opens.
  private val permissionMutex = Mutex()
  private var permissionContinuation: CancellableContinuation<PermissionStatus>? = null
  private val wearablesPermission =
      registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        val status = result.getOrDefault(PermissionStatus.Denied)
        permissionContinuation?.resume(status)
        permissionContinuation = null
      }

  private suspend fun requestWearablesPermission(permission: Permission): PermissionStatus =
      permissionMutex.withLock {
        suspendCancellableCoroutine { continuation ->
          permissionContinuation = continuation
          continuation.invokeOnCancellation { permissionContinuation = null }
          wearablesPermission.launch(permission)
        }
      }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (executive) {
      val darkBars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
      enableEdgeToEdge(statusBarStyle = darkBars, navigationBarStyle = darkBars)
    } else {
      enableEdgeToEdge()
    }
    setContent {
      if (executive) {
        ExecutiveApp(
            activity = this,
            requestPermissions = ::requestExecutivePermissions,
            requestCamera = ::requestWearablesPermission,
            installMeta = ::openMetaAiInStore,
        )
        return@setContent
      }
      val state by Engine.state.collectAsStateWithLifecycle()
      MaterialTheme(colorScheme = OverlapColors) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          Screen(
              state = state,
              onGrantPermissions = ::requestAndroidPermissions,
              onInstallMetaAi = ::openMetaAiInStore,
              onRegister = { Engine.register(this) },
              onUnregister = { Engine.unregister(this) },
              onSignIn = { Engine.signIn(this) },
              onStart = { Engine.start(::requestWearablesPermission) },
              onCameraChange = { Engine.setCameraEnabled(it, ::requestWearablesPermission) },
              onCopyLog = ::copyLog,
              onNotificationAccess = ::openNotificationAccess,
              onGrantToolPermissions = { androidPermissions.launch(it) },
          )
        }
      }
    }
  }

  override fun onResume() {
    super.onResume()
    Engine.setVisibleActivity(this)
    Engine.refreshEnvironment()
  }

  override fun onPause() {
    Engine.setVisibleActivity(null, previous = this)
    super.onPause()
  }

  private fun requestAndroidPermissions() {
    val wanted = ArrayList<String>()
    wanted.addAll(Engine.REQUIRED_PERMISSIONS)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      wanted.add(Manifest.permission.POST_NOTIFICATIONS)
    }
    androidPermissions.launch(wanted.toTypedArray())
  }

  private fun openMetaAiInStore() {
    val page = "details?id=com.facebook.stella"
    try {
      startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://$page")))
    } catch (e: Exception) {
      startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/$page")))
    }
  }

  private fun openNotificationAccess() {
    runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
  }

  private fun copyLog() {
    val clipboard = getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("${getString(R.string.app_name)} log", Engine.logText()))
  }
}

class ExecutiveActivity : MainActivity() {
  override val executive = true
}

@Composable
private fun Screen(
    state: UiState,
    onGrantPermissions: () -> Unit,
    onInstallMetaAi: () -> Unit,
    onRegister: () -> Unit,
    onUnregister: () -> Unit,
    onSignIn: () -> Unit,
    onStart: () -> Unit,
    onCameraChange: (Boolean) -> Unit,
    onCopyLog: () -> Unit,
    onNotificationAccess: () -> Unit,
    onGrantToolPermissions: (Array<String>) -> Unit,
) {
  Column(
      modifier =
          Modifier.fillMaxSize()
              .background(OverlapBackdrop)
              .safeDrawingPadding()
              .verticalScroll(rememberScrollState())
              .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)

    val error = state.error
    if (error != null) {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(error, color = Warning)
          TextButton(onClick = { Engine.clearError() }) { Text("Dismiss") }
        }
      }
    }

    ConversationSection(state, onStart, onCameraChange)
    GlassesSection(state, onGrantPermissions, onInstallMetaAi, onRegister, onUnregister)
    AssistantSection(state, onGrantToolPermissions)
    if (!state.liveMode) ChatGptSection(state, onSignIn)
    SettingsSection(state, onNotificationAccess)
    LogSection(state, onCopyLog)
  }
}

@Composable
private fun ConversationSection(
    state: UiState,
    onStart: () -> Unit,
    onCameraChange: (Boolean) -> Unit,
) {
  val assistantReady = if (state.liveMode) state.geminiKeySet else state.signedIn
  val ready = assistantReady && state.registered && state.permissionsGranted
  Section("Conversation") {
    Button(
        onClick = { if (state.running) Engine.stop() else onStart() },
        enabled = state.running || ready,
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
      Text(if (state.running) "Stop" else "Start conversation")
    }
    if (state.summaryRecording) {
      Text("Listening for a summary · ends after 6 seconds of quiet")
      OutlinedButton(
          onClick = Engine::summarizeRecording,
          enabled = state.phase == Phase.LISTENING,
      ) { Text("Finish and summarize") }
    }
    if (state.summaryInProgress) Text("Preparing or playing summary")
    if (state.summaryText.isNotBlank()) Text("Summary: ${state.summaryText}")
    SettingSwitch(
        title = "Glasses camera",
        subtitle = "On by default. Turn off to continue with voice only.",
        checked = state.cameraEnabled,
        enabled = !state.running || state.sessionState != "—",
        onChange = onCameraChange,
    )
    if (!ready && !state.running) {
      Text(
          "Finish the steps below first: permissions, linking the glasses, and " +
              if (state.liveMode) "a Gemini API key." else "ChatGPT sign-in.",
          style = MaterialTheme.typography.bodySmall,
      )
    }
    Text(state.phase.label, style = MaterialTheme.typography.titleMedium, color = Accent)
    if (state.partial.isNotEmpty()) Text("… ${state.partial}")
    if (state.question.isNotEmpty()) Text("You: ${state.question}")
    if (state.answer.isNotEmpty()) {
      Text((if (state.liveMode) "Gemini: " else "GPT: ") + state.answer)
    }
    val latency = state.latencyMs
    if (latency != null) {
      Text(
          "Time to first sound: %.1f s".format(latency / 1000.0),
          style = MaterialTheme.typography.bodySmall,
      )
    }
    val frame = state.frame
    if (frame != null) {
      Text(
          if (state.liveMode) "What the model sees now:" else "Frame sent with the question:",
          style = MaterialTheme.typography.bodySmall,
      )
      Image(
          bitmap = frame.asImageBitmap(),
          contentDescription = "Frame from the glasses camera",
          modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
          contentScale = ContentScale.Fit,
      )
    }
    if (state.running) {
      Text(
          "Session: ${state.sessionState} · stream: ${state.streamState} · " +
              "frame: ${state.frameInfo}",
          style = MaterialTheme.typography.bodySmall,
      )
      Text(
          "One tap on the temple of the glasses pauses, a second tap resumes.",
          style = MaterialTheme.typography.bodySmall,
      )
    }
  }
}

@Composable
private fun GlassesSection(
    state: UiState,
    onGrantPermissions: () -> Unit,
    onInstallMetaAi: () -> Unit,
    onRegister: () -> Unit,
    onUnregister: () -> Unit,
) {
  Section("1. Glasses") {
    StatusLine(state.permissionsGranted, "Permissions: Bluetooth and microphone")
    if (!state.permissionsGranted) {
      OutlinedButton(onClick = onGrantPermissions) { Text("Grant permissions") }
    }
    StatusLine(state.metaInstalled, "Meta AI app installed")
    if (!state.metaInstalled) {
      OutlinedButton(onClick = onInstallMetaAi) { Text("Open Meta AI in Google Play") }
    }
    Text(
        "Turn on Developer Mode in Meta AI first, with the glasses on and connected: " +
            "Settings → App info, tap App version five times, switch Developer Mode on, " +
            "Enable. On the same screen tap Install next to Device Access Toolkit if it is " +
            "not installed. If Meta AI says “Error while opening link”, Developer Mode is " +
            "off: switch it off and on again, restart Meta AI and link once more.",
        style = MaterialTheme.typography.bodySmall,
    )
    StatusLine(state.registered, "App linked to the glasses (${state.registration})")
    if (state.registered) {
      StatusLine(state.hasActiveDevice, "Glasses connected (devices: ${state.deviceCount})")
      TextButton(onClick = onUnregister) { Text("Unlink") }
    } else {
      OutlinedButton(onClick = onRegister, enabled = state.permissionsGranted) {
        Text("Link glasses through Meta AI")
      }
    }
  }
}

@Composable
private fun AssistantSection(state: UiState, onGrantToolPermissions: (Array<String>) -> Unit) {
  Section("2. Assistant") {
    SettingSwitch(
        title = "Live voice (Gemini Live)",
        subtitle =
            "Talk with Gemini in real time. It sees what the glasses see when the camera is on. " +
                "Needs a Gemini API key. Off: GPT on your ChatGPT plan.",
        checked = state.liveMode,
        enabled = !state.running,
        onChange = { Engine.setLiveMode(it) },
    )
    if (state.liveMode) {
      var expanded by remember { mutableStateOf(false) }
      Box {
        OutlinedButton(onClick = { expanded = true }, enabled = !state.running) {
          Text("Model: ${state.geminiModel}")
        }
        DropdownMenu(expanded = expanded && !state.running, onDismissRequest = { expanded = false }) {
          GEMINI_MODELS.forEach { model ->
            DropdownMenuItem(
                text = { Text(model) },
                onClick = {
                  Engine.setGeminiModel(model)
                  expanded = false
                },
            )
          }
        }
      }
      SummarySettings(state)
      OutlinedButton(
          onClick = {
            onGrantToolPermissions(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE))
          },
      ) { Text("Allow voice calling") }
      StatusLine(state.geminiKeySet, "Gemini API key saved on this phone")
      if (state.geminiKeySet) {
        TextButton(onClick = { Engine.clearGeminiKey() }) { Text("Delete key") }
      } else {
        var draft by remember { mutableStateOf("") }
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text("Key from aistudio.google.com") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            // A password field keeps the key out of keyboard suggestions and learning.
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
              Engine.setGeminiKey(draft)
              draft = ""
            },
            enabled = draft.isNotBlank(),
        ) {
          Text("Save key")
        }
        Text(
            "The key is stored encrypted on this phone only and is sent only to Google.",
            style = MaterialTheme.typography.bodySmall,
        )
      }
    }
    OutlinedButton(
        onClick = {
          onGrantToolPermissions(arrayOf(
              Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
          ))
        },
    ) { Text("Allow location for assistant context") }
  }
}

@Composable
private fun SummarySettings(state: UiState) {
  SettingSwitch(
      title = "Listen first, then summarize",
      subtitle = "Record up to 1 minute, then send the recording to Gemini Live for one spoken summary.",
      checked = state.summaryEnabled,
      enabled = !state.running,
      onChange = Engine::setSummaryEnabled,
  )
  if (!state.summaryEnabled) return

  var expanded by remember { mutableStateOf(false) }
  Box {
    OutlinedButton(onClick = { expanded = true }, enabled = !state.running) {
      Text("Summary language: ${state.summaryLanguage}")
    }
    DropdownMenu(expanded = expanded && !state.running, onDismissRequest = { expanded = false }) {
      SummaryLanguages.forEach { language ->
        DropdownMenuItem(
            text = { Text(language) },
            onClick = {
              Engine.setSummaryLanguage(language)
              expanded = false
            },
        )
      }
    }
  }
  SettingSwitch(
      title = "Use phone microphone",
      subtitle = "Record with the phone microphone and play the summary through the glasses.",
      checked = state.summaryPhoneMic,
      enabled = !state.running,
      onChange = Engine::setSummaryPhoneMic,
  )
}

internal val SummaryLanguages =
    listOf("Korean", "English", "Japanese", "Mandarin Chinese", "Spanish", "French", "German", "Vietnamese")

@Composable
private fun ChatGptSection(state: UiState, onSignIn: () -> Unit) {
  Section("ChatGPT") {
    StatusLine(state.signedIn, "ChatGPT plan connected")
    if (state.signedIn) {
      var expanded by remember { mutableStateOf(false) }
      Box {
        OutlinedButton(onClick = { expanded = true }) { Text("Model: ${state.model}") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
          state.models.forEach { id ->
            DropdownMenuItem(
                text = { Text(id) },
                onClick = {
                  Engine.setModel(id)
                  expanded = false
                },
            )
          }
        }
      }
      Text(
          "Requests count against your plan limits. Usage per app: chatgpt.com/settings/usage",
          style = MaterialTheme.typography.bodySmall,
      )
      TextButton(onClick = { Engine.signOut() }) { Text("Sign out") }
    } else {
      Button(onClick = onSignIn) { Text("Continue with ChatGPT") }
      if (state.loginInProgress) {
        Text(
            "Waiting for the sign-in in the browser. If the tab was closed, tap the button again.",
            style = MaterialTheme.typography.bodySmall,
        )
      }
      Text(
          "Needs a Go, Plus or Pro plan. On the sign-in screen, allow the app to use your plan.",
          style = MaterialTheme.typography.bodySmall,
      )
    }
  }
}

@Composable
private fun SettingsSection(state: UiState, onNotificationAccess: () -> Unit) {
  Section("Settings") {
    Text(
        "Change these while the conversation is stopped; they apply from the next start.",
        style = MaterialTheme.typography.bodySmall,
    )
    DemoMirroringSettings(state.liveMode)
    SettingSwitch(
        title = "Standby (experimental)",
        subtitle =
            "Start and stop from the glasses. In Meta AI, assign Tap and hold to Music. " +
                "When the music app starts while the phone is locked or its screen is off, " +
                "this app pauses it and toggles the conversation. Music you start with the " +
                "phone in your hand, or that plays through a car or other headphones, is " +
                "left alone. Switch on with the glasses on." +
                if (state.standbyAudio.isNotEmpty()) "\nFollowing: ${state.standbyAudio}" else "",
        checked = state.standby,
        enabled = true,
        onChange = { Engine.setStandby(it) },
    )
    if (!state.mediaAccess) {
      OutlinedButton(onClick = onNotificationAccess) { Text("Grant notification access") }
      Text(
          "Android only lets an app see which music app is playing with this access. Tupo " +
              "Vision reads no notifications. If the switch there is greyed out, open " +
              "Android Settings → Apps → IXI-OVERLAP → ⋮ → Allow restricted settings first.",
          style = MaterialTheme.typography.bodySmall,
      )
    }
    OutlinedTextField(
        value = state.triggerPackage,
        onValueChange = { Engine.setTriggerPackage(it.trim()) },
        label = { Text("Standby music app (package)") },
        supportingText = { Text("Spotify is com.spotify.music. Change with standby off.") },
        singleLine = true,
        enabled = !state.standby,
        modifier = Modifier.fillMaxWidth(),
    )
    SettingSwitch(
        title = "Interrupt by voice",
        subtitle =
            "Live voice only. Turn off if the model cuts itself off: " +
                "it then stops listening while it speaks.",
        checked = state.bargeIn,
        enabled = !state.running,
        onChange = { Engine.setBargeIn(it) },
    )
    SettingSwitch(
        title = "Photo instead of video frame",
        subtitle = "ChatGPT mode only. Sharper for small text, but slower.",
        checked = state.photoMode,
        enabled = !state.running,
        onChange = { Engine.setPhotoMode(it) },
    )
    OutlinedTextField(
        value = state.language,
        onValueChange = { Engine.setLanguage(it.trim()) },
        label = { Text("Speech language") },
        supportingText = {
          Text("ChatGPT mode only: language tag for recognition and voice, e.g. en-US, ru-RU.")
        },
        singleLine = true,
        enabled = !state.running,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = state.wakeWord,
        onValueChange = { Engine.setWakeWord(it) },
        label = { Text("Wake word (optional)") },
        supportingText = { Text("ChatGPT mode only: answer only phrases that contain this word.") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
  }
}

@Composable
private fun DemoMirroringSettings(liveMode: Boolean) {
  val context = LocalContext.current
  val status by DemoPublisher.status.collectAsStateWithLifecycle()
  var address by remember { mutableStateOf(DemoPublisher.savedAddress(context)) }
  var editingAddress by remember { mutableStateOf(false) }
  var addressDraft by remember { mutableStateOf("") }
  val code by DemoPublisher.pairingCode.collectAsStateWithLifecycle()
  val enabled = code != null
  SettingSwitch(
      title = "Enable Demo Mirroring",
      subtitle = "Share Gemini Live audio, camera and captions with a paired PC.",
      checked = enabled,
      enabled = enabled || (liveMode && address.isNotBlank()),
      onChange = { if (it) DemoPublisher.start(context, address) else DemoPublisher.stop() },
  )
  OutlinedButton(
      onClick = {
        addressDraft = address
        editingAddress = true
      },
      enabled = !enabled,
  ) { Text(if (address.isBlank()) "Enter PC IP address" else "PC IP · $address") }
  if (editingAddress) {
    AlertDialog(
        onDismissRequest = { editingAddress = false },
        title = { Text("PC IP address") },
        text = {
          OutlinedTextField(
              value = addressDraft,
              onValueChange = { addressDraft = it },
              placeholder = { Text("192.168.1.20") },
              singleLine = true,
          )
        },
        confirmButton = {
          TextButton(onClick = {
            address = addressDraft.trim()
            DemoPublisher.saveAddress(context, address)
            editingAddress = false
          }) { Text("Save") }
        },
        dismissButton = {
          TextButton(onClick = { editingAddress = false }) { Text("Cancel") }
        },
    )
  }
  code?.let {
    Text("PC pairing code · $it", style = MaterialTheme.typography.titleMedium)
  }
  Text("Demo connection · $status", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun LogSection(state: UiState, onCopyLog: () -> Unit) {
  Section("Log") {
    TextButton(onClick = onCopyLog) { Text("Copy log") }
    Text(
        state.log.takeLast(60).joinToString("\n"),
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    )
  }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      content()
    }
  }
}

@Composable
private fun StatusLine(ok: Boolean, text: String) {
  Text(
      (if (ok) "✓ " else "○ ") + text,
      color = if (ok) Accent else MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title)
      Text(subtitle, style = MaterialTheme.typography.bodySmall)
    }
    Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
  }
}
