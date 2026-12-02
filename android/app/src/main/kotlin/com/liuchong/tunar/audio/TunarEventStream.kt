package com.liuchong.tunar.audio

import kotlinx.coroutines.flow.StateFlow
import uniffi.tunar_core.AnalysisFrame
import uniffi.tunar_core.TunarConfig

/**
 * 调音事件流（采集共享层）：调音面板与乐器面板共用同一引擎/采集。
 * acquire/release 引用计数启停采集（面板切换时最后一个释放者停止）。
 */
interface TunarEventStream {
    /** 最新呈现分析帧（供主调音/乐器页，含断音保持呈现）。 */
    val events: StateFlow<AnalysisFrame?>

    /** 原始实时分析帧（不受断音保持锁存，供专业频谱页实时刷新）。 */
    val rawEvents: StateFlow<AnalysisFrame?> get() = events

    /** 采集是否运行中。 */
    val running: StateFlow<Boolean>

    /** 当前引擎配置（唱名体系/调式/A4）。 */
    val config: StateFlow<TunarConfig>

    /** 获取采集（引用计数 +1；首个获取者启动引擎与采集线程）。 */
    fun acquire()

    /** 释放采集（引用计数 -1；归零时停止）。 */
    fun release()
}
