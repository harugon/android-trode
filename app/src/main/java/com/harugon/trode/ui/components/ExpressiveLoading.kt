package com.harugon.trode.ui.components

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 画面全体・欄全体を読み込んでいる間の印（Material 3 Expressive の、形が変わり続ける印）
 *
 * ボタンの中の小さな印（16dp ほど）は、形の変化が見えないので今までの円の印のままにする
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppLoadingIndicator(modifier: Modifier = Modifier) {
    LoadingIndicator(modifier = modifier)
}

/** 引っ張って更新するときの印（Expressive の、形が変わる印を丸い面に載せたもの） */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppPullToRefreshIndicator(
    state: PullToRefreshState,
    isRefreshing: Boolean,
    modifier: Modifier = Modifier
) {
    PullToRefreshDefaults.LoadingIndicator(state = state, isRefreshing = isRefreshing, modifier = modifier)
}
