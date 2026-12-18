package com.enoogo.materialrecorder.v2.data.model

/** The stored value is independent of enum order, obfuscation and display language. */
enum class WaveformMode(val key: String) {
    CLASSIC("classic"), DETAILED("detailed"), SINGLE("single");

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: CLASSIC
    }
}
