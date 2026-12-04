package me.kafuuneko.rpclient.feature.promptpreset.presentation

import me.kafuuneko.rpclient.feature.promptpreset.model.PromptPresetCategory
import me.kafuuneko.rpclient.feature.promptpreset.model.PromptPresetScope
import me.kafuuneko.rpclient.libs.prompt.preset.PromptType

/** Prompt 预设页的用户意图。 */
sealed class PromptPresetUiIntent {
    data class Init(val presetId: Long) : PromptPresetUiIntent()

    data object Retry : PromptPresetUiIntent()
    data object CopyTemplate : PromptPresetUiIntent()
    data class ChangeCopyName(val value: String) : PromptPresetUiIntent()
    data object ConfirmCopy : PromptPresetUiIntent()
    data object ConfirmDiscard : PromptPresetUiIntent()

    data object Back : PromptPresetUiIntent()

    data class SelectScope(val scope: PromptPresetScope) : PromptPresetUiIntent()

    data object ToggleOnlyCustomized : PromptPresetUiIntent()

    data object ClearFilters : PromptPresetUiIntent()

    data object ToggleExpandAll : PromptPresetUiIntent()

    data object ToggleEntriesExpanded : PromptPresetUiIntent()

    /** 切换一条导入预设条目的启用开关，开关后重算主提示词与历史后指令。 */
    data class TogglePresetEntry(val orderIndex: Int) : PromptPresetUiIntent()

    data class ToggleCategory(val category: PromptPresetCategory) : PromptPresetUiIntent()

    data class EditPromptClick(val type: PromptType) : PromptPresetUiIntent()

    data class ChangePromptDraft(val value: String) : PromptPresetUiIntent()

    data object CopyPromptDraft : PromptPresetUiIntent()

    data object SavePrompt : PromptPresetUiIntent()

    data object DismissPromptDialog : PromptPresetUiIntent()
}
