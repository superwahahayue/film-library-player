package com.muvio.player.ui

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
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

internal sealed interface GestureHud {
    data class Brightness(val percent: Int) : GestureHud
    data class Volume(val percent: Int) : GestureHud
    data class SpeedBoost(val label: String) : GestureHud
    data class DoubleTapSeek(val forward: Boolean, val seconds: Int = 10) : GestureHud
    data class DragSeek(val targetMs: Long, val durationMs: Long, val deltaSec: Long) : GestureHud
    data class Message(val text: String) : GestureHud
}

@OptIn(UnstableApi::class)
internal class PlaybackTouchListener(
    private val view: PlayerView,
    private val window: Window?,
    private val isLocked: () -> Boolean,
    private val onLockedTap: () -> Unit,
    private val onToggleControls: () -> Unit,
    private val onPinchZoom: (zoomToFill: Boolean) -> Unit,
    private val getBaseSpeed: () -> Float,
    private val showHud: (GestureHud?) -> Unit,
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

    private val clearFeedbackRunnable = Runnable { showHud(null) }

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
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        view.removeCallbacks(clearFeedbackRunnable)
        val label = if (boost % 1.0f == 0f) "${boost.toInt()}x" else "%.1fx".format(boost)
        showHud(GestureHud.SpeedBoost(label))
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
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    flashHud(GestureHud.Message("画面铺满"))
                } else if (cumulativeScale < 0.88f) {
                    pinchHandled = true
                    onPinchZoom(false)
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    flashHud(GestureHud.Message("适应屏幕"))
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
                        val forward = ratio > 0.70f
                        val delta = if (forward) 10_000L else -10_000L
                        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                        val next = (player.currentPosition + delta).let { pos ->
                            if (dur != null) pos.coerceIn(0L, dur) else pos.coerceAtLeast(0L)
                        }
                        player.seekTo(next)
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        flashHud(GestureHud.DoubleTapSeek(forward = forward, seconds = 10))
                    }
                } else {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    if (player.isPlaying) {
                        player.pause()
                        flashHud(GestureHud.Message("已暂停"))
                    } else {
                        if (player.playbackState == Player.STATE_ENDED) {
                            player.seekTo(0L)
                        }
                        player.play()
                        flashHud(GestureHud.Message("继续播放"))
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
                    showHud(null)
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
                        showHud(null)
                    }
                    Gesture.Adjust -> showHud(null)
                    Gesture.SpeedBoost -> {
                        restoreSpeedIfNeeded()
                        showHud(null)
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
        showHud(null)
    }

    private fun restoreSpeedIfNeeded() {
        if (!speedBoostActive) return
        speedBoostActive = false
        view.player?.playbackParameters = PlaybackParameters(getBaseSpeed())
    }

    private fun flashHud(hud: GestureHud) {
        view.removeCallbacks(clearFeedbackRunnable)
        showHud(hud)
        view.postDelayed(clearFeedbackRunnable, 850L)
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
        view.removeCallbacks(clearFeedbackRunnable)
        showHud(GestureHud.DragSeek(targetMs = seekTargetPos, durationMs = seekDuration, deltaSec = diffSec))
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
        showHud(if (leftSide) GestureHud.Brightness(percent) else GestureHud.Volume(percent))
    }
}
