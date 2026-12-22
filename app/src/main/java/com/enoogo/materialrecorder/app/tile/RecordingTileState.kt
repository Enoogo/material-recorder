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
import kotlinx.coroutines.flow.asStateFlow

/** Live process state, shared with the foreground service. Buffered audio never survives a process exit. */
object RecordingTileState {
    data class Status(val active: Boolean = false, val preRecording: Boolean = false) {
        val buffering get() = preRecording && !active
    }

    private val current = MutableStateFlow(Status())
    val status = current.asStateFlow()

    fun publish(active: Boolean, preRecording: Boolean) {
        current.value = Status(active, preRecording)
    }

    // Legacy service entry point.
    fun setActive(active: Boolean) = publish(active, preRecording = false)
}
