package com.liuchong.tunar.ui.tools

import com.liuchong.tunar.audio.ReferenceTonePlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uniffi.tunar_core.ToolTone

private class FakeTonePlayer : ReferenceTonePlayer {
    val played = mutableListOf<Double>()
    var stopCount = 0

    override fun play(frequencyHz: Double) {
        played += frequencyHz
    }

    override fun stop() {
        stopCount++
    }

    override fun close() = stop()
}

private val acoustic100 = ToolTone("acoustic_100hz", "100Hz 低频纯音", "100Hz 固定频率声学参考信号", 100.0)
private val acoustic1000 = ToolTone("acoustic_1000hz", "1kHz 声学基准音", "1000Hz 固定频率声学基准信号", 1000.0)

class ToolsViewModelTest {
    @Test
    fun `点击 100Hz 纯音播放 100Hz，再次点击停止`() {
        val player = FakeTonePlayer()
        val vm = ToolsViewModel(listOf(acoustic100), player)

        vm.toggle(acoustic100)
        assertEquals(listOf(100.0), player.played)
        assertEquals("acoustic_100hz", vm.uiState.value.playingId)

        vm.toggle(acoustic100)
        assertNull(vm.uiState.value.playingId)
        assertEquals(1, player.stopCount)
    }

    @Test
    fun `切换工具直接换频率，不先停止`() {
        val player = FakeTonePlayer()
        val vm = ToolsViewModel(listOf(acoustic100, acoustic1000), player)

        vm.toggle(acoustic100)
        vm.toggle(acoustic1000)
        assertEquals(listOf(100.0, 1000.0), player.played)
        assertEquals("acoustic_1000hz", vm.uiState.value.playingId)
        assertEquals(0, player.stopCount)
    }

    @Test
    fun `离开页面停止播放，未播放时不重复停止`() {
        val player = FakeTonePlayer()
        val vm = ToolsViewModel(listOf(acoustic100), player)

        vm.stop()
        assertEquals(0, player.stopCount)

        vm.toggle(acoustic100)
        vm.stop()
        assertNull(vm.uiState.value.playingId)
        assertEquals(1, player.stopCount)
    }
}
