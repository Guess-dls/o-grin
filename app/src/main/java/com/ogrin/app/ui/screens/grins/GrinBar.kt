package com.ogrin.app.ui.screens.grins

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ogrin.app.data.model.GrinGroup
import com.ogrin.app.data.model.Profile
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.components.UserAvatar
import com.ogrin.app.ui.theme.LocalOGrinColors

@Composable
fun GrinBar(
    myUserId: String,
    myProfile: Profile?,
    groups: List<GrinGroup>,
    repository: OGrinRepository,
    onOpenGroup: (Int) -> Unit,
    onCompose: () -> Unit,
    onOpenAllGrins: () -> Unit,
    onOpenPrivacy: () -> Unit
) {
    val mineIdx = groups.indexOfFirst { it.author.id == myUserId }
    val others = groups.mapIndexedNotNull { index, g -> if (g.author.id != myUserId) index to g else null }
    val newCount = others.count { (_, g) -> g.unseen }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(top = 10.dp, bottom = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Campaign,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Grin du jour",
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 14.sp
                )
                if (newCount > 0) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        shape = CircleShape
                    ) {
                        Text(
                            text = "$newCount nouveau${if (newCount > 1) "x" else ""}",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                IconButton(
                    onClick = onOpenAllGrins,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("grin_bar_all_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Voir tous les Grins",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(
                    onClick = onOpenPrivacy,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("grin_bar_privacy_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = "Confidentialité des Grins",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "my_grin") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(62.dp)
                    ) {
                        Box(modifier = Modifier.size(56.dp)) {
                            GrinRing(
                                active = mineIdx >= 0,
                                seen = false,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .clickable {
                                        if (mineIdx >= 0) onOpenGroup(mineIdx) else onCompose()
                                    }
                            ) {
                                UserAvatar(
                                    name = myProfile?.displayName ?: "Moi",
                                    url = myProfile?.avatarUrl,
                                    size = 46.dp,
                                    ownerUserId = myUserId,
                                    repository = repository
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                    .clickable(onClick = onCompose)
                                    .testTag("grin_bar_add_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = "Publier un Grin",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Mon Grin",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                itemsIndexed(others, key = { _, pair -> pair.second.author.id }) { _, (groupIndex, group) ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(62.dp)
                            .clickable { onOpenGroup(groupIndex) }
                    ) {
                        GrinRing(active = true, seen = !group.unseen) {
                            UserAvatar(
                                name = group.author.displayName,
                                url = group.author.avatarUrl,
                                size = 46.dp,
                                ownerUserId = myUserId,
                                repository = repository
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = group.author.displayName,
                            fontSize = 10.sp,
                            fontWeight = if (group.unseen) FontWeight.Bold else FontWeight.Medium,
                            color = if (group.unseen) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                if (others.isEmpty()) {
                    item(key = "empty_add") {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .clickable(onClick = onCompose),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "Partage ton premier moment",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GrinRing(
    active: Boolean,
    seen: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val extra = LocalOGrinColors.current
    val ringBrush = when {
        !active -> Brush.linearGradient(listOf(MaterialTheme.colorScheme.outline, MaterialTheme.colorScheme.outline))
        seen -> Brush.linearGradient(
            listOf(
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
            )
        )
        else -> Brush.sweepGradient(
            listOf(MaterialTheme.colorScheme.primary, extra.primaryGlow, extra.success, MaterialTheme.colorScheme.primary)
        )
    }

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(ringBrush)
            .padding(2.5.dp)
    ) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .padding(2.dp)
        ) {
            content()
        }
    }
}
