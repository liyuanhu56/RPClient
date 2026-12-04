package me.kafuuneko.rpclient.feature.prompttemplatelist.presentation

import me.kafuuneko.rpclient.libs.core.IViewEvent

/** 模板列表页需要 Activity 执行的系统事件。 */
sealed class PromptTemplateListViewEvent : IViewEvent {
    /** 打开系统文件选择器挑选酒馆预设 JSON。 */
    data object OpenPresetImporter : PromptTemplateListViewEvent()
}
