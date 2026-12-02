package com.github.maplesukid.lreader.constant

import androidx.annotation.StringRes
import com.github.maplesukid.lreader.R

enum class ConfigType(@StringRes val strId: Int) {
    UNKNOWN(R.string.unknown),
    LIST(R.string.config_list),
    PLUGIN(R.string.plugin),
    REPLACE_RULE(R.string.replace_rule),
    SPEECH_RULE(R.string.speech_rule);
}