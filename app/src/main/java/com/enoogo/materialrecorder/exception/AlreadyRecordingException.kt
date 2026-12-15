package com.enoogo.materialrecorder.exception

class AlreadyRecordingException: AppException() {
    override fun getType(): Int {
        return ALREADY_RECORDING
    }
}