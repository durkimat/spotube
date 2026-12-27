/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import spotube.composeapp.generated.resources.*

/** How things stand with HolyArrs, in a line. */
@Composable
internal fun spottyFlyHolyArrsSummary(): String {
    val holyArrs: SpottyFlyHolyArrs = koinInject()
    val account by holyArrs.account.collectAsState()
    val reachable by holyArrs.reachable.collectAsState()
    return stringResource(
        when {
            !account.ready -> Res.string.spottyfly_holyarrs_row
            reachable -> Res.string.spottyfly_holyarrs_ok
            else -> Res.string.spottyfly_holyarrs_away
        },
    )
}

/** Where HolyArrs is, whether it answers, and what it has been asked for. */
@Composable
internal fun SpottyFlyHolyArrsSheet(close: () -> Unit) {
    val holyArrs: SpottyFlyHolyArrs = koinInject()
    val account by holyArrs.account.collectAsState()
    val wishes by holyArrs.wishes.collectAsState()
    val server = rememberTextFieldState(holyArrs.account.value.server)
    val apiKey = rememberTextFieldState()
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<HolyCheck?>(null) }
    var picked by remember { mutableStateOf<HolyWish?>(null) }
    val muted = MillenniumTheme.colors.muted

    picked?.let { wish ->
        SpottyFlySheet(wish.album, { picked = null }) {
            Words(wish.artist + " • " + wishState(wish), 13, color = muted, lines = 3)
            if (wish.stage != HolyStage.Arrived) DeviceRow(stringResource(Res.string.spottyfly_holyarrs_again), null) {
                scope.launch { holyArrs.again(wish.id) }
                picked = null
            }
            DeviceRow(
                stringResource(Res.string.spottyfly_holyarrs_forget),
                stringResource(Res.string.spottyfly_holyarrs_forget_about).takeIf { wish.stage == HolyStage.Waiting },
            ) {
                scope.launch { holyArrs.forget(wish.id) }
                picked = null
            }
        }
        return
    }

    SpottyFlySheet(HOLYARRS_NAME, close, typing = true) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Words(stringResource(Res.string.spottyfly_holyarrs_about), 12, color = muted, lines = 6)
            MillenniumTextField(
                state = server, placeholder = stringResource(Res.string.spottyfly_holyarrs_address), modifier = Modifier.fillMaxWidth(),
            )
            Password(
                stringResource(if (account.ready) Res.string.spottyfly_holyarrs_key_saved else Res.string.spottyfly_holyarrs_key),
                apiKey,
            )
            val said = result?.let { checkText(it) } ?: spottyFlyHolyArrsSummary().takeIf { account.ready }
            said?.let { Words(it, 13, weight = FontWeight.Medium, lines = 4) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    stringResource(if (testing) Res.string.spottyfly_holyarrs_testing else Res.string.spottyfly_holyarrs_test), true,
                ) {
                    val address = server.text.toString()
                    // Left empty, the key already saved is the one tried.
                    val typed = apiKey.text.toString().ifBlank { account.apiKey }
                    if (testing || address.isBlank() || typed.isBlank()) return@FilterChip
                    testing = true
                    result = null
                    scope.launch {
                        try {
                            result = holyArrs.connect(address, typed)
                            // Kept now, so there is no need to leave it lying in the box.
                            if (result != HolyCheck.Refused) apiKey.clearText()
                        } finally {
                            testing = false
                        }
                    }
                }
                if (account.ready) FilterChip(stringResource(Res.string.spottyfly_holyarrs_disconnect), false) {
                    holyArrs.disconnect()
                    result = null
                }
            }
            if (account.ready) {
                Words(
                    stringResource(Res.string.spottyfly_holyarrs_requests), 15, Modifier.padding(top = 6.dp), weight = FontWeight.Bold,
                )
                if (wishes.isEmpty()) Words(stringResource(Res.string.spottyfly_holyarrs_none), 13, color = muted, lines = 2)
                // What needs the listener first, and what has come last.
                wishes.sortedBy { listOf(HolyStage.Unmatched, HolyStage.Waiting, HolyStage.Queued, HolyStage.Arrived).indexOf(it.stage) }
                    .take(SHOWN).forEach { wish ->
                        Row(
                            Modifier.fillMaxWidth().clickable { picked = wish },
                            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                        ) {
                            Cover(wish.image, Modifier.size(44.dp))
                            Column(Modifier.weight(1f)) {
                                Words(wish.album, 14, weight = FontWeight.Medium)
                                Words(wish.artist, 12, color = muted)
                                Words(wishState(wish), 12, color = muted, lines = 2)
                            }
                        }
                    }
            }
        }
    }
}

private const val SHOWN = 100

@Composable
private fun wishState(wish: HolyWish): String = when (wish.stage) {
    HolyStage.Arrived -> stringResource(Res.string.spottyfly_holyarrs_arrived)
    HolyStage.Waiting ->
        if (wish.held > 0) stringResource(Res.string.spottyfly_holyarrs_partly, wish.held, wish.total)
        else stringResource(Res.string.spottyfly_holyarrs_waiting)
    HolyStage.Queued -> stringResource(
        if (wish.snag == HolySnag.Limit) Res.string.spottyfly_holyarrs_limit else Res.string.spottyfly_holyarrs_queued,
    )
    HolyStage.Unmatched -> stringResource(
        when (wish.snag) {
            HolySnag.NoArtist -> Res.string.spottyfly_holyarrs_no_artist
            HolySnag.NoSong -> Res.string.spottyfly_holyarrs_no_song
            HolySnag.LeftOut -> Res.string.spottyfly_holyarrs_left_out
            HolySnag.Refused -> Res.string.spottyfly_holyarrs_refused_ask
            else -> Res.string.spottyfly_holyarrs_no_album
        },
    )
}

@Composable
private fun checkText(result: HolyCheck): String = stringResource(
    when (result) {
        HolyCheck.Ok -> Res.string.spottyfly_holyarrs_ok
        HolyCheck.Refused -> Res.string.spottyfly_holyarrs_refused
        HolyCheck.Unreachable -> Res.string.spottyfly_holyarrs_unreachable
        HolyCheck.CannotAsk -> Res.string.spottyfly_holyarrs_cannot_ask
        HolyCheck.CannotSave -> Res.string.spottyfly_holyarrs_cannot_save
        HolyCheck.NeedsApproval -> Res.string.spottyfly_holyarrs_needs_approval
    },
)
