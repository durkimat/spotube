/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Mic
import compose.icons.feathericons.Repeat
import org.spotube.millennium.theme.MillenniumTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import spotube.composeapp.generated.resources.*

internal val DjCharacter.label: StringResource
    get() = when (this) {
        DjCharacter.Deadpan -> Res.string.spottyfly_dj_deadpan
        DjCharacter.Intern -> Res.string.spottyfly_dj_intern
        DjCharacter.Fly -> Res.string.spottyfly_dj_fly
        DjCharacter.Host -> Res.string.spottyfly_dj_host
    }

internal val DjCharacter.about: StringResource
    get() = when (this) {
        DjCharacter.Deadpan -> Res.string.spottyfly_dj_deadpan_about
        DjCharacter.Intern -> Res.string.spottyfly_dj_intern_about
        DjCharacter.Fly -> Res.string.spottyfly_dj_fly_about
        DjCharacter.Host -> Res.string.spottyfly_dj_host_about
    }

/** The DJ in use: what the set is and how far through, with its buttons. Its choices are in Settings. */
@Composable
internal fun SpottyFlyDjSheet(onDismiss: () -> Unit, dj: SpottyFlyDj = koinInject()) {
    val state by dj.state.collectAsState()
    val muted = MillenniumTheme.colors.muted
    SpottyFlySheet(stringResource(Res.string.spottyfly_dj), onDismiss) {
        Words(stringResource(state.character.label), 13, color = muted)
        if (state.on) {
            state.theme?.let {
                Words(stringResource(it.label), 20, Modifier.padding(top = 10.dp), FontWeight.Bold, MillenniumTheme.colors.accent)
            }
            if (state.of > 0) Words(stringResource(Res.string.spottyfly_dj_at, state.at, state.of), 13, color = muted)
            if (state.silent) Words(stringResource(Res.string.spottyfly_dj_silent), 12, Modifier.padding(top = 6.dp), color = muted, lines = 3)
            SpottyFlyActions(Modifier.padding(vertical = 12.dp)) {
                SpottyFlyAction(stringResource(Res.string.spottyfly_dj_else), FeatherIcons.Repeat, onCard = true) { dj.somethingElse() }
                SpottyFlyAction(stringResource(Res.string.spottyfly_dj_again), FeatherIcons.Mic, onCard = true) { dj.sayAgain() }
                SpottyFlyAction(stringResource(Res.string.spottyfly_dj_stop), SpottyFlyIcons.Stop, onCard = true) { dj.stop() }
            }
        } else {
            Words(
                stringResource(
                    when {
                        state.busy -> Res.string.spottyfly_dj_starting
                        state.tooFew -> Res.string.spottyfly_dj_too_few
                        state.stuck -> Res.string.spottyfly_dj_stuck
                        else -> Res.string.spottyfly_dj_about
                    }
                ),
                13, Modifier.padding(top = 8.dp), color = muted, lines = 4,
            )
            if (!state.busy) SpottyFlyAction(
                stringResource(Res.string.spottyfly_dj_start),
                SpottyFlyIcons.Play, Modifier.padding(vertical = 10.dp), onCard = true,
            ) { dj.start() }
        }
    }
}
