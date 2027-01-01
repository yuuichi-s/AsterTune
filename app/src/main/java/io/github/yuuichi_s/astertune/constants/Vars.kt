package io.github.yuuichi_s.astertune.constants

import android.os.Build
import androidx.media3.exoplayer.DefaultRenderersFactory
import io.github.yuuichi_s.astertune.BuildConfig

/**
 * Feature flags
 */

/**
 * Whether the FFmpeg audio decoder (nextlib, bundled in the "full" flavor's prebuilt AAR) is
 * available. Tag extraction no longer depends on this — it uses TagLib in every flavor. This
 * flag now only gates the extended-codec playback decoder (e.g. ALAC/APE/WavPack/DSD).
 */
const val ENABLE_FFMETADATAEX = BuildConfig.FLAVOR == "full"

/**
 * Default audio decoder mode, depending on flavor.
 *
 * The "full" flavor bundles the FFmpeg decoders, so default to falling back to them for
 * formats the system cannot decode (e.g. ALAC). The "core" flavor has no FFmpeg decoders,
 * so it stays on system-only. This is read-time only and is never persisted, so an explicit
 * user choice always wins and the shared preference is not polluted across flavors.
 */
val DEFAULT_AUDIO_DECODER = if (ENABLE_FFMETADATAEX) {
    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
} else {
    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
}


/**
 * Extra configuration
 */

// maximum concurrent image resolution jobs
const val MAX_COIL_JOBS = 16

// maximum concurrent download jobs allowed
const val MAX_DL_JOBS = 5

// maximum concurrent scanner jobs allowed
const val MAX_LM_SCANNER_JOBS = 7 // 1 dispatcher + 6 workers

// parallelism limit for library/account sync
const val MAX_YTM_SYNC_JOBS = 3

// parallelism limit for the YouTube Music content dispatcher
const val MAX_YTM_CONTENT_JOBS = 16


/**
 * Constants
 */

/** Minimum interval between successful automatic scans. */
const val AUTO_SCAN_COOLDOWN = 39600000L // 11 hours

/**
 * Minimum interval between automatic scan attempts, regardless of outcome.
 * Must be less than [AUTO_SCAN_COOLDOWN].
 */
const val AUTO_SCAN_SOFT_COOLDOWN = 7200000L // 2 hours
const val LYRIC_FETCH_TIMEOUT = 60000L
const val SNACKBAR_VERY_SHORT = 2000L

/**
 * 5: pre 0.10.0-rc1
 * 6: 0.10.0-rc1 +
 */
const val OOBE_VERSION = 5

const val SCANNER_OWNER_DL = 32
const val SCANNER_OWNER_LM = 1
const val SCANNER_OWNER_M3U = 2

const val SYNC_CD_SECONDS = 24L * 60 * 60

const val MAX_PLAYER_CONSECUTIVE_ERR = 3

/**
 * Misc weird constants
 */

val DEFAULT_PLAYER_BACKGROUND =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PlayerBackgroundStyle.BLUR else PlayerBackgroundStyle.GRADIENT

val scannerWhitelistExts = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    listOf("dsf", "dff", "xm", "mod", "tta", "ape", "wv")
} else {
    listOf("opus", "dsf", "dff", "xm", "mod", "tta", "ape", "wv")
}

/** MIME types of M3U playlists and of AIFF and WMA audio, which the player cannot read. */
val scannerExcludedMimeTypes = setOf("audio/x-mpegurl", "audio/x-aiff", "audio/x-ms-wma")


/**
 * Debug
 */
// crash at first extractor scanner error. Currently not implemented
const val SCANNER_CRASH_AT_FIRST_ERROR = false

// true will not use multithreading for scanner
const val SYNC_SCANNER = false

// enable verbose debugging details for scanner
const val SCANNER_DEBUG = false

// enable verbose debugging details for extractor
const val EXTRACTOR_DEBUG = false

// enable printing of *ALL* data that extractor reads
const val DEBUG_SAVE_OUTPUT = false // ignored (will be false) when EXTRACTOR_DEBUG IS false

const val QUEUE_DEBUG = false

// enable verbose debugging details for the player and queue UI
const val PLAYER_DEBUG = false

// enable verbose debugging details for library/account sync
const val SYNC_DEBUG = false

// enable verbose debugging details for the download manager
const val DOWNLOAD_DEBUG = false

// enable verbose debugging details for the playback service
const val SERVICE_DEBUG = false

// enable verbose debugging details for PoToken generation
const val POTOKEN_DEBUG = false

// enable verbose debugging details for miscellaneous UI screens
const val UI_DEBUG = false

// enable verbose debugging details for manual lyrics searches
const val LYRICS_DEBUG = false

// log every SQL statement Room executes, with its bind arguments
const val DB_QUERY_DEBUG = false

// log image request sources, load timings, and artwork sizes
const val IMAGE_DEBUG = false

// log Last.fm scrobble metadata and batch submission results
const val LASTFM_DEBUG = false
