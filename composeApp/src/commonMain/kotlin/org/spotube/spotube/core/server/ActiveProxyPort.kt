package org.spotube.spotube.core.server

import kotlin.concurrent.Volatile

/**
 * The port the playback proxy really got. It differs from the one in the settings when that one was
 * taken, and track addresses built with the wrong port never play.
 */
object ActiveProxyPort {
    @Volatile
    var value: Int? = null
}
