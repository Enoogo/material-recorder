package com.enoogo.materialrecorder.v2.audio

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocationTagTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun locationSurvivesDescriptionEdits() {
        val file = files.newFile("location.wav")
        file.writeBytes(createWavHeader(16000, 16036, 8000, 1, 16000) + ByteArray(16000))
        file.writeTags("sample", description = "note", address = "上海市")
        assertEquals("上海市", file.readRecordingAddress())
        assertEquals("note", file.readDescription())
        file.writeCommentTag("")
        assertEquals("上海市", file.readRecordingAddress())
        assertEquals("", file.readDescription())
    }
}
