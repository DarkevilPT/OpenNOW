package com.opencloudgaming.opennow.xbox

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Xbox Cloud Gaming services.
 *
 * Sign-in uses Microsoft's device-code flow, so no password ever reaches the app. The catalog is
 * the same one play.xbox.com renders: shelf GUIDs from the Game Pass catalog service, hydrated
 * product details, and the storefront autosuggest endpoint for search. Streaming stays in the Xbox
 * web player; the app only builds a validated launch link.
 */
internal object XboxApi {
    private const val CLIENT_ID = "000000004C12AE6F"
    private const val SCOPE = "service::user.auth.xboxlive.com::MBI_SSL"
    private const val VERIFICATION_URI = "https://www.microsoft.com/link"
    private const val CATALOG = "https://catalog.gamepass.com"
    private const val DISPLAY_CATALOG = "https://displaycatalog.mp.microsoft.com"
    private const val PLAYER = "https://play.xbox.com"
    private const val MS_CV = "Vv/EvHKpi6ljo23Os1JK1+.0"

    /**
     * The published shelf ids the player requests. The friendly keys (`most-popular`) are rejected
     * by the catalog service; only these GUIDs answer with products.
     */
    internal val galleries = listOf(
        XboxGallery("most-popular", "e7590b22-e299-44db-ae22-25c61405454c", "Most popular"),
        XboxGallery("all-games", "29a81209-df6f-41fd-a528-2ae6b91f719c", "All cloud games"),
        XboxGallery("recently-added", "44a55037-770f-4bbf-bde5-a9fa27dba1da", "Recently added"),
        XboxGallery("leaving-soon", "393f05bf-e596-4ef6-9487-6d4fa0eab987", "Leaving soon"),
        XboxGallery("touch", "9c86f07a-f3e8-45ad-82a0-a1f759597059", "Touch controls"),
        XboxGallery("native-mkb", "8fa264dd-124f-4af3-97e8-596fcdf4b486", "Keyboard and mouse"),
    )

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** Device storefront, with the US catalog as the fallback for markets Xbox does not serve. */
    internal fun deviceMarket(): String = Locale.getDefault().country.ifBlank { "US" }.uppercase(Locale.ROOT)

    internal fun deviceLanguage(): String {
        val locale = Locale.getDefault()
        val tag = locale.toLanguageTag()
        return if (tag.isBlank() || tag == "und") "en-US" else tag
    }

    internal suspend fun fetchGallery(
        gallery: XboxGallery,
        market: String,
        language: String,
        page: Int,
        pageSize: Int,
    ): XboxPage = withContext(Dispatchers.IO) {
        var shelf = shelfIds(gallery.sigl, market, language)
        if (shelf.ids.isEmpty() && market != "US") {
            shelf = shelfIds(gallery.sigl, "US", "en-US")
        }
        val ids = shelf.ids
        val start = (page.coerceAtLeast(0) * pageSize).coerceAtMost(ids.size)
        val slice = ids.subList(start, (start + pageSize).coerceAtMost(ids.size))
        val titles = hydrate(slice, market, language)
        XboxPage(
            titles = titles,
            total = ids.size,
            hasMore = start + pageSize < ids.size,
            title = shelf.title.ifBlank { gallery.label },
        )
    }

    internal suspend fun search(query: String, market: String, language: String): List<XboxTitle> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()
            val url = "$DISPLAY_CATALOG/v7.0/productFamilies/autosuggest" +
                "?market=$market&languages=$language&productFamilyNames=Games" +
                "&query=" + URLEncoder.encode(trimmed, "UTF-8")
            val body = getJson(url) ?: return@withContext emptyList()
            val results = body.optJSONArray("Results") ?: JSONArray()
            val ids = mutableListOf<String>()
            for (i in 0 until results.length()) {
                val products = results.optJSONObject(i)?.optJSONArray("Products") ?: continue
                for (p in 0 until products.length()) {
                    val id = products.optJSONObject(p)?.optString("ProductId").orEmpty().trim()
                    if (id.isNotEmpty() && id !in ids) ids.add(id)
                }
            }
            hydrate(ids.take(40), market, language).filter { it.cloudPlayable }
        }

    /** The catalog localizes the shelf title in the same answer that lists its products. */
    private fun shelfIds(sigl: String, market: String, language: String): ShelfResult {
        val url = "$CATALOG/sigls/v3?id=$sigl&market=$market&language=$language" +
            "&subscriptionContext=none&platformContext=PC"
        val body = getJsonArray(url) ?: return ShelfResult("", emptyList())
        val ids = mutableListOf<String>()
        var title = ""
        for (i in 0 until body.length()) {
            val entry = body.optJSONObject(i) ?: continue
            val id = entry.optString("id").trim()
            if (id.isNotEmpty()) {
                if (id !in ids) ids.add(id)
            } else if (title.isBlank()) {
                title = entry.optString("title").trim()
            }
        }
        return ShelfResult(title, ids)
    }

    private data class ShelfResult(val title: String, val ids: List<String>)

    internal suspend fun hydrate(
        ids: List<String>,
        market: String,
        language: String,
    ): List<XboxTitle> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val titles = mutableListOf<XboxTitle>()
        ids.chunked(20).forEach { chunk ->
            val payload = JSONObject().put("Products", JSONArray(chunk))
            val request = Request.Builder()
                .url("$CATALOG/v3/products?market=$market&language=$language&hydration=RemoteHighSapphire0")
                .header("MS-CV", MS_CV)
                .header("Calling-App-Name", "Xbox Cloud Gaming Web")
                .header("Calling-App-Version", "24.1.51")
                .post(payload.toString().toRequestBody(JSON))
                .build()
            val body = runCatching {
                client.newCall(request).execute().use { it.body.string() }
            }.getOrNull() ?: return@forEach
            val products = runCatching { JSONObject(body).optJSONObject("Products") }.getOrNull()
                ?: return@forEach
            chunk.forEach { id ->
                products.optJSONObject(id)?.let { titles.add(parseTitle(id, it)) }
            }
        }
        titles
    }

    private fun parseTitle(productId: String, product: JSONObject): XboxTitle {
        fun text(key: String) = product.optString(key).trim()
        fun image(key: String): String {
            val raw = product.optJSONObject(key)?.optString("URL").orEmpty().trim()
            return when {
                raw.isEmpty() -> ""
                raw.startsWith("//") -> "https:$raw"
                else -> raw
            }
        }
        fun strings(key: String): List<String> {
            val array = product.optJSONArray(key) ?: return emptyList()
            return (0 until array.length()).mapNotNull { index ->
                array.optString(index).trim().takeIf { it.isNotEmpty() }
            }
        }

        val inputs = mutableListOf<String>()
        product.optJSONObject("XCloudOfferings")?.let { offerings ->
            val keys = offerings.keys()
            while (keys.hasNext()) {
                offerings.optJSONObject(keys.next())?.optJSONArray("SupportedInputTypes")?.let { array ->
                    for (index in 0 until array.length()) {
                        val value = array.optString(index).lowercase(Locale.ROOT)
                        if (value.isNotEmpty() && value !in inputs) inputs.add(value)
                    }
                }
            }
        }
        if (inputs.isEmpty()) inputs.add("controller")

        val screenshots = mutableListOf<String>()
        product.optJSONArray("Screenshots")?.let { array ->
            for (index in 0 until array.length()) {
                val raw = array.optJSONObject(index)?.optString("URL").orEmpty().trim()
                if (raw.startsWith("//")) screenshots.add("https:$raw") else if (raw.isNotEmpty()) screenshots.add(raw)
            }
        }

        return XboxTitle(
            productId = productId,
            title = text("ProductTitle"),
            publisher = text("PublisherName"),
            developer = text("DeveloperName"),
            description = text("ProductDescription"),
            shortDescription = text("ProductDescriptionShort"),
            posterUrl = image("Image_Poster"),
            heroUrl = image("Image_Hero"),
            tileUrl = image("Image_Tile"),
            screenshots = screenshots,
            inputs = inputs,
            categories = strings("Categories"),
            rating = text("ContentRating"),
            releaseDate = text("OriginalReleaseDate"),
            cloudPlayable = strings("AvailablePlatforms").any { it.equals("XCloud", true) },
        )
    }

    private fun getJson(url: String): JSONObject? = runCatching {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            JSONObject(response.body.string())
        }
    }.getOrNull()

    private fun getJsonArray(url: String): JSONArray? = runCatching {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            JSONArray(response.body.string())
        }
    }.getOrNull()

    internal suspend fun startDeviceLogin(): XboxDeviceLogin = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("client_id", CLIENT_ID)
            .add("scope", SCOPE)
            .add("response_type", "device_code")
            .add("response_mode", "query")
            .build()
        val request = Request.Builder()
            .url("https://login.live.com/oauth20_connect.srf")
            .header("Accept", "application/json")
            .post(form)
            .build()
        val raw = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Microsoft sign-in answered ${response.code}")
            response.body.string()
        }
        val body = JSONObject(raw)
        XboxDeviceLogin(
            userCode = body.optString("user_code").trim(),
            deviceCode = body.optString("device_code"),
            verificationUri = body.optString("verification_uri").ifBlank { VERIFICATION_URI },
            intervalSeconds = body.optInt("interval", 5),
            expiresInSeconds = body.optInt("expires_in", 900),
        )
    }

    internal sealed interface PollResult {
        data object Pending : PollResult
        data class SignedIn(val account: XboxAccount) : PollResult
        data class Failed(val message: String) : PollResult
    }

    internal suspend fun pollDeviceLogin(login: XboxDeviceLogin): PollResult =
        withContext(Dispatchers.IO) {
            val form = FormBody.Builder()
                .add("client_id", CLIENT_ID)
                .add("device_code", login.deviceCode)
                .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                .build()
            val request = Request.Builder()
                .url("https://login.live.com/oauth20_token.srf")
                .header("Accept", "application/json")
                .post(form)
                .build()
            val raw = runCatching {
                client.newCall(request).execute().use { it.body.string() }
            }.getOrElse { failure ->
                return@withContext PollResult.Failed(failure.message ?: "Could not reach Microsoft sign-in.")
            }
            val body = runCatching { JSONObject(raw) }.getOrNull()
                ?: return@withContext PollResult.Failed("Microsoft sign-in answered unexpectedly.")
            val accessToken = body.optString("access_token")
            if (accessToken.isBlank()) {
                return@withContext when (val error = body.optString("error")) {
                    "authorization_pending", "slow_down" -> PollResult.Pending
                    "expired_token", "code_expired" ->
                        PollResult.Failed("The sign-in code expired. Start the sign-in again.")
                    "authorization_declined" ->
                        PollResult.Failed("The sign-in was declined in the browser.")
                    else -> PollResult.Failed(
                        body.optString("error_description").substringBefore(" Trace ID")
                            .ifBlank { "Microsoft sign-in failed ($error)." },
                    )
                }
            }
            val refreshToken = body.optString("refresh_token")
            runCatching { completeLogin(accessToken, refreshToken) }
                .fold(
                    onSuccess = { PollResult.SignedIn(it) },
                    onFailure = { PollResult.Failed(it.message ?: "Xbox Live rejected the sign-in.") },
                )
        }

    private fun completeLogin(accessToken: String, refreshToken: String): XboxAccount {
        // The Microsoft access token is a ticket for user.auth.xboxlive.com. XSTS rejects it
        // directly, so exchange it for an Xbox user token first.
        val userAuthBody = JSONObject()
            .put("RelyingParty", "http://auth.xboxlive.com")
            .put("TokenType", "JWT")
            .put(
                "Properties",
                JSONObject()
                    .put("AuthMethod", "RPS")
                    .put("SiteName", "user.auth.xboxlive.com")
                    .put("RpsTicket", "d=$accessToken"),
            )
        val userAuth = postJson(
            "https://user.auth.xboxlive.com/user/authenticate",
            userAuthBody,
            mapOf("x-xbl-contract-version" to "1"),
        ) ?: error("Xbox Live did not accept the Microsoft sign-in.")
        val userToken = userAuth.optString("Token").ifBlank {
            error("Xbox Live did not accept the Microsoft sign-in.")
        }

        val xstsBody = JSONObject()
            .put(
                "Properties",
                JSONObject()
                    .put("SandboxId", "RETAIL")
                    .put("UserTokens", JSONArray(listOf(userToken))),
            )
            .put("RelyingParty", "http://xboxlive.com")
            .put("TokenType", "JWT")
            .put("AppId", CLIENT_ID)
        val xsts = postJson(
            "https://xsts.auth.xboxlive.com/xsts/authorize",
            xstsBody,
            mapOf("x-xbl-contract-version" to "1"),
        ) ?: error("Xbox Live rejected the sign-in.")
        val token = xsts.optString("Token")
        if (token.isBlank()) error(xstsErrorText(xsts.optLong("XErr", 0L).takeIf { it != 0L }))
        val userHash = xsts.optJSONObject("DisplayClaims")
            ?.optJSONArray("xui")
            ?.optJSONObject(0)
            ?.optString("uhs")
            .orEmpty()
        if (userHash.isBlank()) error("Xbox Live did not return a user hash.")

        val profile = runCatching {
            val request = Request.Builder()
                .url(
                    "https://profile.xboxlive.com/users/me/profile/settings" +
                        "?settings=Gamertag%2CGamerscore%2CGameDisplayPicRaw",
                )
                .header("Authorization", "XBL3.0 x=$userHash;$token")
                .header("x-xbl-contract-version", "3")
                .header("Accept", "application/json")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else JSONObject(response.body.string())
            }
        }.getOrNull()

        val user = profile?.optJSONArray("profileUsers")?.optJSONObject(0)
        fun setting(id: String): String {
            val settings = user?.optJSONArray("settings") ?: return ""
            for (index in 0 until settings.length()) {
                val entry = settings.optJSONObject(index) ?: continue
                if (entry.optString("id") == id) return entry.optString("value")
            }
            return ""
        }

        return XboxAccount(
            xuid = user?.optString("id").orEmpty().ifBlank { userHash },
            gamertag = setting("Gamertag"),
            gamerpic = setting("GameDisplayPicRaw"),
            gamerscore = setting("Gamerscore"),
            refreshToken = refreshToken,
        )
    }

    private fun postJson(url: String, body: JSONObject, headers: Map<String, String>): JSONObject? =
        runCatching {
            val builder = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .post(body.toString().toRequestBody(JSON))
            headers.forEach { (key, value) -> builder.header(key, value) }
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) null else JSONObject(response.body.string())
            }
        }.getOrNull()

    private fun xstsErrorText(code: Long?): String = when (code) {
        2148916233L -> "That Microsoft account has no Xbox profile."
        2148916235L -> "Xbox Live is not available in this region."
        2148916238L -> "That account is managed by a family group."
        null -> "Xbox Live rejected the sign-in."
        else -> "Xbox Live rejected the sign-in (XErr $code)."
    }

    internal fun playerUrl(productId: String, slug: String): String {
        val id = productId.trim().uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        require(id.isNotEmpty()) { "Invalid Xbox product id" }
        val safeSlug = slug.trim().ifEmpty { "game" }.take(128)
        return "$PLAYER/play/games/$safeSlug/$id"
    }

    internal fun slugFor(title: XboxTitle): String =
        title.title.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifEmpty { title.productId.lowercase(Locale.ROOT) }

    private val JSON = "application/json".toMediaType()
}

internal data class XboxGallery(val key: String, val sigl: String, val label: String)

internal data class XboxTitle(
    val productId: String,
    val title: String,
    val publisher: String,
    val developer: String,
    val description: String,
    val shortDescription: String,
    val posterUrl: String,
    val heroUrl: String,
    val tileUrl: String,
    val screenshots: List<String>,
    val inputs: List<String>,
    val categories: List<String>,
    val rating: String,
    val releaseDate: String,
    val cloudPlayable: Boolean,
)

internal data class XboxPage(
    val titles: List<XboxTitle>,
    val total: Int,
    val hasMore: Boolean,
    val title: String,
)

internal data class XboxDeviceLogin(
    val userCode: String,
    val deviceCode: String,
    val verificationUri: String,
    val intervalSeconds: Int,
    val expiresInSeconds: Int,
)

internal data class XboxAccount(
    val xuid: String,
    val gamertag: String,
    val gamerpic: String,
    val gamerscore: String,
    val refreshToken: String,
)

/** Minimal persisted Xbox identity: the public profile plus the refresh token. */
internal class XboxSession(context: Context) {
    private val prefs = context.getSharedPreferences("opennow.xbox", Context.MODE_PRIVATE)

    var account: XboxAccount?
        get() {
            val token = prefs.getString("refreshToken", null) ?: return null
            return XboxAccount(
                xuid = prefs.getString("xuid", "").orEmpty(),
                gamertag = prefs.getString("gamertag", "").orEmpty(),
                gamerpic = prefs.getString("gamerpic", "").orEmpty(),
                gamerscore = prefs.getString("gamerscore", "").orEmpty(),
                refreshToken = token,
            )
        }
        set(value) {
            prefs.edit().apply {
                if (value == null) {
                    clear()
                } else {
                    putString("refreshToken", value.refreshToken)
                    putString("xuid", value.xuid)
                    putString("gamertag", value.gamertag)
                    putString("gamerpic", value.gamerpic)
                    putString("gamerscore", value.gamerscore)
                }
            }.apply()
        }
}
