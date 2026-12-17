package com.opencloudgaming.opennow

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Xbox Cloud Gaming provider for the Android shell.
 *
 * Sign-in uses Microsoft's device-code flow, so no password ever reaches the app. The cloud
 * catalog is public and works signed out. Streaming stays on the Xbox web player: Xbox negotiates
 * its own WebRTC session inside that page, and OpenNOW only supplies a validated deep link.
 */
internal object XboxApi {
    private const val CLIENT_ID = "000000004C12AE6F"
    private const val SCOPE = "service::user.auth.xboxlive.com::MBI_SSL"
    private const val VERIFICATION_URI = "https://www.microsoft.com/link"
    private const val CATALOG = "https://catalog.gamepass.com"
    private const val DISPLAY_CATALOG = "https://displaycatalog.mp.microsoft.com"
    private const val PLAYER = "https://play.xbox.com"
    private const val MS_CV = "Vv/EvHKpi6ljo23Os1JK1+.0"

    /** SIGL ids the web player requests for its shelves; the label is shell copy. */
    internal val galleries = listOf(
        XboxGallery("most-popular", "e7590b22-e299-44db-ae22-25c61405454c", "Most popular"),
        XboxGallery("all-games", "29a81209-df6f-41fd-a528-2ae6b91f719c", "All cloud games"),
        XboxGallery("recently-added", "44a55037-770f-4bbf-bde5-a9fa27dba1da", "Recently added"),
        XboxGallery("leaving-soon", "393f05bf-e596-4ef6-9487-6d4fa0eab987", "Leaving soon"),
        XboxGallery("touch", "9c86f07a-f3e8-45ad-82a0-a1f759597059", "Touch controls"),
        XboxGallery("native-mkb", "8fa264dd-124f-4af3-97e8-596fcdf4b486", "Keyboard and mouse"),
    )

    private val json = Json { ignoreUnknownKeys = true }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    internal suspend fun fetchGallery(
        gallery: XboxGallery,
        market: String,
        language: String,
        page: Int,
        pageSize: Int,
    ): XboxPage = withContext(Dispatchers.IO) {
        val ids = galleryIds(gallery.sigl, market, language)
        val start = (page.coerceAtLeast(0) * pageSize).coerceAtMost(ids.size)
        val slice = ids.subList(start, (start + pageSize).coerceAtMost(ids.size))
        val titles = hydrate(slice, market, language)
        XboxPage(
            titles = titles,
            total = ids.size,
            hasMore = start + pageSize < ids.size,
        )
    }

    internal suspend fun search(query: String, market: String, language: String): List<XboxTitle> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()
            val url = "$DISPLAY_CATALOG/v7.0/productFamilies/autosuggest" +
                "?market=$market&languages=$language&productFamilyNames=Games" +
                "&query=" + java.net.URLEncoder.encode(trimmed, "UTF-8")
            val body = getJson(url) as? JsonObject ?: return@withContext emptyList()
            val results = body["Results"] as? JsonArray ?: JsonArray(emptyList())
            val ids = mutableListOf<String>()
            for (family in results) {
                val products = (family as? JsonObject)?.get("Products") as? JsonArray ?: continue
                for (product in products) {
                    val id = (product as? JsonObject)
                        ?.get("ProductId")
                        ?.jsonPrimitive
                        ?.content
                        ?.trim()
                        .orEmpty()
                    if (id.isNotEmpty() && id !in ids) ids.add(id)
                }
            }
            hydrate(ids.take(40), market, language).filter { it.cloudPlayable }
        }

    private fun galleryIds(sigl: String, market: String, language: String): List<String> {
        val url = "$CATALOG/sigls/v3?id=$sigl&market=$market&language=$language" +
            "&subscriptionContext=none&platformContext=PC"
        val body = getJson(url) ?: return emptyList()
        return body.jsonArray.mapNotNull { entry ->
            entry.jsonObject["id"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }
        }
    }

    private suspend fun hydrate(
        ids: List<String>,
        market: String,
        language: String,
    ): List<XboxTitle> {
        if (ids.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            val titles = mutableListOf<XboxTitle>()
            ids.chunked(20).forEach { chunk ->
                val request = Request.Builder()
                    .url("$CATALOG/v3/products?market=$market&language=$language&hydration=RemoteHighSapphire0")
                    .header("MS-CV", MS_CV)
                    .header("Calling-App-Name", "Xbox Cloud Gaming Web")
                    .header("Calling-App-Version", "24.1.51")
                    .post(
                        buildJsonObject { put("Products", JsonArray(chunk.map { JsonPrimitive(it) })) }
                            .toString()
                            .toRequestBody("application/json".toMediaType()),
                    )
                    .build()
                val body = json.parseToJsonElement(client.newCall(request).execute().use { it.body.string() })
                    .jsonObject
                val products = body["Products"]?.jsonObject ?: return@forEach
                chunk.forEach { id ->
                    products[id]?.let { product -> titles.add(parseTitle(id, product.jsonObject)) }
                }
            }
            titles
        }
    }

    private fun parseTitle(productId: String, product: JsonObject): XboxTitle {
        fun text(key: String) = product[key]?.jsonPrimitive?.content?.trim().orEmpty()
        fun image(key: String): String {
            val raw = product[key]?.jsonObject?.get("URL")?.jsonPrimitive?.content?.trim().orEmpty()
            return when {
                raw.isEmpty() -> ""
                raw.startsWith("//") -> "https:$raw"
                else -> raw
            }
        }
        fun strings(key: String) = product[key]?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.content?.trim()?.takeIf { value -> value.isNotEmpty() } }
            .orEmpty()

        val inputs = mutableListOf<String>()
        product["XCloudOfferings"]?.jsonObject?.values?.forEach { offering ->
            offering.jsonObject["SupportedInputTypes"]?.jsonArray?.forEach { input ->
                val value = input.jsonPrimitive.content.lowercase()
                if (value.isNotEmpty() && value !in inputs) inputs.add(value)
            }
        }
        if (inputs.isEmpty()) inputs.add("controller")

        return XboxTitle(
            productId = productId,
            title = text("ProductTitle"),
            publisher = text("PublisherName"),
            description = text("ProductDescription"),
            shortDescription = text("ProductDescriptionShort"),
            posterUrl = image("Image_Poster"),
            heroUrl = image("Image_Hero"),
            tileUrl = image("Image_Tile"),
            inputs = inputs,
            categories = strings("Categories"),
            rating = text("ContentRating"),
            cloudPlayable = strings("AvailablePlatforms").any { it.equals("XCloud", true) },
        )
    }

    private fun getJson(url: String): kotlinx.serialization.json.JsonElement? {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                json.parseToJsonElement(response.body.string())
            }
        }.getOrNull()
    }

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
        val body = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Microsoft sign-in answered ${response.code}")
            json.parseToJsonElement(response.body.string()).jsonObject
        }
        XboxDeviceLogin(
            userCode = body["user_code"]?.jsonPrimitive?.content?.trim().orEmpty(),
            deviceCode = body["device_code"]?.jsonPrimitive?.content.orEmpty(),
            verificationUri = VERIFICATION_URI,
            intervalSeconds = body["interval"]?.jsonPrimitive?.content?.toIntOrNull() ?: 5,
            expiresInSeconds = body["expires_in"]?.jsonPrimitive?.content?.toIntOrNull() ?: 900,
        )
    }

    internal sealed interface PollResult {
        data object Pending : PollResult
        data class SignedIn(val account: XboxAccount, val refreshToken: String) : PollResult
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
                return@withContext PollResult.Failed(
                    failure.message ?: "Could not reach Microsoft sign-in.",
                )
            }
            val body = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                ?: return@withContext PollResult.Failed("Microsoft sign-in answered unexpectedly.")
            val accessToken = body["access_token"]?.jsonPrimitive?.content
                ?: return@withContext when (body["error"]?.jsonPrimitive?.content) {
                    "authorization_pending", "slow_down" -> PollResult.Pending
                    "expired_token", "code_expired" ->
                        PollResult.Failed("The sign-in code expired. Start the sign-in again.")
                    "authorization_declined" ->
                        PollResult.Failed("The sign-in was declined in the browser.")
                    "invalid_grant" ->
                        PollResult.Failed("Microsoft rejected the sign-in code. Start again.")
                    else -> PollResult.Failed(
                        body["error_description"]?.jsonPrimitive?.content
                            ?.substringBefore(" Trace ID")
                            ?: "Microsoft sign-in failed.",
                    )
                }
            val refreshToken = body["refresh_token"]?.jsonPrimitive?.content.orEmpty()
            runCatching { completeLogin(accessToken, refreshToken) }
                .fold(
                    onSuccess = { PollResult.SignedIn(it, refreshToken) },
                    onFailure = { PollResult.Failed(it.message ?: "Xbox Live rejected the sign-in.") },
                )
        }

    private fun completeLogin(accessToken: String, refreshToken: String): XboxAccount {
        // The Microsoft access token is a ticket for user.auth.xboxlive.com, not for XSTS. Swap it
        // for an Xbox user token first; XSTS rejects the raw MSA token.
        val userAuthBody = buildJsonObject {
            put("RelyingParty", "http://auth.xboxlive.com")
            put("TokenType", "JWT")
            put("Properties", buildJsonObject {
                put("AuthMethod", "RPS")
                put("SiteName", "user.auth.xboxlive.com")
                put("RpsTicket", "d=$accessToken")
            })
        }.toString().toRequestBody("application/json".toMediaType())
        val userAuthRequest = Request.Builder()
            .url("https://user.auth.xboxlive.com/user/authenticate")
            .header("x-xbl-contract-version", "1")
            .header("Accept", "application/json")
            .post(userAuthBody)
            .build()
        val userAuth = client.newCall(userAuthRequest).execute().use { response ->
            json.parseToJsonElement(response.body.string()).jsonObject
        }
        val userToken = userAuth["Token"]?.jsonPrimitive?.content
            ?: error("Xbox Live did not accept the Microsoft sign-in.")

        val xstsBody = buildJsonObject {
            put("Properties", buildJsonObject {
                put("SandboxId", "RETAIL")
                put("UserTokens", JsonArray(listOf(JsonPrimitive(userToken))))
            })
            put("RelyingParty", "http://xboxlive.com")
            put("TokenType", "JWT")
            put("AppId", CLIENT_ID)
        }.toString().toRequestBody("application/json".toMediaType())
        val xstsRequest = Request.Builder()
            .url("https://xsts.auth.xboxlive.com/xsts/authorize")
            .header("x-xbl-contract-version", "1")
            .header("Accept", "application/json")
            .post(xstsBody)
            .build()
        val xsts = client.newCall(xstsRequest).execute().use { response ->
            json.parseToJsonElement(response.body.string()).jsonObject
        }
        val token = xsts["Token"]?.jsonPrimitive?.content
            ?: error(xstsErrorText(xsts["XErr"]?.jsonPrimitive?.content?.toLongOrNull()))
        val userHash = xsts["DisplayClaims"]?.jsonObject
            ?.get("xui")?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("uhs")?.jsonPrimitive?.content
            ?: error("Xbox Live did not return a user hash.")

        val profileRequest = Request.Builder()
            .url("https://profile.xboxlive.com/users/me/profile/settings?settings=Gamertag%2CGamerscore%2CGameDisplayPicRaw%2CAccountTier")
            .header("Authorization", "XBL3.0 x=$userHash;$token")
            .header("x-xbl-contract-version", "3")
            .header("Accept", "application/json")
            .build()
        val profile = runCatching {
            client.newCall(profileRequest).execute().use { response ->
                json.parseToJsonElement(response.body.string()).jsonObject
            }
        }.getOrNull()

        fun setting(name: String): String =
            profile?.get("profileUsers")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("settings")?.jsonArray
                ?.firstOrNull { it.jsonObject["id"]?.jsonPrimitive?.content == name }
                ?.jsonObject?.get("value")?.jsonPrimitive?.content.orEmpty()

        return XboxAccount(
            xuid = profile?.get("profileUsers")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("id")?.jsonPrimitive?.content ?: userHash,
            gamertag = setting("Gamertag"),
            gamerpic = setting("GameDisplayPicRaw"),
            gamerscore = setting("Gamerscore"),
            accountTier = setting("AccountTier"),
            refreshToken = refreshToken,
        )
    }

    private fun xstsErrorText(code: Long?): String = when (code) {
        2148916233L -> "That Microsoft account has no Xbox profile."
        2148916235L -> "Xbox Live is not available in this region."
        2148916238L -> "That account is managed by a family group."
        null -> "Xbox Live rejected the sign-in."
        else -> "Xbox Live rejected the sign-in (XErr $code)."
    }

    internal fun playerUrl(productId: String, slug: String): String {
        val id = productId.trim().uppercase().filter { it.isLetterOrDigit() }
        require(id.isNotEmpty()) { "Invalid Xbox product id" }
        val safeSlug = slug.trim().ifEmpty { "game" }.take(128)
        return "$PLAYER/play/games/$safeSlug/$id"
    }

    internal fun slugFor(title: XboxTitle): String =
        title.title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { title.productId.lowercase() }
}

internal data class XboxGallery(val key: String, val sigl: String, val label: String)

internal data class XboxTitle(
    val productId: String,
    val title: String,
    val publisher: String,
    val description: String,
    val shortDescription: String,
    val posterUrl: String,
    val heroUrl: String,
    val tileUrl: String,
    val inputs: List<String>,
    val categories: List<String>,
    val rating: String,
    val cloudPlayable: Boolean,
)

internal data class XboxPage(val titles: List<XboxTitle>, val total: Int, val hasMore: Boolean)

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
    val accountTier: String,
    val refreshToken: String,
)

/** Minimal persisted Xbox identity: the public profile plus the refresh token. */
internal class XboxSessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("opennow.xbox", Context.MODE_PRIVATE)

    var account: XboxAccount?
        get() {
            val token = prefs.getString("refreshToken", null) ?: return null
            return XboxAccount(
                xuid = prefs.getString("xuid", "").orEmpty(),
                gamertag = prefs.getString("gamertag", "").orEmpty(),
                gamerpic = prefs.getString("gamerpic", "").orEmpty(),
                gamerscore = prefs.getString("gamerscore", "").orEmpty(),
                accountTier = prefs.getString("accountTier", "").orEmpty(),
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
                    putString("accountTier", value.accountTier)
                }
            }.apply()
        }
}
