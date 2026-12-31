/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.jetbrains.compose.resources.StringArrayResource
import spotube.composeapp.generated.resources.*

/** Every pool of lines the DJ draws on, by name (made with the strings file). */
internal val DJ_POOLS: Map<String, StringArrayResource> by lazy {
    mapOf(
        "deadpan_sample" to Res.array.spottyfly_dj_deadpan_sample,
        "deadpan_hello" to Res.array.spottyfly_dj_deadpan_hello,
        "deadpan_intro" to Res.array.spottyfly_dj_deadpan_intro,
        "deadpan_aside" to Res.array.spottyfly_dj_deadpan_aside,
        "deadpan_else" to Res.array.spottyfly_dj_deadpan_else,
        "intern_sample" to Res.array.spottyfly_dj_intern_sample,
        "intern_hello" to Res.array.spottyfly_dj_intern_hello,
        "intern_intro" to Res.array.spottyfly_dj_intern_intro,
        "intern_aside" to Res.array.spottyfly_dj_intern_aside,
        "intern_else" to Res.array.spottyfly_dj_intern_else,
        "fly_sample" to Res.array.spottyfly_dj_fly_sample,
        "fly_hello" to Res.array.spottyfly_dj_fly_hello,
        "fly_intro" to Res.array.spottyfly_dj_fly_intro,
        "fly_aside" to Res.array.spottyfly_dj_fly_aside,
        "fly_else" to Res.array.spottyfly_dj_fly_else,
        "late_sample" to Res.array.spottyfly_dj_late_sample,
        "late_hello" to Res.array.spottyfly_dj_late_hello,
        "late_intro" to Res.array.spottyfly_dj_late_intro,
        "late_aside" to Res.array.spottyfly_dj_late_aside,
        "late_else" to Res.array.spottyfly_dj_late_else,
        "aside_shared" to Res.array.spottyfly_dj_aside_shared,
        "less_on" to Res.array.spottyfly_dj_less_on,
        "less_off" to Res.array.spottyfly_dj_less_off,
        "fact_first" to Res.array.spottyfly_dj_fact_first,
        "fact_count" to Res.array.spottyfly_dj_fact_count,
        "fact_old" to Res.array.spottyfly_dj_fact_old,
        "fact_liked" to Res.array.spottyfly_dj_fact_liked,
        "fact_new" to Res.array.spottyfly_dj_fact_new,
        "theme_favourites" to Res.array.spottyfly_dj_theme_favourites,
        "theme_forgotten" to Res.array.spottyfly_dj_theme_forgotten,
        "theme_liked" to Res.array.spottyfly_dj_theme_liked,
        "theme_spotlight" to Res.array.spottyfly_dj_theme_spotlight,
        "theme_versus" to Res.array.spottyfly_dj_theme_versus,
        "theme_letter" to Res.array.spottyfly_dj_theme_letter,
        "theme_word" to Res.array.spottyfly_dj_theme_word,
        "theme_short" to Res.array.spottyfly_dj_theme_short,
        "theme_long" to Res.array.spottyfly_dj_theme_long,
        "theme_oneword" to Res.array.spottyfly_dj_theme_oneword,
        "theme_numbers" to Res.array.spottyfly_dj_theme_numbers,
        "theme_once" to Res.array.spottyfly_dj_theme_once,
        "theme_unheard" to Res.array.spottyfly_dj_theme_unheard,
        "theme_chain" to Res.array.spottyfly_dj_theme_chain,
        "theme_brackets" to Res.array.spottyfly_dj_theme_brackets,
        "theme_hour" to Res.array.spottyfly_dj_theme_hour,
        "theme_wildcard" to Res.array.spottyfly_dj_theme_wildcard,
        "theme_fresh" to Res.array.spottyfly_dj_theme_fresh,
    )
}
