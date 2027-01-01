/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.composeunstyled.Text
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumButtonStyle
import org.spotube.spotube.openUrlInBrowser
import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.modules.settings.components.SelectionSettingCard
import org.spotube.spotube.modules.settings.components.SwitchSettingCard
import spotube.composeapp.generated.resources.*

internal val AiProblem.words: StringResource
    get() = when (this) {
        AiProblem.NotSetUp -> Res.string.spottyfly_ai_not_set_up
        AiProblem.Refused -> Res.string.spottyfly_ai_refused
        AiProblem.NoCredit -> Res.string.spottyfly_ai_no_credit
        AiProblem.Busy -> Res.string.spottyfly_ai_busy
        AiProblem.Unreachable -> Res.string.spottyfly_ai_unreachable
        AiProblem.Unclear -> Res.string.spottyfly_ai_unclear
    }

private val AiService.rules: StringResource
    get() = when (this) {
        AiService.Gemini -> Res.string.spottyfly_ai_rules_gemini
        AiService.Claude -> Res.string.spottyfly_ai_rules_claude
    }

/** The AI DJ's page: who to ask, the listener's key for them, and the small print behind a button. */
@Composable
internal fun SpottyFlyAiFields(ai: SpottyFlyAi = koinInject()) {
    val account by ai.account.collectAsState()
    val scope = rememberCoroutineScope()
    val service = account.chosen
    var key by remember(service) { mutableStateOf("") }
    var changing by remember(service) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember(service) { mutableStateOf<AiProblem?>(null) }
    var print by remember { mutableStateOf(false) }
    var how by remember { mutableStateOf(false) }

    SelectionSettingCard(
        title = stringResource(Res.string.spottyfly_ai_service),
        selectedOption = service,
        options = AiService.entries,
        optionLabel = { it.label },
        onOptionSelected = { ai.choose(it) },
    )
    val saved = account.keyFor(service).isNotBlank()
    if (saved && !changing) {
        SpottyFlyConfigured(
            listOf(stringResource(Res.string.spottyfly_ai_key) to stringResource(Res.string.spottyfly_ai_saved)),
        ) { changing = true }
    } else {
        SpottyFlyEntry(stringResource(Res.string.spottyfly_ai_key), key, { key = it }, secret = true)
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            problem?.let {
                Text(stringResource(it.words), style = AppTheme.typography.bodySmall, color = AppTheme.colors.error)
            }
            MillenniumButton(
                onClick = {
                    busy = true
                    problem = null
                    scope.launch {
                        problem = ai.connect(service, key)
                        busy = false
                        if (problem == null) {
                            key = ""
                            changing = false
                        }
                    }
                },
                enabled = key.isNotEmpty(),
                loading = busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(Res.string.spottyfly_ai_save)) }
            MillenniumButton(
                onClick = { how = true },
                style = MillenniumButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(Res.string.spottyfly_ai_get_key)) }
            if (saved) MillenniumButton(
                onClick = {
                    ai.forget(service)
                    changing = false
                },
                style = MillenniumButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(Res.string.spottyfly_ai_remove)) }
        }
    }
    if (saved) SwitchSettingCard(
        title = stringResource(Res.string.spottyfly_ai_fresh),
        subtitle = stringResource(Res.string.spottyfly_ai_fresh_about),
        checked = account.freshLines,
        onCheckedChange = ai::freshLines,
    )
    var born by remember { mutableStateOf(account.born?.toString().orEmpty()) }
    SpottyFlyEntry(
        stringResource(Res.string.spottyfly_ai_born), born,
        {
            born = it
            ai.born(it.toIntOrNull()?.takeIf { year -> year in 1900..2100 })
        },
        help = stringResource(Res.string.spottyfly_ai_born_help),
    )
    MillenniumButton(
        onClick = { print = true },
        style = MillenniumButtonStyle.Secondary,
        modifier = Modifier.fillMaxWidth().padding(14.dp),
    ) { Text(stringResource(Res.string.spottyfly_ai_print)) }
    if (how) SpottyFlySheet(stringResource(Res.string.spottyfly_ai_get_key), { how = false }) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val gemini = service == AiService.Gemini
            Steps(
                service.label,
                if (gemini) listOf(
                    stringResource(Res.string.spottyfly_ai_gemini_1),
                    stringResource(Res.string.spottyfly_ai_gemini_2),
                    stringResource(Res.string.spottyfly_ai_paste),
                ) else listOf(
                    stringResource(Res.string.spottyfly_ai_claude_1),
                    stringResource(Res.string.spottyfly_ai_claude_2),
                    stringResource(Res.string.spottyfly_ai_claude_3),
                    stringResource(Res.string.spottyfly_ai_paste),
                ),
                stringResource(if (gemini) Res.string.spottyfly_ai_gemini_note else Res.string.spottyfly_ai_claude_note),
            )
            MillenniumButton(onClick = { openUrlInBrowser(service.keyPage) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.spottyfly_ai_open))
            }
        }
    }
    if (print) SpottyFlySheet(stringResource(Res.string.spottyfly_ai_print), { print = false }) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(Res.string.spottyfly_ai_sent), style = AppTheme.typography.bodyMedium)
            Text(stringResource(service.rules), style = AppTheme.typography.bodyMedium)
            MillenniumButton(
                onClick = { openUrlInBrowser(service.terms) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(Res.string.spottyfly_ai_terms)) }
        }
    }
}
