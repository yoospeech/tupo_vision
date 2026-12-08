package com.keonyrus.tupovision

import kotlin.math.sqrt

/** Retains one PCM recording and detects sustained quiet after audible input. */
internal class SummaryRecording {
  private var pcm: ByteArray? = ByteArray(MAX_BYTES)
  private var length = 0
  private var audibleBytes = 0
  private var lastAudibleByte = 0
  private var noiseFloor = 80.0
  private var endReported = false

  @Synchronized
  fun offer(bytes: ByteArray, size: Int): Boolean {
    val target = pcm ?: return false
    if (endReported) return false
    val copied = minOf(size, target.size - length) and -2
    if (copied == 0) return false
    bytes.copyInto(target, length, 0, copied)
    length += copied

    var squares = 0.0
    for (offset in 0 until copied step 2) {
      val sample = (bytes[offset + 1].toInt() shl 8) or (bytes[offset].toInt() and 0xff)
      squares += sample.toDouble() * sample
    }
    val rms = sqrt(squares / (copied / 2))
    if (rms >= maxOf(320.0, noiseFloor * 3)) {
      audibleBytes += copied
      lastAudibleByte = length
    } else {
      noiseFloor = minOf(250.0, noiseFloor * .97 + rms * .03)
    }
    endReported = length == MAX_BYTES ||
        (audibleBytes >= MIN_AUDIBLE_BYTES && length - lastAudibleByte >= QUIET_BYTES)
    return endReported
  }

  @Synchronized
  fun finish(automatic: Boolean): ByteArray? {
    val source = pcm ?: return null
    val end = if (automatic) minOf(length, lastAudibleByte + TAIL_BYTES) else length
    if (end == 0 || (automatic && audibleBytes < MIN_AUDIBLE_BYTES)) return null
    pcm = null
    return source.copyOf(end)
  }

  private companion object {
    const val BYTES_PER_SECOND = 16_000 * 2
    const val MAX_BYTES = BYTES_PER_SECOND * 60
    const val QUIET_BYTES = BYTES_PER_SECOND * 6
    const val MIN_AUDIBLE_BYTES = BYTES_PER_SECOND / 5
    const val TAIL_BYTES = BYTES_PER_SECOND / 4
  }
}
