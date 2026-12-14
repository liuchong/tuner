package com.liuchong.tunar.commercial

import java.util.Locale

/** 应用语言偏好（支持跟随系统、简体中文、英文运行时切换）。 */
enum class AppLanguage(val tag: String) {
    SYSTEM("system"),
    ZH_CN("zh-CN"),
    EN("en");

    fun resolvesToEnglish(systemLocale: Locale = Locale.getDefault()): Boolean = when (this) {
        SYSTEM -> !systemLocale.language.equals("zh", ignoreCase = true)
        ZH_CN -> false
        EN -> true
    }

    companion object {
        fun fromTag(tag: String?): AppLanguage =
            entries.firstOrNull { it.tag == tag } ?: SYSTEM
    }
}

/** 商业化、Pro 门控、节拍预设与音程参考的中英双语词表。 */
object CommercialStrings {
    fun text(en: Boolean, zh: String, enText: String): String = if (en) enText else zh

    fun languageLabel(language: AppLanguage, en: Boolean): String = when (language) {
        AppLanguage.SYSTEM -> text(en, "跟随系统", "System Default")
        AppLanguage.ZH_CN -> "简体中文"
        AppLanguage.EN -> "English"
    }

    fun formatRemainingTrial(seconds: ULong, en: Boolean): String {
        val total = seconds.toLong().coerceAtLeast(0L)
        val hours = total / 3600L
        val mins = (total % 3600L) / 60L
        return if (en) {
            "24h Pro Trial · ${hours}h ${mins}m left"
        } else {
            "Pro 试用中 · 剩余 ${hours} 小时 ${mins} 分钟"
        }
    }
}
