package com.keonyrus.tupovision

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val Charcoal = Color(0xFF171719)
private val Panel = Color(0xFF252529)
private val Muted = Color(0xFFA1A1AA)
private val Violet = Color(0xFFC5A5F5)
private val Teal = Color(0xFF83CFC4)
private val Gold = Color(0xFFE9B46A)
private val ExecutiveColors = darkColorScheme(
    primary = Violet, onPrimary = Charcoal, secondary = Teal, background = Charcoal,
    surface = Panel, onSurface = Color(0xFFF5F5F7), onSurfaceVariant = Muted,
)

private enum class Page { Welcome, Home, Duplex, Hearing, Settings, Result }

@Composable
internal fun ExecutiveApp(
    activity: MainActivity,
    requestPermissions: suspend (Array<String>) -> Unit,
    requestCamera: suspend (Permission) -> PermissionStatus,
    installMeta: () -> Unit,
) {
  val state by Engine.state.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  val prefs = remember { activity.getSharedPreferences("executive", 0) }
  var page by rememberSaveable {
    mutableStateOf(if (prefs.getBoolean("welcomed", false)) Page.Home else Page.Welcome)
  }
  var pending by remember { mutableStateOf(false) }
  var ownSession by rememberSaveable { mutableStateOf(false) }
  var camera by rememberSaveable { mutableStateOf(true) }
  var expandedVideo by rememberSaveable { mutableStateOf(false) }
  var confirmExit by rememberSaveable { mutableStateOf(false) }
  var notice by rememberSaveable { mutableStateOf<String?>(null) }
  var startedAt by rememberSaveable { mutableLongStateOf(0L) }
  var duration by rememberSaveable { mutableLongStateOf(0L) }
  val hearing = page == Page.Hearing

  fun appSettings() {
    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", activity.packageName, null)))
  }

  fun go(next: Page) {
    notice = null
    expandedVideo = false
    page = next
  }

  fun back() {
    when {
      expandedVideo -> expandedVideo = false
      pending -> Unit
      ownSession && state.running -> confirmExit = true
      else -> go(Page.Home)
    }
  }

  fun activate() {
    if (pending || Engine.state.value.running) return
    pending = true
    notice = null
    scope.launch {
      try {
        fun granted(name: String) =
            activity.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
        val missing = Engine.REQUIRED_PERMISSIONS.filterNot(::granted)
        val location = Manifest.permission.ACCESS_COARSE_LOCATION
        val permissions = if (!hearing && !granted(location) &&
            !prefs.getBoolean("location_requested", false)) {
          prefs.edit().putBoolean("location_requested", true).apply()
          missing + listOf(location, Manifest.permission.ACCESS_FINE_LOCATION)
        } else missing
        requestPermissions(permissions.toTypedArray())
        if (!Engine.REQUIRED_PERMISSIONS.all(::granted)) {
          notice = "마이크와 주변 기기 권한을 허용해 주세요. 권한 창이 다시 열리지 않으면 앱 설정에서 허용할 수 있어요."
          return@launch
        }
        if (!Engine.state.value.metaInstalled) {
          notice = "안경에 연결하려면 Meta AI 앱을 설치해 주세요."
          return@launch
        }
        if (!Engine.state.value.registered) {
          Engine.register(activity)
          if (withTimeoutOrNull(45_000) { Engine.state.first { it.registered } } == null) {
            notice = "안경 연결을 마친 뒤 다시 시작해 주세요."
            return@launch
          }
        }
        if (withTimeoutOrNull(4_000) { Engine.state.first { it.hasActiveDevice } } == null) {
          notice = "안경을 켜고 휴대폰의 Bluetooth 연결을 확인해 주세요."
          return@launch
        }
        if (!Engine.state.value.geminiKeySet) {
          notice = "기존 앱의 Assistant에서 AI 서비스 설정을 완료해 주세요."
          return@launch
        }
        if (camera && !Engine.checkExecutiveCameraPermission(requestCamera)) {
          camera = false
          notice = "카메라 접근을 허용하지 않아 음성으로 시작합니다."
        }
        startedAt = 0L
        duration = 0L
        ownSession = Engine.startExecutive(hearing, camera)
        if (!ownSession) notice = "연결을 확인한 뒤 다시 시작해 주세요."
      } finally {
        pending = false
      }
    }
  }

  LaunchedEffect(state.running, state.phase, state.summaryInProgress) {
    if (!ownSession) return@LaunchedEffect
    if (hearing && startedAt == 0L && state.phase == Phase.LISTENING) {
      startedAt = SystemClock.elapsedRealtime()
    }
    if (hearing && startedAt != 0L && (state.summaryInProgress || !state.running)) {
      duration = SystemClock.elapsedRealtime() - startedAt
      startedAt = 0L
    }
    if (!state.running) {
      ownSession = false
      expandedVideo = false
      if (hearing && state.error == null && state.summaryText.isNotBlank()) go(Page.Result)
      else if (state.error != null) notice = "세션이 종료됐어요. 안경과 네트워크 연결을 확인해 주세요."
    }
  }

  BackHandler(page != Page.Home && page != Page.Welcome, onBack = ::back)
  MaterialTheme(colorScheme = ExecutiveColors) {
    Surface(Modifier.fillMaxSize(), color = Charcoal) {
      AnimatedContent(page, transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(180)) },
          label = "Executive screen") { screen ->
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
          if (screen != Page.Welcome) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
              if (screen == Page.Home) Brand(Modifier.size(56.dp))
              else TextButton(onClick = ::back, enabled = !pending) { Text("뒤로") }
              Text(when (screen) {
                Page.Duplex -> "Duplex"
                Page.Hearing, Page.Result -> "Hearing"
                Page.Settings -> "연결 및 설정"
                else -> "ixi-Overlap"
              }, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
              if (screen == Page.Home) TextButton(onClick = { go(Page.Settings) }) { Text("설정") }
            }
          }
          when (screen) {
            Page.Welcome -> {
              Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                Brand(Modifier.size(128.dp))
                Text("보고, 듣고,\n바로 이해하는 AI.", style = MaterialTheme.typography.headlineLarge)
              }
              Primary("시작하기", Violet) {
                prefs.edit().putBoolean("welcomed", true).apply()
                go(Page.Home)
              }
            }
            Page.Home -> Column(
                Modifier.verticalScroll(rememberScrollState()).padding(top = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
              Text(if (state.hasActiveDevice) "● Ray-Ban Meta · 기기 인식됨" else "○ 안경 연결 필요",
                  color = if (state.hasActiveDevice) Teal else Muted)
              ServiceCard("Duplex", "보고, 말하며 대화", Violet) { go(Page.Duplex) }
              ServiceCard("Hearing", "듣고, 요약하고 이해", Teal) { go(Page.Hearing) }
            }
            Page.Duplex, Page.Hearing -> {
              val isHearing = screen == Page.Hearing
              val accent = if (isHearing) Teal else Violet
              val active = ownSession && state.running
              if (isHearing && active && state.summaryInProgress) {
                Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
                  CircularProgressIndicator(color = Teal)
                  Spacer(Modifier.height(24.dp))
                  Text("정리하고 있어요.", style = MaterialTheme.typography.headlineSmall)
                }
              } else {
                if (isHearing && !active) {
                  LanguageMenu(state.summaryLanguage, !pending)
                  Text(if (state.summaryPhoneMic) "입력 설정 · 휴대폰 마이크" else "입력 설정 · 안경 마이크",
                      color = Muted, style = MaterialTheme.typography.bodySmall)
                  Spacer(Modifier.height(12.dp))
                }
                CameraPreview(active && state.cameraEnabled, camera, Modifier.weight(1f),
                    expandedVideo, { expandedVideo = !expandedVideo })
                if (!expandedVideo) {
                  Column(Modifier.verticalScroll(rememberScrollState()).heightIn(max = 248.dp),
                      verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Spacer(Modifier.height(4.dp))
                    if (pending) LinearProgressIndicator(Modifier.fillMaxWidth(), color = accent)
                    val status = when {
                      pending -> "사용 준비 중"
                      state.running && !active -> "기존 화면에서 세션을 사용 중이에요."
                      !active -> if (isHearing) "음성을 듣고 선택한 언어로 요약합니다." else
                          "시작하면 안경 연결과 마이크를 확인합니다. 위치 공유는 선택 사항입니다."
                      state.phase == Phase.CONNECTING -> "연결 중"
                      state.phase == Phase.SPEAKING -> "답변하는 중"
                      state.phase == Phase.THINKING -> "생각하는 중"
                      state.phase == Phase.PAUSED -> "일시정지"
                      else -> "듣는 중"
                    }
                    Text(status, color = accent)
                    if (active && state.phase in listOf(Phase.LISTENING, Phase.SPEAKING)) {
                      AudioMeter(accent, output = state.phase == Phase.SPEAKING)
                    }
                    if (isHearing && startedAt != 0L) Timer(startedAt)
                    notice?.let { Text(it, color = Gold) }
                    if (active && state.error != null) {
                      Text("입력 또는 연결 상태를 확인한 뒤 다시 시도해 주세요.", color = Gold)
                    }
                    if (notice != null && !active) {
                      Row {
                        if (!state.permissionsGranted || !state.hasActiveDevice) {
                          TextButton(onClick = ::appSettings) { Text("앱 설정") }
                        }
                        if (!state.metaInstalled) TextButton(onClick = installMeta) { Text("Meta AI 설치") }
                      }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                      Text("안경 카메라", Modifier.weight(1f))
                      Switch(checked = if (active) state.cameraEnabled else camera,
                          modifier = Modifier.semantics { contentDescription = "안경 카메라" },
                          enabled = !pending && (!active || state.phase != Phase.CONNECTING),
                          onCheckedChange = {
                            camera = it
                            if (active) Engine.setCameraEnabled(it, requestCamera)
                          })
                    }
                  }
                  Primary(
                      if (active) { if (isHearing) "듣기 종료 및 요약" else "대화 종료" }
                      else if (isHearing) "듣기 시작" else "대화 시작",
                      accent,
                      enabled = !pending && (!state.running || active) &&
                          (!active || !isHearing || state.phase == Phase.LISTENING),
                  ) {
                    if (!active) activate()
                    else if (isHearing) Engine.summarizeRecording()
                    else Engine.stop()
                  }
                }
              }
            }
            Page.Settings -> Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
              Text(if (state.metaInstalled) "Meta AI 설치됨" else "Meta AI 설치 필요")
              if (!state.metaInstalled) OutlinedButton(onClick = installMeta) { Text("Meta AI 설치") }
              Text(if (state.registered) "안경 등록됨" else "안경 등록 필요")
              Text(if (state.hasActiveDevice) "활성 기기 인식됨" else "활성 기기 없음")
              Text(if (state.permissionsGranted) "마이크 · 주변 기기 허용됨" else "필수 권한 확인 필요")
              Text("통화 오디오와 카메라 영상은 세션을 시작하면 확인할 수 있어요.", color = Muted)
              Row {
                OutlinedButton(onClick = ::appSettings) { Text("권한 관리") }
                TextButton(enabled = !state.running && state.permissionsGranted && state.metaInstalled,
                    onClick = {
                      if (state.registered) Engine.unregister(activity) else Engine.register(activity)
                    }) { Text(if (state.registered) "연결 해제" else "안경 연결") }
              }
              LanguageMenu(state.summaryLanguage, !state.running)
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Hearing에서 휴대폰 마이크 사용", Modifier.weight(1f))
                Switch(state.summaryPhoneMic, Engine::setSummaryPhoneMic, enabled = !state.running)
              }
              val version = remember { activity.packageManager.getPackageInfo(activity.packageName, 0).versionName }
              Text("앱 버전 ${version.orEmpty()}", color = Muted)
            }
            Page.Result -> {
              val summary = state.summaryText.substringBefore("<end_SUMMARY>").trim()
              val questions = state.summaryText.substringAfter("<end_SUMMARY>", "")
                  .lineSequence().map { it.trim().trimStart('-', '•', ' ') }
                  .filter(String::isNotBlank).take(3).toList()
              Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                  verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("요약 완료", color = Teal, style = MaterialTheme.typography.headlineSmall)
                Text("${languageLabel(state.summaryLanguage)} · ${elapsed(duration)} · 음성 기반", color = Muted)
                Text(summary)
                if (questions.isNotEmpty()) {
                  HorizontalDivider()
                  Text("추천 질문", style = MaterialTheme.typography.titleMedium)
                  questions.forEach { Text(it) }
                }
              }
              Primary("새로운 듣기 시작", Teal) { go(Page.Hearing) }
            }
          }
        }
      }
    }
    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        title = { Text("세션을 종료할까요?") },
        text = { Text("홈으로 돌아가면 현재 세션이 종료됩니다.") },
        confirmButton = { TextButton(onClick = {
          confirmExit = false
          ownSession = false
          Engine.stop()
          go(Page.Home)
        }) { Text("종료") } },
        dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("계속 사용") } },
    )
  }
}

@Composable
private fun Brand(modifier: Modifier) {
  Image(painterResource(R.drawable.ic_launcher_foreground), "ixi-Overlap", modifier)
}

@Composable
private fun Primary(label: String, accent: Color, enabled: Boolean = true, action: () -> Unit) {
  Button(action, Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 56.dp),
      enabled = enabled, shape = RoundedCornerShape(28.dp),
      colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Charcoal)) {
    Text(label)
  }
}

@Composable
private fun ServiceCard(title: String, description: String, accent: Color, action: () -> Unit) {
  Card(onClick = action, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
      colors = CardDefaults.cardColors(containerColor = Panel)) {
    Row(Modifier.fillMaxWidth().padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = accent, style = MaterialTheme.typography.headlineSmall)
        Text(description, color = Muted)
      }
      Text("›", color = accent, style = MaterialTheme.typography.headlineSmall)
    }
  }
}

@Composable
private fun LanguageMenu(language: String, enabled: Boolean) {
  var open by remember { mutableStateOf(false) }
  Box {
    TextButton(onClick = { open = true }, enabled = enabled) { Text("요약 언어 · ${languageLabel(language)}") }
    DropdownMenu(open, onDismissRequest = { open = false }) {
      SummaryLanguages.forEach {
        DropdownMenuItem(text = { Text(languageLabel(it)) }, onClick = {
          Engine.setSummaryLanguage(it)
          open = false
        })
      }
    }
  }
}

private fun languageLabel(language: String) = when (language) {
  "Korean" -> "한국어"
  "Japanese" -> "日本語"
  "Mandarin Chinese" -> "中文"
  else -> language
}

private fun elapsed(ms: Long): String = "%02d:%02d".format(ms / 60_000, ms / 1000 % 60)

@Composable
private fun AudioMeter(accent: Color, output: Boolean) {
  val level = Engine.audioLevel(output).collectAsStateWithLifecycle()
  var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(80)
      now = SystemClock.elapsedRealtime()
    }
  }
  val sample = level.value
  val target = if (now - sample.at < 250)
    (sample.peak * 4f).coerceIn(0f, 1f) else 0f
  val amplitude by androidx.compose.animation.core.animateFloatAsState(
      target, tween(if (target > 0f) 80 else 180), label = "Audio level",
  )
  Canvas(Modifier.fillMaxWidth().height(28.dp)) {
    for (index in -8..8) {
      val envelope = 1f - kotlin.math.abs(index) / 10f
      val halfHeight = (1.dp.toPx() + amplitude * size.height * .44f * envelope)
      val x = center.x + index * size.width / 23f
      drawLine(if (output) Teal else accent, Offset(x, center.y - halfHeight),
          Offset(x, center.y + halfHeight), 2.dp.toPx(), StrokeCap.Round)
    }
  }
}

@Composable
private fun Timer(startedAt: Long) {
  var time by remember(startedAt) { mutableLongStateOf(0L) }
  LaunchedEffect(startedAt) {
    while (true) {
      time = SystemClock.elapsedRealtime() - startedAt
      delay(250)
    }
  }
  Text(elapsed(time), style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"))
}

@Composable
private fun CameraPreview(
    active: Boolean, requested: Boolean, modifier: Modifier, expanded: Boolean, toggle: () -> Unit,
) {
  val frame by produceState<Bitmap?>(null, active) {
    value = null
    if (!active) return@produceState
    var lastCount = 0L
    var lastFrame = 0L
    while (true) {
      val count = Frames.count
      if (count != 0L && count != lastCount) {
        lastCount = count
        val image = withContext(Dispatchers.Default) { Frames.latestJpeg(55)?.let(Frames::preview) }
        if (image != null) {
          value = image
          lastFrame = SystemClock.elapsedRealtime()
        }
      }
      if (count == 0L || SystemClock.elapsedRealtime() - lastFrame > 1_500L) value = null
      delay(145)
    }
  }
  Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = Panel) {
    Box(Modifier.fillMaxSize().background(Panel), contentAlignment = Alignment.Center) {
      val picture = if (active) frame else null
      if (picture != null) {
        Image(picture.asImageBitmap(), "안경 카메라 영상", Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit)
        Text("● LIVE", Modifier.align(Alignment.TopStart).padding(12.dp).background(Charcoal)
            .padding(horizontal = 8.dp, vertical = 4.dp), color = Teal)
      } else {
        Text(when {
          active -> "영상 신호를 기다리고 있어요"
          requested -> "안경 카메라"
          else -> "카메라 꺼짐"
        }, color = Muted)
      }
      if (picture != null || expanded) {
        TextButton(onClick = toggle, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
            colors = ButtonDefaults.textButtonColors(containerColor = Charcoal)) {
          Text(if (expanded) "축소" else "확대")
        }
      }
    }
  }
}
