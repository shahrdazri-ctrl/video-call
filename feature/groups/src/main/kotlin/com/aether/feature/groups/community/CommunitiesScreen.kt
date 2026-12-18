package com.aether.feature.groups.community

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.database.dao.CommunityDao
import com.aether.core.designsystem.scaffold.AetherScaffold
import com.aether.feature.groups.R
import com.aether.feature.groups.common.GroupsCard
import com.aether.feature.groups.common.GroupsRow
import com.aether.feature.groups.common.GroupsTopBar
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class CommunitiesViewModel @Inject constructor(dao: CommunityDao) : ViewModel() {
    val communities = dao.observeAll()
}

@Composable
internal fun CommunitiesRoute(onBack: () -> Unit, onNavigate: (AetherDestination) -> Unit) {
    val model: CommunitiesViewModel = hiltViewModel()
    val communities by model.communities.collectAsStateWithLifecycle(initialValue = emptyList())
    AetherScaffold(topBar = { GroupsTopBar(stringResource(R.string.groups_communities), onBack) }) { padding ->
        LazyColumn(contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                GroupsCard {
                    GroupsRow(
                        stringResource(R.string.groups_create_title),
                        icon = Icons.Rounded.GroupAdd,
                        onClick = { onNavigate(AetherDestination.CreateGroup) },
                    )
                    GroupsRow(
                        stringResource(R.string.groups_community_new),
                        icon = Icons.Rounded.Groups,
                        onClick = { onNavigate(AetherDestination.CreateCommunity) },
                    )
                    GroupsRow(
                        stringResource(R.string.groups_channel_new),
                        icon = Icons.Rounded.Campaign,
                        onClick = { onNavigate(AetherDestination.CreateChannel) },
                    )
                }
            }
            items(communities, key = { it.community.id.toString() }) { (community) ->
                GroupsCard {
                    GroupsRow(
                        community.name,
                        icon = Icons.Rounded.Groups,
                        subtitle = community.description,
                        onClick = { onNavigate(AetherDestination.Community(community.id.toString())) },
                    )
                }
            }
        }
    }
}
