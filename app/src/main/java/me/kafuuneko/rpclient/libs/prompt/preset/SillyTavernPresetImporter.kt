package me.kafuuneko.rpclient.libs.prompt.preset

import me.kafuuneko.rpclient.libs.preset.PresetImportDraft
import me.kafuuneko.rpclient.libs.preset.StPresetEntry
import me.kafuuneko.rpclient.libs.preset.StPresetEntryCodec
import me.kafuuneko.rpclient.libs.preset.PresetImportDraft
import me.kafuuneko.rpclient.libs.preset.StPresetEntry
import me.kafuuneko.rpclient.libs.preset.StPresetEntryCodec
import me.kafuuneko.rpclient.libs.preset.SillyTavernPresetCodec
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.RegexScriptScope
import me.kafuuneko.rpclient.libs.regex.RegexScriptTarget
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository

/**
 * 酒馆预设导入的共享执行器。
 *
 * 主设置页与模板列表页共用同一套导入流程：
 * - 解析预设并映射为主提示词、历史后指令与世界书格式；
 * - 保存条目快照，供编辑页逐条开关后重算拼接；
 * - 正则脚本并入全局列表，采样参数应用到当前模型配置；
 * - 新预设建好即激活。
 */
class SillyTavernPresetImporter(
    private val mPresetRepository: PromptPresetRepository,
    private val mRegexRepository: RegexScriptRepository,
    private val mLLMRepository: LLMRepository,
) {
    /** 导入结果：新建预设的 ID 与展示名称。 */
    data class Imported(val presetId: Long, val displayName: String)

    /**
     * 执行导入；任何一步失败都整体失败，不留下半套配置。
     *
     * @param json 预设文件原文。
     * @return 成功时返回新建预设的 ID 与名称。
     */
    suspend fun import(json: String): Result<Imported> = runCatching {
        val preset = SillyTavernPresetCodec.parse(json).getOrThrow()
        val draft = SillyTavernPresetCodec.toPromptBindings(preset)
        val presetId = mPresetRepository.create(
            name = draft.displayName,
            description = IMPORT_DESCRIPTION,
        )
        saveFields(presetId, draft)
        saveEntries(presetId, draft.entries)
        importRegexScripts(draft)
        mPresetRepository.activate(presetId)
        applyGenerationSettings(draft)
        Imported(presetId = presetId, displayName = draft.displayName)
    }

    /** 把可映射的预设字段写入新建的自定义提示词预设。 */
    private suspend fun saveFields(presetId: Long, draft: PresetImportDraft) {
        suspend fun save(type: PromptType, content: String?) {
            if (content.isNullOrBlank()) return
            val revision = mPresetRepository.getDetail(presetId).preset.revision
            runCatching { mPresetRepository.savePrompt(presetId, revision, type, content) }
        }
        save(PromptType.Main, draft.mainPrompt)
        save(PromptType.PostHistory, draft.postHistoryInstructions)
        save(PromptType.WorldInfoFormat, draft.worldInfoFormat)
    }

    /** 保存条目快照，供编辑页逐条开关并重算主提示词与历史后指令。 */
    private suspend fun saveEntries(presetId: Long, entries: List<StPresetEntry>) {
        if (entries.isEmpty()) return
        runCatching { mPresetRepository.saveStEntries(presetId, StPresetEntryCodec.toJson(entries)) }
    }

    /** 把预设附带的 Regex 脚本并入全局脚本列表，同名脚本跳过避免重复叠加。 */
    private suspend fun importRegexScripts(draft: PresetImportDraft) {
        if (draft.regexScripts.isEmpty()) return
        val imported = draft.regexScripts.flatMap { json -> mRegexRepository.importScripts(json) }
        if (imported.isEmpty()) return
        mRegexRepository.updateScripts(RegexScriptTarget(RegexScriptScope.Global)) { existing ->
            val names = existing.map { script -> script.scriptName }.toSet()
            existing + imported.filter { script -> script.scriptName !in names }
        }
    }

    /** 把预设的采样参数应用到当前模型配置。 */
    private suspend fun applyGenerationSettings(draft: PresetImportDraft) {
        val provider = mLLMRepository.getSelectedProvider() ?: return
        val generation = draft.generation
        val next = provider.copy(
            temperature = generation.temperature ?: provider.temperature,
            topP = generation.topP ?: provider.topP,
            maxTokens = generation.maxTokens ?: provider.maxTokens,
            contextTokens = generation.maxContext ?: provider.contextTokens,
        )
        mLLMRepository.saveProvider(next)
    }

    private companion object {
        /** 导入预设的描述文案，与主设置页导入保持一致。 */
        const val IMPORT_DESCRIPTION = "Imported from a SillyTavern preset"
    }
}
