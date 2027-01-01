/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Our own line icons for the bottom bar, outlined at rest and filled when selected. */
internal object SpottyFlyIcons {
    private fun icon(name: String, path: String, filled: Boolean = false, width: Float = 2f) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = addPathNodes(path),
            fill = if (filled) SolidColor(Color.Black) else null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()

    private const val HOUSE = "M3 10.5 L12 3 L21 10.5 V21 H14.5 V15 H9.5 V21 H3 Z"
    private const val LENS = "M4 10.5 a6.5 6.5 0 1 0 13 0 a6.5 6.5 0 1 0 -13 0 M15.5 15.5 L21 21"
    private const val SHELVES = "M4 3 V21 M10 3 V21 M15 4 L20.5 20.5"

    // Player and page controls: solid, single-colour shapes that read at a glance.
    val Play = icon("play", "M7 4 L20 12 L7 20 Z", filled = true, width = 1.5f)
    val Pause = icon("pause", "M6 4 H9.5 V20 H6 Z M14.5 4 H18 V20 H14.5 Z", filled = true, width = 1.5f)
    val Stop = icon("stop", "M6 6 H18 V18 H6 Z", filled = true, width = 1.5f)
    val Next = icon("next", "M5 5 L15 12 L5 19 Z M18 5 V19", filled = true)
    val Previous = icon("previous", "M19 5 L9 12 L19 19 Z M6 5 V19", filled = true)
    val Shuffle = icon("shuffle", "M3 7 H6 C11 7 12 17 17 17 H21 M18 14 L21 17 L18 20 M3 17 H6 C8 17 9.3 15.6 10.3 14 M13 10 C14 8.400 15.3 7 17 7 H21 M18 4 L21 7 L18 10")
    private const val LOOP = "M4 12 V11 A4 4 0 0 1 8 7 H19 M16 4 L19 7 L16 10 M20 12 V13 A4 4 0 0 1 16 17 H5 M8 14 L5 17 L8 20"
    val Repeat = icon("repeat", LOOP)
    val RepeatOne = icon("repeatOne", "$LOOP M11 10.8 L12.5 10 V14.5", width = 1.8f)
    val Lyrics = icon("lyrics", "M4 6 H20 M4 11 H20 M4 16 H14", width = 2f)
    val Queue = icon("queue", "M5 4 H19 V10 H5 Z M4 15 H20 M4 20 H20")
    val Devices = icon("devices", "M10 3 H20 V21 H10 Z M15 16 a2 2 0 1 0 0.01 0 M15 7 h0.01 M7 6 H3 V17 H7")
    val Share = icon("share", "M12 15 V4 M8 7.5 L12 3.5 L16 7.5 M8 10.5 H5.5 V20 H18.5 V10.5 H16", width = 1.8f)
    val Jam = icon("jam", "M9 5 a3.2 3.2 0 1 0 0.01 0 Z M3 19 c0 -3.6 2.7 -5.6 6 -5.6 s6 2 6 5.6 M16 5.5 a3 3 0 0 1 0 5.8 M17.5 13.8 c2.2 0.6 3.5 2.5 3.5 5.2", width = 1.8f)
    val Down = icon("down", "M5 9 L12 16 L19 9", width = 2.4f)
    val Back = icon("back", "M20 12 H4 M11 5 L4 12 L11 19", width = 2.2f)
    val More = icon("more", "M5 12 h0.01 M12 12 h0.01 M19 12 h0.01", width = 3.6f)
    val Add = icon("add", "M12 3 a9 9 0 1 0 0.01 0 Z M12 8 V16 M8 12 H16", width = 1.8f)
    val Added = icon("added", "M12 3 a9 9 0 1 0 0.01 0 Z M8 12.3 L11 15.2 L16.3 9.5", width = 2f)
    private const val HEART = "M12 20 C6 16 3 12.7 3 9 A4.6 4.6 0 0 1 12 7.2 A4.6 4.6 0 0 1 21 9 C21 12.7 18 16 12 20 Z"
    val Like = icon("like", HEART)
    val Liked = icon("liked", HEART, filled = true)
    /** A moon with z's rising from it: the sleep timer. */
    val Snooze = icon(
        "snooze",
        "M14.5 16.5 A7 7 0 0 1 7.5 7 A7.5 7.5 0 1 0 17 18.5 A7 7 0 0 1 14.5 16.5 Z M11.5 8.5 H14.5 L11.5 12 H14.5 M16 2.5 H21.5 L16 8.5 H21.5",
        width = 1.8f,
    )
    val Book = icon("book", "M3 5 C6 4 9.5 4.5 12 6.5 C14.5 4.5 18 4 21 5 V19 C18 18 14.5 18.5 12 20.5 C9.5 18.5 6 18 3 19 Z M12 6.5 V20.5", width = 1.8f)
    val Sync = icon(
        "sync", "M19.5 10 C18.5 6.5 15.5 4.5 12 4.5 C9.5 4.5 7.3 5.7 6 7.5 M5.5 3.5 V8 H10 " +
            "M4.5 14 C5.5 17.5 8.5 19.5 12 19.5 C14.5 19.5 16.7 18.3 18 16.5 M18.5 20.5 V16 H14",
    )
    val Pin = icon("pin", "M8 3 H16 M9.5 3 V10 L6.5 14 H17.5 L14.5 10 V3 M12 14 V21")
    val Info = icon("info", "M12 3 a9 9 0 1 0 0.01 0 Z M12 11 V16.5 M12 7.6 h0.01", width = 1.8f)
    val Clock = icon("clock", "M12 3 a9 9 0 1 0 0.01 0 Z M12 7.5 V12 L15.5 14", width = 1.8f)
    val Moon = icon("moon", "M20 14.5 A8 8 0 0 1 9.5 4 A8 8 0 1 0 20 14.5 Z", width = 1.8f)
    // The number of seconds is written inside these.
    val SkipBack = icon("skipBack", "M4 4 V9 H9 M4.6 9 A8 8 0 1 1 4 13", width = 1.8f)
    val SkipForward = icon("skipForward", "M20 4 V9 H15 M19.4 9 A8 8 0 1 0 20 13", width = 1.8f)
    val Record = icon("record", "M12 3 a9 9 0 1 0 0.01 0 Z M12 10 a2 2 0 1 0 0.01 0 Z", width = 1.8f)
    val Sliders = icon("sliders", "M6 4 V20 M12 4 V20 M18 4 V20 M4 9 H8 M10 15 H14 M16 8 H20", width = 1.8f)
    val Swap = icon("swap", "M4 8 H19 M15 4 L19 8 L15 12 M20 16 H5 M9 12 L5 16 L9 20", width = 1.8f)
    val Expand = icon("expand", "M14 4 H20 V10 M20 4 L13 11 M10 20 H4 V14 M4 20 L11 13", width = 1.8f)
    val Check = icon("check", "M7 12.3 L10.5 15.7 L17 9", width = 2.6f)
    val Download = icon("download", "M12 3 a9 9 0 1 0 0.01 0 Z M12 7.5 V16 M8.5 12.8 L12 16.3 L15.5 12.8", width = 1.8f)
    val Close = icon("close", "M6 6 L18 18 M18 6 L6 18")
    val Find = icon("find", LENS)
    val Edit = icon("edit", "M4 20 V16 L16 4 L20 8 L8 20 Z M13.5 6.5 L17.5 10.5", width = 1.8f)

    val Sort = icon("sort", "M8 20 V4 M4 8 L8 4 L12 8 M16 4 V20 M12 16 L16 20 L20 16")
    val Trash = icon("trash", "M4 7 H20 M9 7 V4 H15 V7 M6 7 L7 21 H17 L18 7 M10 11 V17 M14 11 V17", width = 1.8f)

    // For screens taken from Spotube.
    private val Person = icon("person", "M12 4 a4 4 0 1 0 0.01 0 Z M4 20 c0 -4 3.6 -6 8 -6 s8 2 8 6", width = 1.8f)
    private val Note = icon("note", "M9 18 V5 L19 3 V16 M6.5 16 a2.5 2.5 0 1 0 0.01 0 Z M16.5 14 a2.5 2.5 0 1 0 0.01 0 Z", width = 1.8f)
    private val Playlist = icon("playlist", "M4 6 H20 M4 11 H20 M4 16 H11 M17 13 V21 M13 17 H21", width = 1.8f)
    private val Block = icon("block", "M12 3 a9 9 0 1 0 0.01 0 Z M5.7 5.7 L18.3 18.3", width = 1.8f)
    private val Folder = icon("folder", "M3 6 H9 L11 8.5 H21 V19 H3 Z", width = 1.8f)
    private val FolderAdd = icon("folderAdd", "M3 6 H9 L11 8.5 H21 V19 H3 Z M12 11 V17 M9 14 H15", width = 1.8f)
    private val Document = icon("document", "M6 3 H14 L19 8 V21 H6 Z M14 3 V8 H19 M9 13 H16 M9 17 H16", width = 1.8f)
    private val Globe = icon("globe", "M12 3 a9 9 0 1 0 0.01 0 Z M3 12 H21 M12 3 C7 8 7 16 12 21 C17 16 17 8 12 3", width = 1.6f)
    private val Link = icon("link", "M10 14 L14 10 M8 11 L6 13 a3.5 3.5 0 0 0 5 5 L13 16 M11 8 L13 6 a3.5 3.5 0 0 1 5 5 L16 13", width = 1.8f)
    private val Box = icon("box", "M4 7.5 L12 3 L20 7.5 V16.5 L12 21 L4 16.5 Z M4 7.5 L12 12 L20 7.5 M12 12 V21", width = 1.8f)
    private val Server = icon("server", "M4 4 H20 V10 H4 Z M4 14 H20 V20 H4 Z M7.5 7 h0.01 M7.5 17 h0.01", width = 1.8f)
    private val Speaker = icon("speaker", "M4 9 H8 L13 5 V19 L8 15 H4 Z M16.5 9 a4 4 0 0 1 0 6 M19 6.5 a8 8 0 0 1 0 11", width = 1.8f)
    private val VolumeLow = icon("volumeLow", "M4 9 H8 L13 5 V19 L8 15 H4 Z M16.5 9 a4 4 0 0 1 0 6", width = 1.8f)
    private val VolumeOff = icon("volumeOff", "M4 9 H8 L13 5 V19 L8 15 H4 Z M16.5 9.5 L21.5 14.5 M21.5 9.5 L16.5 14.5", width = 1.8f)
    private val Headphones = icon("headphones", "M4 18 V12 a8 8 0 0 1 16 0 V18 M4 14 H7 V20 H4 Z M17 14 H20 V20 H17 Z", width = 1.8f)
    private val Bluetooth = icon("bluetooth", "M7 7.5 L17 16.5 L12 21 V3 L17 7.5 L7 16.5", width = 1.8f)
    private val Eye = icon("eye", "M2.5 12 C5 7 8.5 5.5 12 5.5 S19 7 21.5 12 C19 17 15.500 18.5 12 18.500 S5 17 2.5 12 Z M12 9 a3 3 0 1 0 0.01 0 Z", width = 1.8f)
    private val Wifi = icon("wifi", "M3 9.5 a13 13 0 0 1 18 0 M6 13 a8.5 8.5 0 0 1 12 0 M9 16.3 a4.5 4.5 0 0 1 6 0 M12 19.5 h0.01", width = 1.8f)
    private val Drop = icon("drop", "M12 3 C8 8 6 11 6 14.5 a6 6 0 0 0 12 0 C18 11 16 8 12 3 Z", width = 1.8f)
    private val Handle = icon("handle", "M5 9 H19 M5 15 H19")
    private val Upload = icon("upload", "M12 3 a9 9 0 1 0 0.01 0 Z M12 16.500 V8 M8.500 11.200 L12 7.700 L15.500 11.200", width = 1.8f)

    /**
     * Stands in for the app's two-tone icons wherever SpottyFly is in use, so menus and sheets
     * match the player.
     */
    fun replacing(icon: ImageVector): ImageVector = when (icon.name) {
        "IconsaxPlay", "IconsaxPlayCircle2" -> Play
        "IconsaxPause", "IconsaxPauseCircle" -> Pause
        "IconsaxNext" -> Next
        "IconsaxPrevious" -> Previous
        "IconsaxShuffle" -> Shuffle
        "Iconsax3DotsMore" -> More
        "IconsaxMusicFilter" -> Queue
        "IconsaxSort" -> Sort
        "IconsaxTrash" -> Trash
        "IconsaxHeart" -> Like
        "IconsaxHeart2" -> Liked
        "InconsaxClock" -> Clock
        "IconsaxCd" -> Record
        "IconsaxVerticalSetting" -> Sliders
        "SwapHorizontal2" -> Swap
        "IconsaxArrowSquareUp" -> Expand
        "ArrowLeft3" -> Back
        "IconsaxArrowDown4" -> Down
        "IconsaxAddSquare" -> Add
        "IconsaxCloseSquare" -> Close
        "IconsaxDirectboxReceive" -> Download
        "IconsaxSearch", "IconsaxSearchNormal", "IconsaxSearchBroken" -> Find
        "IconsaxHome" -> Home
        "IconsaxShare" -> Share
        "IconsaxRepeatMusic", "IconsaxRepeateMusic", "IconsaxRepeatArrow" -> Repeat
        "IconsaxRepeateOne" -> RepeatOne
        "IconsaxAdd", "IconsaxBoxAdd" -> Create
        "IconsaxCheckCircle" -> Added
        "IconsaxEdit" -> Edit
        "User" -> Person
        "IconsaxMusic", "IconsaxMusicCircle", "IconsaxMusicPlay" -> Note
        "IconsaxMusicPlaylist" -> Playlist
        "IconsaxMusicLibrary", "IconsaxMusicDashboard" -> Library
        "IconsaxMusicSquareRemove", "IconsaxMusicSquareRemoveFilled", "IconsaxUserRemove",
        "IconsaxForbidden", "IconsaxStopCircle" -> Block
        "IconsaxRefreshRight" -> Sync
        "IconsaxInformation" -> Info
        "IconsaxSetting2", "IconsaxSetting" -> Sliders
        "IconsaxFilterSearch" -> Find
        "IconsaxFolder", "IconsaxFolderOpen" -> Folder
        "IconsaxFolderAdd" -> FolderAdd
        "IconsaxDocumentText" -> Document
        "IconsaxDocumentDownload", "IconsaxImportArrow2", "IconsaxImportArrow2Bulk" -> Download
        "IconsaxExportArrowBulk" -> Upload
        "IconsaxGlobe", "IconsaxLanguageSquare" -> Globe
        "IconsaxLink" -> Link
        "IconsaxBox" -> Box
        "CustomServer", "PhosphorDatabaseDuotone" -> Server
        "IconsaxSound", "IconsaxSoundTwotone", "IconsaxSpeaker", "IconsaxVolumeHigh" -> Speaker
        "IconsaxVolumeLow" -> VolumeLow
        "IconsaxVolumeCross" -> VolumeOff
        "IconsaxHeadphone" -> Headphones
        "IconsaxBluetooth" -> Bluetooth
        "IconsaxMirroringScreen", "IconsaxMirrorScreenRegular", "IconsaxMonitor", "IconsaxAirdrop",
        "IconsaxExternalDrive" -> Devices
        "IconsaxEye" -> Eye
        "IconsaxWifiSquare" -> Wifi
        "IconsaxColorSwatch", "IconsaxMagic" -> Drop
        "IconsaxDragHandle" -> Handle
        "IconsaxMoon" -> Moon
        "IconsaxTextalignLeft" -> Lyrics
        "IconsaxSidebarLeftBroken", "IconsaxSidebarRightBroken" -> Rows
        "FluentDismiss" -> Close
        else -> icon
    }

    private const val SET = "M3.5 9.5 H20.5 V20 H3.5 Z M7 9.5 L17 3.5 M15.5 12.8 a2 2 0 1 0 0.01 0 M7 13.5 H10 M7 16.5 H10"
    val Radio = icon("radio", SET, width = 1.8f)
    val RadioSelected = icon("radioSelected", SET, width = 2.6f)
    val Home = icon("home", HOUSE)
    val HomeSelected = icon("homeSelected", HOUSE, filled = true)
    val Search = icon("search", LENS)
    val SearchSelected = icon("searchSelected", LENS, width = 3f)
    val Library = icon("library", SHELVES)
    val LibrarySelected = icon("librarySelected", SHELVES, width = 3f)
    val Create = icon("create", "M12 4 V20 M4 12 H20")
    val Grid = icon("grid", "M4 4 H10 V10 H4 Z M14 4 H20 V10 H14 Z M4 14 H10 V20 H4 Z M14 14 H20 V20 H14 Z")
    val Rows = icon("rows", "M9 6 H20 M9 12 H20 M9 18 H20 M4 6 H4.5 M4 12 H4.5 M4 18 H4.5")
}
