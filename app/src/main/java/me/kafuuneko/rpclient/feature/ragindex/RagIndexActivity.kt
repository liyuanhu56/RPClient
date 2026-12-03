package me.kafuuneko.rpclient.feature.ragindex

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagIndexUiIntent
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagIndexUiState
import me.kafuuneko.rpclient.feature.ragindex.ui.RagIndexLayout
import me.kafuuneko.rpclient.libs.core.CoreActivity

/** 检索索引详情页宿主：展示索引范围、片段明细与会话记忆文件。 */
class RagIndexActivity : CoreActivity() {
    private val mViewModel by viewModels<RagIndexViewModel>()

    /** 收集索引详情页状态并渲染 Compose 内容。 */
    @Composable
    override fun ViewContent() {
        val uiState by mViewModel.uiStateFlow.collectAsState()

        LaunchedEffect(uiState) {
            if (uiState is RagIndexUiState.Finished) finish()
        }

        RagIndexLayout(
            uiState = uiState,
            emit = { mViewModel.emit(this) },
        )
    }

    /** 初始化页面内容并加载范围统计。 */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(RagIndexUiIntent.Init)
    }
}
