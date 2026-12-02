package com.nuvio.plus.feature.music

import com.nuvio.plus.core.navigation.AppRoute
import kotlinx.serialization.Serializable

/**
 * Primary Music discovery, charts, and search destination.
 */
@Serializable
data object MusicHomeRoute : AppRoute {
    override val title: String = "Music"
    override val navigationIdentity: String = "music_home"
}

/**
 * Full-screen audio player destination with synced lyrics, speed, and sleep timer controls.
 */
@Serializable
data object MusicPlayerRoute : AppRoute {
    override val title: String = "Now Playing"
    override val hidesNavigationBar: Boolean get() = true
    override val navigationIdentity: String = "music_player"
}
