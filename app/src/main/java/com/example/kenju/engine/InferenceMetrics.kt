package com.example.kenju.engine

/**
 * Performance metrics for a single inference run.
 */
data class InferenceMetrics(
    val ttftMs: Long = 0L,
    val tps: Double = 0.0,
    val totalTokens: Int = 0,
    val totalTimeMs: Long = 0L
)
