package com.muvio.player.ui

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
internal class PlaybackTouchListener(
    private val view: PlayerView,
    private val window: Window?,
    private val showFeedback: (String?) -> Unit,
) : View.OnTouchListener {
    private enum class Gesture { Pending, Ignored, Seek, Adjust }

    private val audio = view.context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop
    private var gesture = Gesture.Ignored
    private var downX = 0f
    private var downY = 0f
    private var leftSide = false
    private var initialLevel = 0f
    private var maxVolume = 0
    private var targetPosition = 0L

    private val repeatSeek = object : Runnable {
        override fun run() {
            val player = view.player ?: return
            if (!player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return
            val duration = player.duration
            if (duration == C.TIME_UNSET || duration <= 0L) return

            if (gesture == Gesture.Pending) {
                targetPosition = player.currentPosition
                startGesture(Gesture.Seek)
            }
            val step = if (leftSide) -5_000L else 5_000L
            val next = (targetPosition + step).coerceIn(0L, duration)
            if (next != targetPosition) player.seekTo(next)
            targetPosition = next
            showFeedback(if (leftSide) "快退" else "快进")
            if (next in 1L until duration) view.postDelayed(this, 750L)
        }
    }

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancel()
                downX = event.x
                downY = event.y
                leftSide = downX < view.width / 2f
                gesture = Gesture.Pending
                view.postDelayed(repeatSeek, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val vertical = downY - event.y
                val horizontal = abs(event.x - downX)
                if (gesture == Gesture.Pending && (abs(vertical) > touchSlop || horizontal > touchSlop)) {
                    view.removeCallbacks(repeatSeek)
                    gesture = Gesture.Ignored
                    if (abs(vertical) > horizontal && beginAdjustment()) startGesture(Gesture.Adjust)
                }
                if (gesture == Gesture.Adjust) adjustLevel(vertical)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val consume = gesture == Gesture.Seek || gesture == Gesture.Adjust
                if (consume) cancel()
                view.removeCallbacks(repeatSeek)
                gesture = Gesture.Ignored
                return consume
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val consume = gesture == Gesture.Seek || gesture == Gesture.Adjust
                cancel()
                return consume
            }
        }
        return gesture == Gesture.Seek || gesture == Gesture.Adjust
    }

    fun cancel() {
        view.removeCallbacks(repeatSeek)
        gesture = Gesture.Ignored
        showFeedback(null)
    }

    private fun startGesture(next: Gesture) {
        // Clear PlayerView's pending click so releasing a gesture does not toggle controls.
        val now = android.os.SystemClock.uptimeMillis()
        val cancelEvent = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0)
        view.onTouchEvent(cancelEvent)
        cancelEvent.recycle()
        gesture = next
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
        showFeedback(if (leftSide) "亮度 $percent%" else "音量 $percent%")
    }
}
