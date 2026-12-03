package me.kafuuneko.rpclient.feature.ragindex.presentation

/** 索引详情页用户意图。 */
sealed class RagIndexUiIntent {
    /** 初始化：加载范围统计。 */
    data object Init : RagIndexUiIntent()

    /** 返回上一页。 */
    data object Back : RagIndexUiIntent()

    /** 展开或收起一个范围。 */
    data class ToggleExpand(val scopeId: Long) : RagIndexUiIntent()

    /** 请求确认清空一个范围的索引。 */
    data class ShowClearConfirm(val scopeId: Long, val title: String) : RagIndexUiIntent()

    /** 确认清空一个范围的索引。 */
    data class ClearScope(val scopeId: Long) : RagIndexUiIntent()

    /** 查看会话记忆文件全文。 */
    data class ShowMemoryFile(val sessionId: Long) : RagIndexUiIntent()

    /** 从记忆文件恢复可检索记忆。 */
    data class RestoreMemoryFile(val sessionId: Long) : RagIndexUiIntent()

    /** 导出会话记忆文件到公共下载目录。 */
    data class ExportMemoryFile(val sessionId: Long) : RagIndexUiIntent()

    /** 关闭当前弹窗。 */
    data object DismissDialog : RagIndexUiIntent()
}
