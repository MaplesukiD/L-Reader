package com.github.maplesukid.lreader.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Baseline Profile 生成器：只统计"点图标 → 书架可交互"的启动路径。
 *
 * 真机/CI 跑（用插件的生成任务），产物落到
 * src/main/generated/baselineProfiles，随 app 包发布；
 * 本地单测与门禁不进这个模块。
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun startup() = rule.collect(
        packageName = "com.github.maplesukid.lreader",
        includeInStartupProfile = true,
    ) {
        pressHome()
        // 第一帧即算启动完成；书架内容出现时间看 trace 里的帧时间
        startActivityAndWait()
    }
}
