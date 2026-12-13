package io.github.almightymutsum1.torrdeck.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import io.github.almightymutsum1.torrdeck.ui.theme.AppBackgroundLayer
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppTab

@Composable
fun AdaptiveRootShell(
    appState: AppState,
    modifier: Modifier = Modifier,
    screenSlots: TorrDeckScreenSlots = LocalTorrDeckScreenSlots.current,
    onPasteFromClipboard: () -> Unit = {},
    autoStartPolling: Boolean = true
) {
    val detailTorrentId = appState.activeDetailTorrentID

    LaunchedEffect(autoStartPolling) {
        if (autoStartPolling) {
            appState.startPolling()
        }
    }

    BackHandler(
        enabled = appState.isTorrentSearchExpanded ||
            appState.isMultiSelectMode ||
            appState.navigation.canPopCurrentTab
    ) {
        when {
            appState.isTorrentSearchExpanded -> appState.isTorrentSearchExpanded = false
            appState.isMultiSelectMode -> appState.exitMultiSelect()
            appState.navigation.canPopCurrentTab -> appState.popBack()
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTabletRail = maxWidth >= 600.dp

        LaunchedEffect(maxWidth, maxHeight, isTabletRail) {
            appState.viewportWidthDp = maxWidth.value
            appState.viewportHeightDp = maxHeight.value
            appState.isRegularLayout = isTabletRail
        }

        val navBridge = ShellNavigationBridge(
            showBackButton = detailTorrentId == null && appState.navigation.canPopCurrentTab,
            onNavigateBack = { appState.popBack() }
        )

        CompositionLocalProvider(
            LocalTorrDeckScreenSlots provides screenSlots,
            LocalShellNavigationBridge provides navBridge
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (isTabletRail) {
                    TabletRailLayout(
                        appState = appState,
                        screenSlots = screenSlots,
                        detailTorrentId = detailTorrentId,
                        onPasteFromClipboard = onPasteFromClipboard
                    )
                } else {
                    PhoneBottomNavLayout(
                        appState = appState,
                        screenSlots = screenSlots,
                        detailTorrentId = detailTorrentId,
                        onPasteFromClipboard = onPasteFromClipboard
                    )
                }

                // Top Toast Overlay
                ToastOverlayView(
                    toast = appState.activeToast,
                    modifier = Modifier.zIndex(20f)
                )
            }
        }

        if (appState.showAddTorrentSheet) {
            Dialog(
                onDismissRequest = { appState.showAddTorrentSheet = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                GlassContentCard(
                    cornerRadius = 24.dp,
                    isModalSheet = true,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier
                        .padding(16.dp)
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                ) {
                    screenSlots.torrentAddSheet(appState) {
                        appState.showAddTorrentSheet = false
                    }
                }
            }
        }

        if (appState.showPrivacySheet) {
            PrivacyPolicySheet(appState = appState)
        }
    }
}

@Composable
private fun TabletRailLayout(
    appState: AppState,
    screenSlots: TorrDeckScreenSlots,
    detailTorrentId: String?,
    onPasteFromClipboard: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val selectedTab = appState.navigation.selectedTab
    val toolsBadge = appState.toolsTabBadgeCount

    Row(
        modifier = Modifier
            .fillMaxSize()
            .testTag("tablet_rail_shell")
    ) {
        NavigationRail(
            containerColor = if (tokens.isDark) {
                tokens.groupedBackground.copy(alpha = 0.94f)
            } else {
                Color(0xFFF7F8FC).copy(alpha = 0.96f)
            },
            contentColor = tokens.textPrimary,
            modifier = Modifier
                .fillMaxHeight()
                .testTag("tablet_nav_rail")
        ) {
            Spacer(modifier = Modifier.height(16.dp))
            for (tab in AppTab.entries) {
                val selected = tab == selectedTab
                NavigationRailItem(
                    selected = selected,
                    onClick = { appState.selectTab(tab) },
                    icon = {
                        TabIconWithOptionalBadge(
                            tab = tab,
                            badgeCount = if (tab == AppTab.TOOLS) toolsBadge else 0
                        )
                    },
                    label = {
                        Text(
                            text = tab.title,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        )
                    },
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = tokens.accent,
                        selectedTextColor = tokens.accent,
                        indicatorColor = tokens.accent.copy(alpha = 0.16f),
                        unselectedIconColor = tokens.textSecondary,
                        unselectedTextColor = tokens.textSecondary
                    ),
                    modifier = Modifier.testTag("nav_tab_${tab.rawValue}")
                )
            }
        }

        Box(
            modifier = Modifier
                .width(0.75.dp)
                .fillMaxHeight()
                .background(tokens.textPrimary.copy(alpha = 0.08f))
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .testTag("tablet_rail_content")
        ) {
            AppBackgroundLayer(
                settings = appState.settings,
                forDrawer = false,
                wallpaperRefreshKey = appState.customBackgroundVersion
            )
            if (detailTorrentId != null) {
                screenSlots.torrentDetail(appState, detailTorrentId) {
                    appState.closeDetail()
                }
            } else {
                screenSlots.RenderDestination(appState.activeDestination, appState)
            }

            ClipboardBannerOverlay(
                appState = appState,
                onPasteFromClipboard = onPasteFromClipboard,
                applyNavBarInsets = true,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(15f)
            )
        }
    }
}

@Composable
private fun PhoneBottomNavLayout(
    appState: AppState,
    screenSlots: TorrDeckScreenSlots,
    detailTorrentId: String?,
    onPasteFromClipboard: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val selectedTab = appState.navigation.selectedTab
    val toolsBadge = appState.toolsTabBadgeCount
    val showBottomBar = !appState.isMultiSelectMode

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("phone_compact_shell")
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .let { if (showBottomBar) it.consumeWindowInsets(WindowInsets.navigationBars) else it }
                .testTag("phone_compact_content")
        ) {
            AppBackgroundLayer(
                settings = appState.settings,
                forDrawer = false,
                wallpaperRefreshKey = appState.customBackgroundVersion
            )
            if (detailTorrentId != null) {
                screenSlots.torrentDetail(appState, detailTorrentId) {
                    appState.closeDetail()
                }
            } else {
                screenSlots.RenderDestination(appState.activeDestination, appState)
            }

            ClipboardBannerOverlay(
                appState = appState,
                onPasteFromClipboard = onPasteFromClipboard,
                applyNavBarInsets = !showBottomBar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(15f)
            )
        }

        if (showBottomBar) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = tokens.textPrimary.copy(alpha = 0.08f)
            )
            NavigationBar(
                containerColor = if (tokens.isDark) {
                    tokens.groupedBackground.copy(alpha = 0.96f)
                } else {
                    Color(0xFFF7F8FC).copy(alpha = 0.98f)
                },
                contentColor = tokens.textPrimary,
                tonalElevation = 0.dp,
                modifier = Modifier.testTag("bottom_nav_bar")
            ) {
                for (tab in AppTab.entries) {
                    val selected = tab == selectedTab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { appState.selectTab(tab) },
                        icon = {
                            TabIconWithOptionalBadge(
                                tab = tab,
                                badgeCount = if (tab == AppTab.TOOLS) toolsBadge else 0
                            )
                        },
                        label = {
                            Text(
                                text = tab.title,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = tokens.accent,
                            selectedTextColor = tokens.accent,
                            indicatorColor = tokens.accent.copy(alpha = 0.16f),
                            unselectedIconColor = tokens.textSecondary,
                            unselectedTextColor = tokens.textSecondary
                        ),
                        modifier = Modifier.testTag("nav_tab_${tab.rawValue}")
                    )
                }
            }
        }
    }
}

@Composable
private fun TabIconWithOptionalBadge(
    tab: AppTab,
    badgeCount: Int
) {
    val tokens = LocalTorrDeckTheme.current
    if (badgeCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = tokens.red,
                    contentColor = Color.White,
                    modifier = Modifier.testTag("nav_tab_${tab.rawValue}_badge")
                ) {
                    Text(
                        text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                        fontSize = 10.sp
                    )
                }
            }
        ) {
            Icon(
                imageVector = tab.icon,
                contentDescription = tab.title
            )
        }
    } else {
        Icon(
            imageVector = tab.icon,
            contentDescription = tab.title
        )
    }
}

@Composable
private fun ClipboardBannerOverlay(
    appState: AppState,
    onPasteFromClipboard: () -> Unit,
    applyNavBarInsets: Boolean,
    modifier: Modifier = Modifier
) {
    val prompt = appState.pendingClipboardPrompt
    val baseModifier = if (applyNavBarInsets) {
        modifier.windowInsetsPadding(WindowInsets.navigationBars)
    } else {
        modifier
    }

    AnimatedVisibility(
        visible = prompt != null,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(tween(220)),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(tween(180)),
        modifier = baseModifier.padding(
            start = 14.dp,
            end = 14.dp,
            bottom = if (appState.isMultiSelectMode) 152.dp else 12.dp
        )
    ) {
        if (prompt != null) {
            ClipboardSniffBannerView(
                prompt = prompt,
                onPasteRequest = onPasteFromClipboard,
                onAcceptDetected = { result -> appState.acceptDetectedClipboard(result) },
                onDismiss = { appState.dismissClipboardPrompt() }
            )
        }
    }
}
