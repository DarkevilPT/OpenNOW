package com.opencloudgaming.opennow.xbox

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Settings the standalone surface can actually honour.
 *
 * Every entry here changes something the app renders or requests. Options from the full OpenNOW app
 * that have no meaning without the streamer (codec, latency overlay, controller mapping, stream
 * quality, recording, and so on) are deliberately absent rather than shown disabled.
 */
internal enum class XboxAccent(val label: String, val primary: Color, val bright: Color) {
    Xbox("Xbox green", Color(0xFF107C10), Color(0xFF9BF00B)),
    Mint("OpenNOW mint", Color(0xFF2F9E63), Color(0xFF6AF0A0)),
    Lime("Lime", Color(0xFF5C8F1E), Color(0xFFC7EF6B)),
    Violet("Violet", Color(0xFF6A4FA8), Color(0xFFC7A4FF)),
    Coral("Coral", Color(0xFFB4503F), Color(0xFFFF8D7A)),
}

internal enum class PlayerMode(val label: String, val detail: String) {
    InApp("In the app", "The Xbox player runs inside OpenNOW, signed in once."),
    Browser("In the browser", "Hands the title to your browser or the Xbox app."),
}

internal enum class CardScale(val label: String, val railWidth: Int, val gridWidth: Int) {
    Compact("Compact", 112, 112),
    Comfortable("Comfortable", 132, 132),
    Large("Large", 156, 156),
}

/** Storefronts Xbox serves; `auto` follows the device locale. */
internal val MarketChoices = listOf(
    "auto" to "Automatic",
    "US" to "United States",
    "GB" to "United Kingdom",
    "PT" to "Portugal",
    "BR" to "Brazil",
    "ES" to "Spain",
    "FR" to "France",
    "DE" to "Germany",
    "IT" to "Italy",
    "NL" to "Netherlands",
    "CA" to "Canada",
    "MX" to "Mexico",
    "AU" to "Australia",
    "JP" to "Japan",
    "KR" to "Korea",
)

internal val LanguageChoices = listOf(
    "auto" to "Automatic",
    "en-US" to "English (US)",
    "en-GB" to "English (UK)",
    "pt-PT" to "Português (Portugal)",
    "pt-BR" to "Português (Brasil)",
    "es-ES" to "Español",
    "fr-FR" to "Français",
    "de-DE" to "Deutsch",
    "it-IT" to "Italiano",
    "nl-NL" to "Nederlands",
    "ja-JP" to "日本語",
)

internal class XboxSettings(context: Context) {
    private val prefs = context.getSharedPreferences("opennow.xbox.settings", Context.MODE_PRIVATE)

    private var accentState by mutableStateOf(
        XboxAccent.entries.firstOrNull { it.name == prefs.getString("accent", null) } ?: XboxAccent.Xbox,
    )
    private var marketState by mutableStateOf(prefs.getString("market", "auto").orEmpty().ifBlank { "auto" })
    private var languageState by mutableStateOf(prefs.getString("language", "auto").orEmpty().ifBlank { "auto" })
    private var playerModeState by mutableStateOf(
        PlayerMode.entries.firstOrNull { it.name == prefs.getString("playerMode", null) } ?: PlayerMode.InApp,
    )
    private var cardScaleState by mutableStateOf(
        CardScale.entries.firstOrNull { it.name == prefs.getString("cardScale", null) }
            ?: CardScale.Comfortable,
    )
    private var showTitlesState by mutableStateOf(prefs.getBoolean("showTitles", true))

    var accent: XboxAccent
        get() = accentState
        set(value) {
            accentState = value
            prefs.edit().putString("accent", value.name).apply()
        }

    var market: String
        get() = marketState
        set(value) {
            marketState = value
            prefs.edit().putString("market", value).apply()
        }

    var language: String
        get() = languageState
        set(value) {
            languageState = value
            prefs.edit().putString("language", value).apply()
        }

    var playerMode: PlayerMode
        get() = playerModeState
        set(value) {
            playerModeState = value
            prefs.edit().putString("playerMode", value.name).apply()
        }

    var cardScale: CardScale
        get() = cardScaleState
        set(value) {
            cardScaleState = value
            prefs.edit().putString("cardScale", value.name).apply()
        }

    var showTitles: Boolean
        get() = showTitlesState
        set(value) {
            showTitlesState = value
            prefs.edit().putBoolean("showTitles", value).apply()
        }

    val resolvedMarket: String
        get() = if (market == "auto") XboxApi.deviceMarket() else market

    val resolvedLanguage: String
        get() = if (language == "auto") XboxApi.deviceLanguage() else language
}

/** Favourite product ids. */
internal class XboxFavorites(context: Context) {
    private val prefs = context.getSharedPreferences("opennow.xbox.favorites", Context.MODE_PRIVATE)

    private var idsState by mutableStateOf(
        prefs.getStringSet("ids", null)?.toSet().orEmpty(),
    )

    val ids: Set<String>
        get() = idsState

    fun contains(productId: String): Boolean = productId in idsState

    fun toggle(productId: String) {
        idsState = if (productId in idsState) idsState - productId else idsState + productId
        prefs.edit().putStringSet("ids", idsState).apply()
    }
}
