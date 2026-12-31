/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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

private val DjCharacter.label: StringResource
    get() = when (this) {
        DjCharacter.Deadpan -> Res.string.spottyfly_dj_deadpan
        DjCharacter.Intern -> Res.string.spottyfly_dj_intern
        DjCharacter.Fly -> Res.string.spottyfly_dj_fly
        DjCharacter.LateNight -> Res.string.spottyfly_dj_late
    }

private val DjCharacter.about: StringResource
    get() = when (this) {
        DjCharacter.Deadpan -> Res.string.spottyfly_dj_deadpan_about
        DjCharacter.Intern -> Res.string.spottyfly_dj_intern_about
        DjCharacter.Fly -> Res.string.spottyfly_dj_fly_about
        DjCharacter.LateNight -> Res.string.spottyfly_dj_late_about
    }

/** The DJ: started and stopped here, with what it last said written out. */
@Composable
internal fun SpottyFlyDjSheet(onDismiss: () -> Unit, dj: SpottyFlyDj = koinInject()) {
    val state by dj.state.collectAsState()
    val muted = MillenniumTheme.colors.muted
    SpottyFlySheet(stringResource(Res.string.spottyfly_dj), onDismiss) {
        if (state.on) {
            state.theme?.let { Words(stringResource(it.label), 13, color = MillenniumTheme.colors.accent, weight = FontWeight.Bold) }
            if (state.line.isNotEmpty()) Words(state.line, 15, Modifier.padding(vertical = 8.dp), lines = 14)
            if (state.silent) Words(stringResource(Res.string.spottyfly_dj_silent), 12, color = muted, lines = 3)
            SpottyFlyActions(Modifier.padding(vertical = 8.dp)) {
                SpottyFlyAction(stringResource(Res.string.spottyfly_dj_else), FeatherIcons.Repeat, onCard = true) { dj.somethingElse() }
                SpottyFlyAction(stringResource(Res.string.spottyfly_dj_again), FeatherIcons.Mic, onCard = true) { dj.sayAgain() }
                SpottyFlyAction(stringResource(Res.string.spottyfly_dj_stop), SpottyFlyIcons.Stop, onCard = true) { dj.stop() }
            }
        } else {
            Words(
                stringResource(if (state.tooFew) Res.string.spottyfly_dj_too_few else Res.string.spottyfly_dj_about),
                13, color = muted, lines = 4,
            )
            SpottyFlyAction(
                stringResource(if (state.busy) Res.string.spottyfly_dj_starting else Res.string.spottyfly_dj_start),
                SpottyFlyIcons.Play, Modifier.padding(vertical = 10.dp), onCard = true,
            ) { if (!state.busy) dj.start() }
        }
        Words(stringResource(Res.string.spottyfly_dj_who), 14, Modifier.padding(top = 6.dp), FontWeight.Bold)
        DjCharacter.entries.forEach {
            DeviceRow(stringResource(it.label), stringResource(it.about), selected = state.character == it) { dj.choose(it) }
        }
        Words(stringResource(Res.string.spottyfly_dj_talk), 14, Modifier.padding(top = 6.dp, bottom = 6.dp), FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SpottyFlySubChip(stringResource(Res.string.spottyfly_dj_talk_usual), !state.brief) { dj.setBrief(false) }
            SpottyFlySubChip(stringResource(Res.string.spottyfly_dj_talk_less), state.brief) { dj.setBrief(true) }
        }
    }
}
