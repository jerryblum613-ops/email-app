package com.jerryblum.mail.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Run on the phone, signed in, with the screen unlocked:
 *   ./gradlew :benchmark:connectedBenchmarkAndroidTest
 *
 * Goals: timeToFullDisplayMs under 1000, and frameOverrunMs at P99 below 0 at 120 Hz.
 */
@RunWith(AndroidJUnit4::class)
class SpeedTest {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun coldStart() = rule.measureRepeated(
        PACKAGE, listOf(StartupTimingMetric()), CompilationMode.Partial(), StartupMode.COLD, iterations = 10,
        setupBlock = { pressHome() },
    ) { startActivityAndWait() }

    @Test fun scroll() = rule.measureRepeated(
        PACKAGE, listOf(FrameTimingMetric()), CompilationMode.Partial(), StartupMode.WARM, iterations = 5,
        setupBlock = { pressHome(); startActivityAndWait() },
    ) {
        val list = device.wait(Until.findObject(By.scrollable(true)), 5_000) ?: error("Sign in to the app first")
        list.setGestureMargin(device.displayWidth / 5)
        repeat(4) { list.fling(Direction.DOWN); device.waitForIdle() }
        repeat(4) { list.fling(Direction.UP); device.waitForIdle() }
    }

    private companion object { const val PACKAGE = "com.jerryblum.mail" }
}
