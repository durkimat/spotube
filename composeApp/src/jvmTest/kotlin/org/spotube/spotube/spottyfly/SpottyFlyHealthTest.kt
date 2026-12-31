/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpottyFlyHealthTest {
    private var online = true
    private val health = SpottyFlyHealth(online = { online }, now = { 1L })

    private fun verdict() = healthVerdict(health.state.value["a"].orEmpty())

    @Test
    fun `nothing heard means no light`() = assertNull(verdict())

    @Test
    fun `partly working is amber and nothing working is red`() {
        health.failed("a", HealthAspect.Library, "something broke")
        assertEquals(HealthLight.Broken, verdict()!!.light)
        health.worked("a", HealthAspect.Search)
        assertEquals(HealthLight.Problem, verdict()!!.light)
        health.worked("a", HealthAspect.Library)
        assertEquals(HealthLight.Working, verdict()!!.light)
    }

    @Test
    fun `a refused sign-in is red even when search still answers`() {
        health.worked("a", HealthAspect.Search)
        health.failed("a", HealthAspect.Library, "Spotify GQL request failed with status code 401")
        assertEquals(HealthLight.Broken, verdict()!!.light)
        assertEquals(HealthCause.Refused, verdict()!!.cause)
    }

    @Test
    fun `a busy service is amber, though it asks for a sign-in`() {
        health.failed("a", HealthAspect.Playback, "temporarily blocked, LOGIN_REQUIRED: confirm you're not a bot")
        assertEquals(HealthLight.Problem, verdict()!!.light)
        assertEquals(HealthCause.Busy, verdict()!!.cause)
    }

    @Test
    fun `being offline blames nobody`() {
        health.worked("a", HealthAspect.Search)
        online = false
        health.failed("a", HealthAspect.Search, "unable to resolve host")
        assertEquals(HealthLight.Working, verdict()!!.light)
    }
}
