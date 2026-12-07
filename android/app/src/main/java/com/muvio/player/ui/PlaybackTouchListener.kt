package com.muvio.player.ui

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
internal class PlaybackTouchListener(
    private val view: PlayerView,
    private val window: Window?,
    private val isLocked: () -> Boolean,
    private val onLockedTap: () -> Unit,
    private val onToggleControls: () -> Unit,
    private val onPinchZoom: (zoomToFill: Boolean) -> Unit,
    private val getBaseSpeed: () -> Float,
    private val showFeedback: (String?) -> Unit,
) : View.OnTouchListener {
    private enum class Gesture { Pending, Ignored, SpeedBoost, Seek, Adjust, Pinch }

    private val audio = view.context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop
    private var gesture = Gesture.Ignored
    private var downX = 0f
    private var downY = 0f
    private var leftSide = false
    private var initialLevel = 0f
    private var maxVolume = 0
    private var seekStartPos = 0L
    private var seekDuration = 0L
    private var seekTargetPos = 0L
    private var lockedTapCandidate = false
    private var speedBoostActive = false
    private var cumulativeScale = 1f
    private var pinchHandled = false

    private val clearFeedbackRunnable = Runnable { showFeedback(null) }

    private val startSpeedBoost = Runnable {
        if (isLocked() || gesture != Gesture.Pending) return@Runnable
        val player = view.player ?: return@Runnable
        if (!player.playWhenReady) return@Runnable
        val base = getBaseSpeed()
        val boost = maxOf(2.0f, base * 1.5f).coerceAtMost(3.0f)
        gesture = Gesture.SpeedBoost
        speedBoostActive = true
        cancelDetector()
        player.playbackParameters = PlaybackParameters(boost)
        view.removeCallbacks(clearFeedbackRunnable)
        val label = if (boost % 1.0f == 0f) "${boost.toInt()}x" else "%.1fx".format(boost)
        showFeedback("$label 倍速播放")
    }

    private val scaleDetector = ScaleGestureDetector(
        view.context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                if (isLocked()) return false
                view.removeCallbacks(startSpeedBoost)
                restoreSpeedIfNeeded()
                gesture = Gesture.Pinch
                cumulativeScale = 1f
                pinchHandled = false
                cancelDetector()
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (isLocked() || pinchHandled) return true
                cumulativeScale *= detector.scaleFactor
                if (cumulativeScale > 1.12f) {
                    pinchHandled = true
                    onPinchZoom(true)
                    flashFeedback("画面铺满")
                } else if (cumulativeScale < 0.88f) {
                    pinchHandled = true
                    onPinchZoom(false)
                    flashFeedback("适应屏幕")
                }
                return true
            }
        }
    )

    private val detector = GestureDetector(
        view.context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isLocked()) {
                    onLockedTap()
                    return true
                }
                onToggleControls()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isLocked()) {
                    onLockedTap()
                    return true
                }
                val player = view.player ?: return true
                val width = view.width.coerceAtLeast(1).toFloat()
                val ratio = e.x / width
                if (ratio < 0.30f || ratio > 0.70f) {
                    if (player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
                        val delta = if (ratio < 0.30f) -10_000L else 10_000L
                        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                        val next = (player.currentPosition + delta).let { pos ->
                            if (dur != null) pos.coerceIn(0L, dur) else pos.coerceAtLeast(0L)
                        }
                        player.seekTo(next)
                        flashFeedback(if (delta < 0L) "快退 10 秒" else "快进 10 秒")
                    }
                } else {
                    if (player.isPlaying) {
                        player.pause()
                        flashFeedback("已暂停")
                    } else {
                        if (player.playbackState == Player.STATE_ENDED) {
                            player.seekTo(0L)
                        }
                        player.play()
                        flashFeedback("继续播放")
                    }
                }
                return true
            }
        }
    )

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        if (isLocked()) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancel()
                    downX = event.x
                    downY = event.y
                    lockedTapCandidate = true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                        lockedTapCandidate = false
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (lockedTapCandidate) onLockedTap()
                    lockedTapCandidate = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    lockedTapCandidate = false
                }
            }
            return true
        }

        scaleDetector.onTouchEvent(event)
        if (gesture == Gesture.Pinch || scaleDetector.isInProgress) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                gesture = Gesture.Ignored
                pinchHandled = false
            }
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancel()
                downX = event.x
                downY = event.y
                leftSide = downX < view.width / 2f
                gesture = Gesture.Pending
                view.postDelayed(startSpeedBoost, ViewConfiguration.getLongPressTimeout().toLong())
                detector.onTouchEvent(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = downY - event.y
                if (gesture == Gesture.Pending && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    view.removeCallbacks(startSpeedBoost)
                    cancelDetector()
                    if (abs(dx) > abs(dy)) {
                        gesture = if (beginHorizontalSeek()) Gesture.Seek else Gesture.Ignored
                    } else {
                        gesture = if (beginAdjustment()) Gesture.Adjust else Gesture.Ignored
                    }
                }
                when (gesture) {
                    Gesture.Seek -> updateHorizontalSeek(dx)
                    Gesture.Adjust -> adjustLevel(dy)
                    Gesture.Pending -> detector.onTouchEvent(event)
                    else -> Unit
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                view.removeCallbacks(startSpeedBoost)
                restoreSpeedIfNeeded()
                if (gesture == Gesture.Seek || gesture == Gesture.Adjust) {
                    showFeedback(null)
                }
                gesture = Gesture.Pinch
                cancelDetector()
                return true
            }
            MotionEvent.ACTION_UP -> {
                view.removeCallbacks(startSpeedBoost)
                when (gesture) {
                    Gesture.Seek -> {
                        view.player?.seekTo(seekTargetPos)
                        showFeedback(null)
                    }
                    Gesture.Adjust -> showFeedback(null)
                    Gesture.SpeedBoost -> {
                        restoreSpeedIfNeeded()
                        showFeedback(null)
                    }
                    Gesture.Pending -> detector.onTouchEvent(event)
                    else -> Unit
                }
                gesture = Gesture.Ignored
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancel()
                return true
            }
        }
        return true
    }

    fun cancel() {
        view.removeCallbacks(startSpeedBoost)
        view.removeCallbacks(clearFeedbackRunnable)
        restoreSpeedIfNeeded()
        gesture = Gesture.Ignored
        lockedTapCandidate = false
        pinchHandled = false
        showFeedback(null)
    }

    private fun restoreSpeedIfNeeded() {
        if (!speedBoostActive) return
        speedBoostActive = false
        view.player?.playbackParameters = PlaybackParameters(getBaseSpeed())
    }

    private fun flashFeedback(message: String) {
        view.removeCallbacks(clearFeedbackRunnable)
        showFeedback(message)
        view.postDelayed(clearFeedbackRunnable, 900L)
    }

    private fun cancelDetector() {
        val now = android.os.SystemClock.uptimeMillis()
        val cancelEvent = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0)
        detector.onTouchEvent(cancelEvent)
        cancelEvent.recycle()
    }

    private fun beginHorizontalSeek(): Boolean {
        val player = view.player ?: return false
        if (!player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return false
        val dur = player.duration
        if (dur == C.TIME_UNSET || dur <= 0L) return false
        seekStartPos = player.currentPosition.coerceIn(0L, dur)
        seekDuration = dur
        seekTargetPos = seekStartPos
        return true
    }

    private fun updateHorizontalSeek(dx: Float) {
        val width = view.width.coerceAtLeast(1).toFloat()
        val spanMs = minOf(seekDuration, 120_000L).coerceAtLeast(15_000L)
        val deltaMs = ((dx / width) * spanMs).toLong()
        seekTargetPos = (seekStartPos + deltaMs).coerceIn(0L, seekDuration)
        val diffSec = ((seekTargetPos - seekStartPos) / 1000L)
        val sign = if (diffSec >= 0L) "+${diffSec}s" else "${diffSec}s"
        view.removeCallbacks(clearFeedbackRunnable)
        showFeedback("${formatTime(seekTargetPos)} / ${formatTime(seekDuration)}  ($sign)")
    }

    private fun beginAdjustment(): Boolean {
        if (leftSide) {
            val attributes = window?.attributes ?: return false
            initialLevel = attributes.screenBrightness.takeIf { it >= 0f }
                ?: Settings.System.getInt(view.context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
        } else {
            maxVolume = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (maxVolume == 0 || audio.isVolumeFixed) return false
            initialLevel = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume
        }
        return true
    }

    private fun adjustLevel(vertical: Float) {
        val level = (initialLevel + vertical / (view.height * 0.75f).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val percent = if (leftSide) {
            window?.let { it.attributes = it.attributes.apply { screenBrightness = level.coerceAtLeast(0.01f) } }
            (level * 100).roundToInt()
        } else {
            val volume = (level * maxVolume).roundToInt()
            if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) != volume) {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
            }
            (volume * 100f / maxVolume).roundToInt()
        }
        view.removeCallbacks(clearFeedbackRunnable)
        showFeedback(if (leftSide) "亮度 $percent%" else "音量 $percent%")
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }
}
