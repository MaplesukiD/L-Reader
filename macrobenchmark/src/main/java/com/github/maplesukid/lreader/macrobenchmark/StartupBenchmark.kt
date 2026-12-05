package com.github.maplesukid.lreader.macrobenchmark

import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 冷启动宏基准：只统计"点图标 → 书架可交互"。本地单测跑不了，
 * 真机/CI 执行：./gradlew :macrobenchmark:connectedCheck -Pandroid.testInstrumentationRunnerArguments.class=...StartupBenchmark
 *
 * 目标：冷启动 <800ms（P8.6）。当前值先跑出来再写进这里当基线。
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun startupCold() = benchmarkRule.measureRepeated(
        packageName = "com.github.maplesukid.lreader",
        metrics = listOf(StartupTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.COLD,
    ) {
        pressHome()
        // 第一帧即算启动完成；书架内容出现时间看 trace 里的帧时间
        startActivityAndWait()
    }
}
