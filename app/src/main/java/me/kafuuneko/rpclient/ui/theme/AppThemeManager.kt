package me.kafuuneko.rpclient.ui.theme

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.model.AppThemeMode
import me.kafuuneko.rpclient.model.AppThemePalette

/**
 * 应用配色主题管理器。
 *
 * - 统一读写轻量主题偏好，避免 Compose 或 Activity 直接访问 [me.kafuuneko.rpclient.libs.AppModel]。
 * - 通过进程级状态流让当前活动页面即时响应主题切换。
 */
class AppThemeManager {
    private val mThemeModeFlow = MutableStateFlow(readThemeMode())

    private val mPaletteFlow =
        MutableStateFlow(AppThemePalette.fromPersistedValue(AppModel.themePalette))

    private val mReaderFontSizeFlow =
        MutableStateFlow(AppModel.readerFontSizeSp.coerceIn(MIN_READER_FONT_SP, MAX_READER_FONT_SP))

    /** 当前配色与主题模式分别观察，保留旧设置入口兼容性。 */
    val paletteFlow = mPaletteFlow.asStateFlow()

    /** 当前阅读正文字号，供页面宿主合成正文样式。 */
    val readerFontSizeFlow = mReaderFontSizeFlow.asStateFlow()

    /** 保存配色并立即通知所有已打开页面。 */
    fun setPalette(palette: AppThemePalette) {
        AppModel.themePalette = palette.persistedValue
        mPaletteFlow.value = palette
    }

    /** 持久化新的阅读正文字号，并通知当前活动页面立即刷新正文排版。 */
    fun setReaderFontSize(sizeSp: Int) {
        val clamped = sizeSp.coerceIn(MIN_READER_FONT_SP, MAX_READER_FONT_SP)
        AppModel.readerFontSizeSp = clamped
        mReaderFontSizeFlow.value = clamped
    }

    /** 当前生效的主题选择，供页面宿主与设置状态观察。 */
    val themeModeFlow = mThemeModeFlow.asStateFlow()

    /** 持久化新的主题选择，并通知当前活动页面刷新配色。 */
    fun setThemeMode(themeMode: AppThemeMode) {
        AppModel.themeMode = themeMode.persistedValue
        mThemeModeFlow.value = themeMode
    }

    /** 读取持久化主题；旧版本未知值回退为跟随系统。 */
    private fun readThemeMode(): AppThemeMode {
        return AppThemeMode.fromPersistedValue(AppModel.themeMode)
    }

    private companion object {
        /** 阅读正文字号下限，保证小字号仍可辨认。 */
        const val MIN_READER_FONT_SP = 12

        /** 阅读正文字号上限，避免超大字号撑破气泡布局。 */
        const val MAX_READER_FONT_SP = 32
    }
}
