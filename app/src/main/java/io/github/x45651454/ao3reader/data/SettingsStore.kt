package io.github.x45651454.ao3reader.data

import android.content.Context

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class SearchMode(val label: String) { NATIVE("原生"), WEB("内置网页"), BROWSER("系统浏览器") }

/** 界面偏好的落盘处。跟收藏/历史那些业务数据分开，不进 library.db。 */
class SettingsStore(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var searchMode: SearchMode
        get() = SearchMode.entries.firstOrNull { it.name == prefs.getString("search_mode", null) }
            ?: SearchMode.WEB
        set(value) { prefs.edit().putString("search_mode", value.name).apply() }

    var themeMode: ThemeMode
        get() = ThemeMode.entries.firstOrNull { it.name == prefs.getString(KEY_THEME, null) }
            ?: ThemeMode.SYSTEM
        set(value) {
            prefs.edit().putString(KEY_THEME, value.name).apply()
        }

    /**
     * 五个分级的独立可见性开关，默认全部显示，老用户无感知。
     * 迁移链：v1.1 的 show_nsfw 开关（关 → 隐藏 Explicit/Mature）→ v1.2 的
     * max_rating 上限档（MATURE/TEEN/GENERAL 依次多关一档）+ hide_unrated →
     * 本版的五个独立开关。读取时若新键缺失且旧键存在，一次性折算写入新键。
     */
    var ratingVisibility: Rating.Visibility
        get() {
            if (prefs.contains(KEY_VIS_EXPLICIT)) return readVisibility()
            var v = Rating.Visibility()
            if (prefs.contains(KEY_SHOW_NSFW) && !prefs.getBoolean(KEY_SHOW_NSFW, true)) {
                v = v.copy(explicit = false, mature = false)
            }
            when (prefs.getString(KEY_MAX_RATING, null)) {
                "MATURE" -> v = v.copy(explicit = false)
                "TEEN" -> v = v.copy(explicit = false, mature = false)
                "GENERAL" -> v = v.copy(explicit = false, mature = false, teen = false)
            }
            if (prefs.getBoolean(KEY_HIDE_UNRATED, false)) v = v.copy(notRated = false)
            ratingVisibility = v
            return v
        }
        set(value) {
            prefs.edit()
                .putBoolean(KEY_VIS_EXPLICIT, value.explicit)
                .putBoolean(KEY_VIS_MATURE, value.mature)
                .putBoolean(KEY_VIS_TEEN, value.teen)
                .putBoolean(KEY_VIS_GENERAL, value.general)
                .putBoolean(KEY_VIS_NOT_RATED, value.notRated)
                .apply()
        }

    private fun readVisibility() = Rating.Visibility(
        explicit = prefs.getBoolean(KEY_VIS_EXPLICIT, true),
        mature = prefs.getBoolean(KEY_VIS_MATURE, true),
        teen = prefs.getBoolean(KEY_VIS_TEEN, true),
        general = prefs.getBoolean(KEY_VIS_GENERAL, true),
        notRated = prefs.getBoolean(KEY_VIS_NOT_RATED, true),
    )

    private companion object {
        const val KEY_THEME = "theme_mode"
        const val KEY_SHOW_NSFW = "show_nsfw"
        const val KEY_MAX_RATING = "max_rating"
        const val KEY_HIDE_UNRATED = "hide_unrated"
        const val KEY_VIS_EXPLICIT = "vis_explicit"
        const val KEY_VIS_MATURE = "vis_mature"
        const val KEY_VIS_TEEN = "vis_teen"
        const val KEY_VIS_GENERAL = "vis_general"
        const val KEY_VIS_NOT_RATED = "vis_not_rated"
    }
}
