/* Copyright 2026 soe1hom-arch; SPDX-License-Identifier: Apache-2.0 */
package com.soniclab.player

/** Shared controls for the optional mastering dynamics stage. */
object AudioMasteringBridge {
    val processor = MasteringDynamicsAudioProcessor()
    var enabled: Boolean
        get() = processor.enabled
        set(value) { processor.enabled = value }
    var thresholdDb: Float
        get() = processor.thresholdDb
        set(value) { processor.thresholdDb = value.coerceIn(-48f, 0f) }
    var ratio: Float
        get() = processor.ratio
        set(value) { processor.ratio = value.coerceIn(1f, 12f) }
    var attackMs: Float
        get() = processor.attackMs
        set(value) { processor.attackMs = value.coerceIn(1f, 100f) }
    var releaseMs: Float
        get() = processor.releaseMs
        set(value) { processor.releaseMs = value.coerceIn(10f, 1000f) }
    var kneeDb: Float
        get() = processor.kneeDb
        set(value) { processor.kneeDb = value.coerceIn(0f, 18f) }
    var makeupDb: Float
        get() = processor.makeupDb
        set(value) { processor.makeupDb = value.coerceIn(-12f, 12f) }
    var mix: Float
        get() = processor.mix
        set(value) { processor.mix = value.coerceIn(0f, 1f) }
    val gainReductionDb: Float get() = processor.gainReductionDb
}
