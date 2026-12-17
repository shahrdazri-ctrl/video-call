package com.aether.feature.home.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun SearchRoute(
    onBack: () -> Unit,
    onOpenChat: (chatId: String, messageId: String?) -> Unit,
    onOpenPerson: (userId: String, chatId: String?) -> Unit,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SearchScreen(state, SearchActions(onBack, viewModel::onQuery, viewModel::onFilter, onOpenChat, onOpenPerson))
}
