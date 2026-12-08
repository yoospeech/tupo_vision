package com.keonyrus.tupovision

import android.content.Context
import android.os.SystemClock
import com.meta.wearable.dat.camera.types.VideoFrame as DatFrame
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.JavaI420Buffer
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.SoftwareVideoEncoderFactory
import org.webrtc.VideoFrame
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/** A video-only WebRTC peer and two PCM feeds on the signaling socket. */
internal object DemoPublisher {
  private val state = MutableStateFlow("Disabled")
  val status = state.asStateFlow()
  private val code = MutableStateFlow<String?>(null)
  val pairingCode = code.asStateFlow()
  private val worker by lazy { Executors.newSingleThreadScheduledExecutor() }
  private val client by lazy {
    OkHttpClient.Builder().followRedirects(false).pingInterval(15, TimeUnit.SECONDS).build()
  }
  private val epochs = AtomicLong()
  @Volatile private var active: Session? = null

  fun savedAddress(context: Context): String =
      context.getSharedPreferences("demo_mirroring", Context.MODE_PRIVATE)
          .getString("address", "").orEmpty()

  fun saveAddress(context: Context, address: String) {
    context.getSharedPreferences("demo_mirroring", Context.MODE_PRIVATE)
        .edit().putString("address", address).apply()
  }

  fun start(context: Context, address: String) {
    stop()
    val value = address.trim()
    val url = when {
      "://" in value -> value
      ":" in value -> "http://$value"
      else -> "http://$value:8765"
    }.toHttpUrlOrNull()
    if (url == null || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        (!url.isHttps && !isLocalAddress(url.host))) {
      state.value = "Enter a private IPv4 address or HTTPS URL"
      return
    }
    val random = SecureRandom()
    val alphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
    val sessionCode = buildString(10) {
      repeat(10) { append(alphabet[random.nextInt(alphabet.length)]) }
    }
    val session = Session(
        context.applicationContext,
        Request.Builder().url(url.newBuilder().encodedPath("/ws/publisher").query(null).build())
            .header("Authorization", "Bearer $sessionCode").build(),
    )
    active = session
    code.value = sessionCode
    session.update("Connecting")
    worker.execute { session.connect() }
  }

  private fun isLocalAddress(host: String): Boolean {
    val parts = host.split('.').mapNotNull(String::toIntOrNull)
    if (parts.size != 4 || parts.any { it !in 0..255 }) return false
    return parts[0] == 10 || parts[0] == 127 ||
        (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1] in 16..31)
  }

  fun stop() {
    val session = active
    active = null
    code.value = null
    state.value = "Disabled"
    if (session != null) worker.execute { session.dispose() }
  }

  fun offerVideoFrame(frame: DatFrame) {
    val session = active?.takeIf { it.streaming } ?: return
    if (frame.isCompressed) return
    val w = frame.width
    val h = frame.height
    val buffer = frame.buffer.duplicate()
    if (w !in 2..4096 || h !in 2..4096 || w % 2 != 0 || h % 2 != 0 ||
        buffer.remaining() != w * h * 3 / 2) return
    val now = SystemClock.elapsedRealtimeNanos()
    if (now - session.lastFrame < 66_000_000L) return
    session.lastFrame = now
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)
    session.frame.set(Frame(bytes, w, h, now, frame.presentationTimeUs))
  }

  fun assistantEpoch(): Long = active?.takeIf { it.streaming }?.epoch?.get() ?: -1L

  fun offerAudio(
      assistant: Boolean, bytes: ByteArray, offset: Int, length: Int, assistantEpoch: Long = -1L,
  ) {
    val session = active?.takeIf { it.streaming } ?: return
    val size = length and -2
    val epoch = session.epoch.get()
    if (assistant && epoch != assistantEpoch) return
    val now = SystemClock.elapsedRealtime()
    for (start in 0 until size step 1920) {
      val end = minOf(start + 1920, size)
      val copy = ByteArray(end - start + 1)
      copy[0] = if (assistant) 1 else 0
      bytes.copyInto(copy, 1, offset + start, offset + end)
      session.enqueue(Packet(copy, null, epoch, now))
    }
  }

  fun event(type: String, value: String = "") {
    val session = active?.takeIf { it.streaming } ?: return
    session.enqueue(Packet(null, JSONObject().put("type", type).put("value", value).toString(),
        session.epoch.get(), SystemClock.elapsedRealtime()))
  }

  fun onInterrupted() {
    val session = active ?: return
    session.epoch.set(epochs.incrementAndGet())
    event("interrupted")
  }

  fun endConversation() {
    val session = active ?: return
    session.epoch.set(epochs.incrementAndGet())
    session.packets.clear()
    session.frame.set(null)
    event("ended")
  }

  private data class Frame(
      val bytes: ByteArray, val width: Int, val height: Int, val ns: Long, val presentationTimeUs: Long,
  )
  private data class Packet(val audio: ByteArray?, val text: String?, val epoch: Long, val time: Long)

  private class Session(val context: Context, val request: Request) {
    val frame = AtomicReference<Frame?>()
    val packets = ArrayBlockingQueue<Packet>(32)
    val epoch = AtomicLong(epochs.incrementAndGet())
    @Volatile var streaming = false
    var lastFrame = 0L
    private var socket: WebSocket? = null
    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    private var source: VideoSource? = null
    private var track: VideoTrack? = null
    private var offerSent = false
    private var timestampOffsetNs = 0L
    private var lastVideoTimestampNs = 0L
    private var generation = 0
    private var pump: java.util.concurrent.ScheduledFuture<*>? = null

    fun update(message: String) {
      if (active === this) state.value = message
    }

    fun enqueue(packet: Packet) {
      if (!packets.offer(packet)) {
        packets.poll()
        packets.offer(packet)
      }
    }

    fun connect() {
      if (active !== this) return
      update("Connecting")
      socket = client.newWebSocket(request, object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = dispatch(webSocket) {
          update("Waiting for viewer")
        }
        override fun onMessage(webSocket: WebSocket, text: String) = dispatch(webSocket) {
          val message = JSONObject(text)
          when (message.optString("type")) {
            "paired" -> createOffer()
            "answer" -> peer?.setRemoteDescription(descriptionObserver(),
                SessionDescription(SessionDescription.Type.ANSWER, message.getString("sdp")))
          }
        }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dispatch(webSocket) {
          retry("Disconnected · retrying")
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
          webSocket.close(code, null)
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dispatch(webSocket) {
          if (response?.code in listOf(401, 403)) {
            dispose()
            update("Publisher rejected · check the demo server version")
          } else retry("Server unavailable · retrying")
        }
      })
    }

    private fun dispatch(ws: WebSocket, block: () -> Unit) {
      worker.execute {
        if (active === this && ws === socket) safely(block)
      }
    }

    private fun rtcCallback(id: Int, block: () -> Unit) {
      worker.execute {
        if (active === this && generation == id && peer != null) safely(block)
      }
    }

    private fun safely(block: () -> Unit) {
      try {
        block()
      } catch (_: Exception) {
        retry("Mirroring error · retrying")
      } catch (_: LinkageError) {
        dispose()
        update("WebRTC unavailable on this device")
      }
    }

    private fun createOffer() {
      if (peer != null) return
      update("Negotiating video")
      val id = ++generation
      PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context)
          .createInitializationOptions())
      val factory = PeerConnectionFactory.builder()
          .setVideoEncoderFactory(SoftwareVideoEncoderFactory())
          .setVideoDecoderFactory(SoftwareVideoDecoderFactory())
          .createPeerConnectionFactory().also { this.factory = it }
      val source = factory.createVideoSource(false).also { this.source = it }
      source.capturerObserver.onCapturerStarted(true)
      val track = factory.createVideoTrack("glasses", source).also { this.track = it }
      val config = PeerConnection.RTCConfiguration(emptyList()).apply {
        sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
      }
      val connection = checkNotNull(factory.createPeerConnection(config, object : PeerConnection.Observer {
        override fun onSignalingChange(value: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(value: PeerConnection.IceConnectionState) = rtcCallback(id) {
          when (value) {
            PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> {
              streaming = true
              update("Connected")
            }
            PeerConnection.IceConnectionState.FAILED, PeerConnection.IceConnectionState.DISCONNECTED ->
              retry("Viewer connection lost · retrying")
            else -> Unit
          }
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(value: PeerConnection.IceGatheringState) = rtcCallback(id) {
          if (value == PeerConnection.IceGatheringState.COMPLETE) sendOffer()
        }
        override fun onIceCandidate(candidate: IceCandidate) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
      })).also { peer = it }
      checkNotNull(connection.addTransceiver(track,
          RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY)))
      connection.createOffer(descriptionObserver { connection.setLocalDescription(descriptionObserver(), it) },
          MediaConstraints())
      pump = worker.scheduleWithFixedDelay({ safely { flush() } }, 0, 10, TimeUnit.MILLISECONDS)
      worker.schedule({
        if (active === this && generation == id && !streaming) retry("Video handshake timed out · retrying")
      }, 20, TimeUnit.SECONDS)
    }

    private fun descriptionObserver(onDescription: (SessionDescription) -> Unit = {}): SdpObserver {
      val id = generation
      return object : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) = rtcCallback(id) { onDescription(description) }
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String) = rtcCallback(id) { retry("SDP offer failed · retrying") }
        override fun onSetFailure(error: String) = rtcCallback(id) { retry("SDP negotiation failed · retrying") }
      }
    }

    private fun sendOffer() {
      val description = peer?.localDescription ?: return
      if (!offerSent) {
        offerSent = true
        check(socket?.send(JSONObject().put("type", "offer").put("sdp", description.description).toString()) == true)
      }
    }

    private fun flush() {
      if (active !== this || !streaming) return
      val ws = socket ?: return
      repeat(16) {
        val packet = packets.poll() ?: return@repeat
        if (SystemClock.elapsedRealtime() - packet.time > 250 || ws.queueSize() > 16_384) return@repeat
        val audio = packet.audio
        if (audio == null) {
          packet.text?.let { ws.send(it) }
        } else if (audio[0] == 0.toByte() || packet.epoch == epoch.get()) {
          ws.send(audio.toByteString())
        }
      }
      frame.getAndSet(null)?.let { image ->
        if (SystemClock.elapsedRealtimeNanos() - image.ns > 250_000_000L) return
        val buffer = JavaI420Buffer.allocate(image.width, image.height)
        val video = VideoFrame(buffer, 0, videoTimestamp(image))
        try {
          val ySize = image.width * image.height
          val uvSize = ySize / 4
          buffer.dataY.put(image.bytes, 0, ySize)
          buffer.dataU.put(image.bytes, ySize, uvSize)
          buffer.dataV.put(image.bytes, ySize + uvSize, uvSize)
          source?.capturerObserver?.onFrameCaptured(video)
        } finally {
          video.release()
        }
      }
    }

    private fun videoTimestamp(image: Frame): Long {
      val captureNs = image.presentationTimeUs * 1000L
      val mapped = captureNs + timestampOffsetNs
      // DAT can restart its clock after a camera pause or reconnect.
      if (captureNs <= 0 || mapped <= lastVideoTimestampNs ||
          kotlin.math.abs(mapped - image.ns) > 250_000_000L) {
        timestampOffsetNs = image.ns - captureNs
      }
      lastVideoTimestampNs = maxOf(lastVideoTimestampNs + 1, captureNs + timestampOffsetNs)
      return lastVideoTimestampNs
    }

    private fun retry(message: String) {
      dispose()
      update(message)
      worker.schedule({ connect() }, 2, TimeUnit.SECONDS)
    }

    fun dispose() {
      streaming = false
      epoch.set(epochs.incrementAndGet())
      generation++
      pump?.cancel(false)
      pump = null
      socket?.cancel()
      socket = null
      frame.set(null)
      packets.clear()
      peer?.dispose()
      peer = null
      track?.dispose()
      track = null
      source?.capturerObserver?.onCapturerStopped()
      source?.dispose()
      source = null
      factory?.dispose()
      factory = null
      offerSent = false
    }
  }
}
