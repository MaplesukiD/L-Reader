package com.github.maplesukid.lreader

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.github.maplesukid.common.utils.FileUtils
import com.github.maplesukid.lreader.utils.sysConfiguration
import java.io.File
import java.util.*

fun Locale.toCode():String = "${language}-${country}"

@Suppress("DEPRECATION")
object AppLocale {
    val localeMap by lazy {
        linkedMapOf<String, Locale>().apply {
            BuildConfig.TRANSLATION_ARRAY.sorted().forEach {
                this[it] = Locale.forLanguageTag(it)
            }
        }
    }

    fun getLocaleCodeFromFile(context: Context): String {
        kotlin.runCatching {
            val file = File(context.filesDir.absolutePath + "/application_locale")
            return file.readText()
        }
        return ""
    }

    fun saveLocaleCodeToFile(context: Context, lang: String) {
        val file = File(context.filesDir.absolutePath + "/application_locale")
        FileUtils.saveFile(file, lang.toByteArray())
    }

    /**
     * 应用语言。
     *
     * 只有用户显式保存过语言时才钉死；没有保存值就交回系统：
     * 显式 setApplicationLocales(系统语言) 会让 App 在系统切换语言后不跟随，
     * 直到冷启动重算。
     */
    fun setLocale(context: Context, locale: Locale = getLocaleFromFile(context)) {
        val saved = getLocaleCodeFromFile(context)
        val resources = context.resources
        val metrics = resources.displayMetrics
        val configuration = resources.configuration
        val newLocale = if (saved.isEmpty()) getSystemLocale() else locale
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            configuration.setLocale(newLocale)
            val localeList = LocaleList(newLocale)
            LocaleList.setDefault(localeList)
            configuration.setLocales(localeList)
        } else {
            Locale.setDefault(newLocale)
            configuration.setLocale(newLocale)
        }
        resources.updateConfiguration(configuration, metrics)
        AppCompatDelegate.setApplicationLocales(
            if (saved.isEmpty()) LocaleListCompat.getEmptyLocaleList()
            else LocaleListCompat.forLanguageTags(saved)
        )
    }

    /**
     * 当前系统语言
     */
    @SuppressLint("ObsoleteSdkInt")
    private fun getSystemLocale(): Locale {
        val locale: Locale
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) { //7.0有多语言设置获取顶部的语言
            locale = sysConfiguration.locales.get(0)
        } else {
            @Suppress("DEPRECATION")
            locale = sysConfiguration.locale
        }
        return locale
    }

    /**
     * 当前App语言
     */
    @SuppressLint("ObsoleteSdkInt")
    fun current(context: Context): Locale {
        val locale: Locale
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            locale = context.resources.configuration.locales[0]
        } else {
            @Suppress("DEPRECATION")
            locale = context.resources.configuration.locale
        }
        return locale
    }


    /**
     * 当前设置语言
     */
    fun getLocaleFromFile(context: Context): Locale {
        return localeMap[getLocaleCodeFromFile(context)] ?: getSystemLocale()
    }

    /**
     * 判断App语言和设置语言是否相同
     */
    fun isSameWithSetting(context: Context): Boolean {
        val locale = current(context)
        val language = locale.language
        val country = locale.country
        val pfLocale = getLocaleFromFile(context)
        val pfLanguage = pfLocale.language
        val pfCountry = pfLocale.country
        return language == pfLanguage && country == pfCountry
    }

}