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

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process wide "a recording is running" flag.
 *
 * The Quick Settings tile lives in the same process as both recording services
 * ([com.enoogo.materialrecorder.v2.audio.AudioRecordingService] and the legacy
 * [com.enoogo.materialrecorder.app.RecordingService]) and has no way to bind to them without
 * paying for a connection on every panel open. Instead the services publish their state here:
 * the tile reads it in the click handler to decide between start and stop, and observes
 * [isActive] while the panel is open to keep its icon in sync - including recordings that were
 * started from the app itself.
 *
 * The flag is intentionally not persisted: it describes a live recording, and a recording
 * cannot outlive the process that hosts it.
 */
object RecordingTileState {

	/** Whether a recording session (running or paused) is currently active. */
	private val mutableActive = MutableStateFlow(false)

	val isActive: StateFlow<Boolean> = mutableActive.asStateFlow()

	/** Publishes the state of a recording session. Safe to call from any thread. */
	fun setActive(active: Boolean) {
		if (mutableActive.value != active) {
			mutableActive.value = active
		}
	}
}
