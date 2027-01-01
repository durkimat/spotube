package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.navigation.NavigationCommands
import org.koin.compose.koinInject
import com.composeunstyled.LocalTextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.ui.theming.AppIcon
import spotube.composeapp.generated.resources.Res
import spotube.composeapp.generated.resources.spottyfly_back

// The pieces every page is made of, as Library lays them out. Use these rather than spacing a page by hand.

/** A page's top row: the picture that opens the menu (or a way back), the title, then the page's buttons. */
@Composable
internal fun SpottyFlyTopBar(
    title: String?,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack == null) SpottyFlyMenuAvatar()
        else RoundButton(SpottyFlyIcons.Back, stringResource(Res.string.spottyfly_back), size = 36.dp, onClick = onBack)
        if (title != null) Words(title, 22, Modifier.weight(1f), FontWeight.ExtraBold)
        else Spacer(Modifier.weight(1f))
        actions()
    }
}

/** [SpottyFlyTopBar] for screens taken from Spotube, which hand their title over as something to draw. */
@Composable
internal fun SpottyFlyMainBar(
    title: @Composable () -> Unit,
    subtitle: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    back: Boolean,
) {
    val navigation: NavigationCommands = koinInject()
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (back) RoundButton(
            SpottyFlyIcons.Back, stringResource(Res.string.spottyfly_back), size = 36.dp, onClick = { navigation.pop() },
        )
        val text = LocalTextStyle.current.copy(color = MillenniumTheme.colors.text)
        Column(Modifier.weight(1f)) {
            CompositionLocalProvider(
                LocalTextStyle provides text.copy(fontSize = 22.sp, fontWeight = FontWeight.ExtraBold), content = title,
            )
            CompositionLocalProvider(
                LocalTextStyle provides text.copy(fontSize = 13.sp, color = MillenniumTheme.colors.muted), content = subtitle,
            )
        }
        actions()
    }
}

/** The page's main choices: large, filled once chosen. */
@Composable
internal fun SpottyFlyTabs(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    LazyRow(
        modifier,
        state = state,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** Choices within the one above: small and outlined ([SpottyFlySubChip]). Stays put as the page scrolls. */
@Composable
internal fun SpottyFlyFilters(content: LazyListScope.() -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** A heading within a page. */
@Composable
internal fun SpottyFlySectionTitle(text: String, modifier: Modifier = Modifier) =
    Words(text, 18, modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), FontWeight.ExtraBold, lines = 2)

/** Something that happens when tapped. Its icon sets it apart from the choices, which have none. */
@Composable
internal fun SpottyFlyAction(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    /** For one that sits on a card of the usual colour, where it wouldn't show. */
    onCard: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    Row(
        modifier.clip(CircleShape).background(if (onCard) colors.surface else colors.raised).clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AppIcon(icon, null, Modifier.size(18.dp), tint = colors.accent)
        Words(label, 13, weight = FontWeight.Medium)
    }
}

/** An action whose icon says enough, where words wouldn't leave room for the others. */
@Composable
internal fun SpottyFlyIconAction(icon: ImageVector, description: String, onClick: () -> Unit) {
    val colors = MillenniumTheme.colors
    Box(
        Modifier.clip(CircleShape).background(colors.raised).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) { AppIcon(icon, description, Modifier.size(18.dp), tint = colors.accent) }
}

/** A row of actions, wrapping onto another line rather than cutting a word off. */
@Composable
internal fun SpottyFlyActions(modifier: Modifier = Modifier, content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}
