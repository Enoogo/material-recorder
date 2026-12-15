/*
 * Copyright 2026 Enoogo
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.enoogo.materialrecorder.app.tile

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.enoogo.materialrecorder.ARApplication
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.app.RecordingService
import com.enoogo.materialrecorder.app.TransparentRecordingActivity
import com.enoogo.materialrecorder.v2.audio.AudioRecordingService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Quick Settings tile: one tap starts a recording, the next tap stops it.
 *
 * Starting needs an Activity. Both recording services run as microphone foreground services, and
 * from Android 14 on a microphone foreground service may only be started while the app is in a
 * state that grants while-in-use access - which a tap on a tile, with the shade covering the
 * screen, does not provide. [TransparentRecordingActivity] is the app's existing answer to that
 * (the home screen widget starts through it as well): it is a zero pixel Activity that is
 * resumed for the fraction of a second the service needs, and it also owns the two permission
 * prompts a first run can require - the microphone permission and the system audio consent.
 *
 * Stopping needs no Activity: the service is already running, and a queued start command on an
 * already started service is not subject to background start restrictions.
 *
 * The recording itself is created by the very same service code the app uses, so every setting
 * from the app (format, sample rate, bitrate, channels, source, naming, storage folder) applies
 * unchanged.
 */
class RecordTileService : TileService() {

	private var listenScope: CoroutineScope? = null

	override fun onStartListening() {
		super.onStartListening()
		updateTile()
		// Keep the icon honest while the panel is open, e.g. when the recording is stopped from
		// the notification or a new one is started from the app behind the shade.
		listenScope?.cancel()
		listenScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob()).also { scope ->
			scope.launch {
				RecordingTileState.isActive.collect { updateTile() }
			}
		}
	}

	override fun onStopListening() {
		listenScope?.cancel()
		listenScope = null
		super.onStopListening()
	}

	override fun onClick() {
		super.onClick()
		if (RecordingTileState.isActive.value) {
			stopRecording()
		} else {
			startRecording()
		}
		updateTile()
	}

	private fun startRecording() {
		val intent = Intent(this, TransparentRecordingActivity::class.java).apply {
			// A task of its own, so a tap does not drag the last opened screen of the app to the
			// front, and a fresh instance every time, so a stale one waiting for a permission
			// answer cannot swallow the tap.
			flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
		}
		try {
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
				val pendingIntent = PendingIntent.getActivity(
					this,
					REQUEST_START_RECORDING,
					intent,
					PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
				)
				startActivityAndCollapse(pendingIntent)
			} else {
				@Suppress("DEPRECATION")
				startActivityAndCollapse(intent)
			}
		} catch (e: Exception) {
			// Practically only an ActivityNotFoundException on a heavily modified ROM.
			Timber.e(e, "Unable to start the recording activity from the tile")
			Toast.makeText(this, R.string.error_failed_to_start_recording, Toast.LENGTH_LONG).show()
		}
	}

	private fun stopRecording() {
		try {
			if (isAppV2()) {
				AudioRecordingService.stopService(applicationContext)
			} else {
				RecordingService.stopService(applicationContext)
			}
		} catch (e: Exception) {
			// The service is gone (or the system refused the command), so there is nothing left
			// to stop and the tile must not stay stuck on "stop".
			Timber.e(e, "Unable to stop the recording from the tile")
		} finally {
			// Optimistic, so the tile flips instantly; the service confirms it right after the
			// file has been finalized.
			RecordingTileState.setActive(false)
		}
	}

	private fun isAppV2(): Boolean = try {
		ARApplication.injector.providePrefs(applicationContext).isAppV2
	} catch (e: IllegalStateException) {
		Timber.e(e, "Unable to read the recorder implementation setting")
		true
	}

	private fun updateTile() {
		val tile = qsTile ?: return
		val active = RecordingTileState.isActive.value
		tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
		tile.icon = Icon.createWithResource(
			this,
			if (active) R.drawable.ic_tile_stop else R.drawable.ic_tile_rec
		)
		// Tile.setLabel and Tile.setSubtitle only exist from Android 10 on; before that the
		// label comes from the service's manifest declaration.
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			tile.label = getString(if (active) R.string.tile_label_stop else R.string.tile_label_record)
			tile.subtitle = getString(
				if (active) R.string.tile_subtitle_recording else R.string.tile_subtitle_idle
			)
		}
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
			tile.stateDescription = getString(
				if (active) R.string.tile_state_description_recording
				else R.string.tile_state_description_idle
			)
		}
		tile.updateTile()
	}

	private companion object {
		private const val REQUEST_START_RECORDING = 21
	}
}
