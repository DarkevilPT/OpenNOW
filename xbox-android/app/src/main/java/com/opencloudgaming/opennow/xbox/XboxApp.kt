package com.opencloudgaming.opennow.xbox

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.opencloudgaming.opennow.xbox.theme.OpenNowPalette
import com.opencloudgaming.opennow.xbox.theme.OpenNowRadius
import com.opencloudgaming.opennow.xbox.theme.OpenNowShapes
import com.opencloudgaming.opennow.xbox.theme.OpenNowSpacing
import com.opencloudgaming.opennow.xbox.theme.OpenNowTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val XboxGreen = Color(0xFF107C10)
internal val XboxGreenBright = Color(0xFF9BF00B)
internal val XboxGreenSoft = Color(0xFF3FA53F)

private const val BoxArtAspect = 628f / 888f

private val CardTitleGradient = Brush.verticalGradient(
    0f to Color.Transparent,
    0.45f to Color(0x33000000),
    1f to Color(0xE6000000),
)

private sealed interface Screen {
    data object Home : Screen
    data class Shelf(val gallery: XboxGallery) : Screen
    data class Detail(val title: XboxTitle) : Screen
    data object Favorites : Screen
    data object Settings : Screen
}

private enum class SignInPhase { Idle, Starting, Waiting, Confirming, Error }

@Composable
internal fun XboxApp() {
    val context = LocalContext.current
    val settings = remember { XboxSettings(context) }
    OpenNowXboxTheme(settings.accent) {
        XboxContent(settings)
    }
}

@Composable
internal fun OpenNowXboxTheme(accent: XboxAccent = XboxAccent.Xbox, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = accent.primary,
            onPrimary = Color.White,
            primaryContainer = accent.primary,
            onPrimaryContainer = Color.White,
            secondary = accent.bright,
            onSecondary = Color(0xFF06180A),
            tertiary = accent.bright,
            background = OpenNowPalette.Background,
            onBackground = OpenNowPalette.TextPrimary,
            surface = OpenNowPalette.Panel,
            onSurface = OpenNowPalette.TextPrimary,
            surfaceVariant = OpenNowPalette.PanelAlt,
            onSurfaceVariant = OpenNowPalette.TextMuted,
            errorContainer = OpenNowPalette.ErrorContainer,
            onErrorContainer = OpenNowPalette.OnErrorContainer,
        ),
        typography = OpenNowTypography,
        shapes = OpenNowShapes,
        content = content,
    )
}

@Composable
private fun XboxContent(settings: XboxSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { XboxSession(context) }
    val favorites = remember { XboxFavorites(context) }

    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var shelves by remember { mutableStateOf<Map<String, List<XboxTitle>>>(emptyMap()) }
    val shelfLoading = remember { mutableStateMapOf<String, Boolean>() }
    val shelfTitles = remember { mutableStateMapOf<String, String>() }
    var loadError by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<XboxTitle>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var account by remember { mutableStateOf(session.account) }
    var deviceLogin by remember { mutableStateOf<XboxDeviceLogin?>(null) }
    var signInPhase by remember { mutableStateOf(SignInPhase.Idle) }
    var signInError by remember { mutableStateOf<String?>(null) }
    var favoriteTitles by remember { mutableStateOf<List<XboxTitle>>(emptyList()) }

    fun loadShelf(gallery: XboxGallery) {
        if (shelfLoading[gallery.key] == true) return
        shelfLoading[gallery.key] = true
        scope.launch {
            runCatching {
                XboxApi.fetchGallery(gallery, settings.resolvedMarket, settings.resolvedLanguage, 0, 30)
            }
                .onSuccess { page ->
                    shelves = shelves + (gallery.key to page.titles)
                    if (page.title.isNotBlank()) shelfTitles[gallery.key] = page.title
                    loadError = null
                }
                .onFailure { failure ->
                    if (shelves.isEmpty()) {
                        loadError = failure.message ?: "The Xbox catalog is unreachable."
                    }
                }
            shelfLoading[gallery.key] = false
        }
    }

    fun loadAll() {
        shelves = emptyMap()
        loadError = null
        XboxApi.galleries.forEach { loadShelf(it) }
    }

    LaunchedEffect(settings.resolvedMarket, settings.resolvedLanguage) { loadAll() }

    LaunchedEffect(favorites.ids) {
        if (favorites.ids.isEmpty()) {
            favoriteTitles = emptyList()
            return@LaunchedEffect
        }
        favoriteTitles = runCatching {
            XboxApi.hydrate(favorites.ids.toList(), settings.resolvedMarket, settings.resolvedLanguage)
        }.getOrDefault(emptyList())
    }

    fun openGame(title: XboxTitle) {
        val url = runCatching { XboxApi.playerUrl(title.productId, XboxApi.slugFor(title)) }.getOrNull()
        if (url == null) {
            Toast.makeText(context, "That title has no launch link.", Toast.LENGTH_SHORT).show()
            return
        }
        when (settings.playerMode) {
            PlayerMode.InApp -> context.startActivity(XboxPlayerActivity.intent(context, url))
            PlayerMode.Browser -> runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }.onFailure {
                Toast.makeText(context, "No browser could open the Xbox player.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(deviceLogin?.deviceCode) {
        val login = deviceLogin ?: return@LaunchedEffect
        val deadline = System.currentTimeMillis() + login.expiresInSeconds.coerceAtLeast(60) * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(login.intervalSeconds.coerceAtLeast(2) * 1000L)
            when (val result = XboxApi.pollDeviceLogin(login)) {
                is XboxApi.PollResult.SignedIn -> {
                    signInPhase = SignInPhase.Confirming
                    session.account = result.account
                    account = result.account
                    signInError = null
                    deviceLogin = null
                    signInPhase = SignInPhase.Idle
                    Toast.makeText(
                        context,
                        "Signed in as ${result.account.gamertag.ifBlank { "your Xbox account" }}",
                        Toast.LENGTH_SHORT,
                    ).show()
                    loadAll()
                    return@LaunchedEffect
                }

                is XboxApi.PollResult.Failed -> {
                    signInPhase = SignInPhase.Error
                    signInError = result.message
                    return@LaunchedEffect
                }

                XboxApi.PollResult.Pending -> Unit
            }
        }
        if (deviceLogin != null) {
            signInPhase = SignInPhase.Error
            signInError = "The sign-in code expired. Start the sign-in again."
        }
    }

    fun startSignIn() {
        scope.launch {
            signInPhase = SignInPhase.Starting
            signInError = null
            runCatching { XboxApi.startDeviceLogin() }
                .onSuccess { login ->
                    if (login.userCode.isBlank() || login.deviceCode.isBlank()) {
                        signInPhase = SignInPhase.Error
                        signInError = "Microsoft did not return a sign-in code."
                    } else {
                        deviceLogin = login
                        signInPhase = SignInPhase.Waiting
                    }
                }
                .onFailure { failure ->
                    signInPhase = SignInPhase.Error
                    signInError = failure.message ?: "Microsoft sign-in is unreachable."
                }
        }
    }

    fun runSearch(value: String) {
        query = value
        if (value.isBlank()) {
            searchResults = emptyList()
            searching = false
            return
        }
        searching = true
        scope.launch {
            runCatching { XboxApi.search(value, settings.resolvedMarket, settings.resolvedLanguage) }
                .onSuccess { searchResults = it }
                .onFailure { searchResults = emptyList() }
            searching = false
        }
    }

    BackHandler(enabled = screen != Screen.Home && query.isBlank()) { screen = Screen.Home }

    Box(
        Modifier
            .fillMaxSize()
            .background(OpenNowPalette.Background),
    ) {
        Column(Modifier.fillMaxSize()) {
            when (val current = screen) {
                is Screen.Settings -> SettingsScreen(
                    settings = settings,
                    account = account,
                    onBack = { screen = Screen.Home },
                    onMarketChange = { settings.market = it; loadAll() },
                    onLanguageChange = { settings.language = it; loadAll() },
                    onSignOut = {
                        session.account = null
                        account = null
                        screen = Screen.Home
                    },
                    onClearCache = { loadAll() },
                )

                is Screen.Detail -> TitleDetailScreen(
                    title = current.title,
                    favorite = favorites.contains(current.title.productId),
                    onBack = { screen = Screen.Home },
                    onToggleFavorite = { favorites.toggle(current.title.productId) },
                    onPlay = { openGame(current.title) },
                )

                else -> {
                    XboxTopBar(
                        account = account,
                        market = settings.resolvedMarket,
                        onSignIn = ::startSignIn,
                        onSignOut = {
                            session.account = null
                            account = null
                        },
                        onSettings = { screen = Screen.Settings },
                        onFavorites = { screen = Screen.Favorites },
                        favoritesCount = favorites.ids.size,
                    )
                    XboxSearchField(query = query, onQueryChange = ::runSearch, searching = searching)
                    Spacer(Modifier.height(OpenNowSpacing.sm))

                    when {
                        query.isNotBlank() -> XboxGrid(
                            titles = searchResults,
                            searching = searching,
                            emptyMessage = "No cloud game matches that search",
                            settings = settings,
                            favorites = favorites,
                            onOpen = { screen = Screen.Detail(it) },
                        )

                        current is Screen.Shelf -> XboxGrid(
                            titles = shelves[current.gallery.key].orEmpty(),
                            searching = shelfLoading[current.gallery.key] == true,
                            header = shelfTitles[current.gallery.key] ?: current.gallery.label,
                            onBack = { screen = Screen.Home },
                            settings = settings,
                            favorites = favorites,
                            onOpen = { screen = Screen.Detail(it) },
                        )

                        current is Screen.Favorites -> {
                            XboxGrid(
                                titles = favoriteTitles,
                                searching = false,
                                header = "Favourites",
                                onBack = { screen = Screen.Home },
                                emptyMessage = "Tap the heart on a game to keep it here",
                                settings = settings,
                                favorites = favorites,
                                onOpen = { screen = Screen.Detail(it) },
                            )
                        }

                        else -> XboxHome(
                            shelves = shelves,
                            shelfTitles = shelfTitles,
                            favorites = favoriteTitles,
                            loadingKeys = shelfLoading.filterValues { it }.keys,
                            error = loadError,
                            settings = settings,
                            favoritesStore = favorites,
                            onOpen = { screen = Screen.Detail(it) },
                            onPlay = ::openGame,
                            onSeeAll = { screen = Screen.Shelf(it) },
                            onRetry = { loadAll() },
                        )
                    }
                }
            }
        }

        deviceLogin?.let { login ->
            XboxSignInDialog(
                login = login,
                phase = signInPhase,
                error = signInError,
                onCopy = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Xbox sign-in code", login.userCode))
                    Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
                },
                onOpenLink = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(login.verificationUri)))
                    }
                },
                onRetry = {
                    deviceLogin = null
                    startSignIn()
                },
                onDismiss = {
                    deviceLogin = null
                    signInPhase = SignInPhase.Idle
                },
            )
        }
    }
}

@Composable
private fun XboxTopBar(
    account: XboxAccount?,
    market: String,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSettings: () -> Unit,
    onFavorites: () -> Unit,
    favoritesCount: Int,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = OpenNowSpacing.ScreenEdge, end = OpenNowSpacing.sm, top = OpenNowSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondary),
        )
        Spacer(Modifier.width(OpenNowSpacing.sm))
        Column(Modifier.weight(1f)) {
            Text(
                text = "Xbox Cloud Gaming",
                color = OpenNowPalette.TextPrimary,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Cloud catalog · $market",
                color = OpenNowPalette.TextMuted,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        if (account != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(OpenNowPalette.PanelAlt),
                ) {
                    AsyncImage(
                        model = account.gamerpic,
                        contentDescription = account.gamertag,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Spacer(Modifier.width(OpenNowSpacing.xs))
                Text(
                    text = account.gamertag.ifBlank { "Xbox" },
                    color = OpenNowPalette.TextPrimary,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = onSignOut) { Text("Sign out") }
            }
        } else {
            Button(
                onClick = onSignIn,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White,
                ),
            ) { Text("Sign in") }
        }
        Text(
            text = "♥",
            color = if (favoritesCount > 0) MaterialTheme.colorScheme.secondary else OpenNowPalette.TextMuted,
            fontSize = 20.sp,
            modifier = Modifier
                .clickable(onClick = onFavorites)
                .padding(horizontal = OpenNowSpacing.sm),
        )
        Icon(
            imageVector = Icons.Filled.Settings,
            contentDescription = "Settings",
            tint = OpenNowPalette.TextMuted,
            modifier = Modifier
                .clickable(onClick = onSettings)
                .padding(OpenNowSpacing.sm)
                .size(20.dp),
        )
    }
}

@Composable
private fun XboxSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    searching: Boolean,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = OpenNowSpacing.ScreenEdge, vertical = OpenNowSpacing.sm)
            .height(50.dp),
        shape = RoundedCornerShape(25.dp),
        color = OpenNowPalette.PanelAlt,
    ) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = OpenNowPalette.TextMuted,
                modifier = Modifier.size(18.dp),
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        text = "Search cloud games",
                        color = OpenNowPalette.TextMuted,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = OpenNowPalette.TextPrimary,
                        fontSize = 14.sp,
                        fontFamily = MaterialTheme.typography.bodyMedium.fontFamily,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.secondary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (searching) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.secondary,
                )
            } else if (query.isNotEmpty()) {
                Text(
                    text = "Clear",
                    color = OpenNowPalette.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clickable { onQueryChange("") },
                )
            }
        }
    }
}

@Composable
private fun XboxHome(
    shelves: Map<String, List<XboxTitle>>,
    shelfTitles: Map<String, String>,
    favorites: List<XboxTitle>,
    loadingKeys: Set<String>,
    error: String?,
    settings: XboxSettings,
    favoritesStore: XboxFavorites,
    onOpen: (XboxTitle) -> Unit,
    onPlay: (XboxTitle) -> Unit,
    onSeeAll: (XboxGallery) -> Unit,
    onRetry: () -> Unit,
) {
    val hero = shelves["most-popular"]?.firstOrNull() ?: shelves.values.firstOrNull()?.firstOrNull()

    LazyColumn(
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(OpenNowSpacing.lg),
    ) {
        if (hero != null) {
            item(key = "hero") {
                XboxHero(hero, onPlay = { onPlay(hero) }, onDetails = { onOpen(hero) })
            }
        }

        if (favorites.isNotEmpty()) {
            item(key = "favorites") {
                XboxShelf(
                    label = "Favourites",
                    titles = favorites,
                    loading = false,
                    settings = settings,
                    favorites = favoritesStore,
                    onOpen = onOpen,
                )
            }
        }

        if (error != null && shelves.isEmpty()) {
            item(key = "error") {
                Column(Modifier.padding(horizontal = OpenNowSpacing.ScreenEdge)) {
                    Text(
                        text = error,
                        color = OpenNowPalette.TextMuted,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(OpenNowSpacing.md))
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White,
                        ),
                    ) { Text("Try again") }
                }
            }
        }

        items(XboxApi.galleries, key = { it.key }) { gallery ->
            val titles = shelves[gallery.key].orEmpty()
            val loading = gallery.key in loadingKeys
            if (titles.isEmpty() && !loading) return@items
            XboxShelf(
                label = shelfTitles[gallery.key] ?: gallery.label,
                titles = titles,
                loading = loading,
                settings = settings,
                favorites = favoritesStore,
                onOpen = onOpen,
                onSeeAll = { onSeeAll(gallery) },
            )
        }
    }
}

@Composable
private fun XboxHero(title: XboxTitle, onPlay: () -> Unit, onDetails: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = OpenNowSpacing.ScreenEdge)
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(OpenNowRadius.lg))
            .background(OpenNowPalette.PanelAlt),
    ) {
        AsyncImage(
            model = title.heroUrl.ifEmpty { title.posterUrl },
            contentDescription = title.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0x22000000), Color(0xE6000000)),
                    ),
                ),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(OpenNowSpacing.lg),
        ) {
            Text(
                text = title.title,
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Black,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (title.publisher.isNotBlank()) {
                Text(
                    text = title.publisher,
                    color = Color.White.copy(alpha = 0.72f),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(OpenNowSpacing.md))
            Row(horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.sm)) {
                Button(
                    onClick = onPlay,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                    ),
                ) { Text("Play") }
                OutlinedButton(onClick = onDetails) { Text("Details") }
            }
        }
    }
}

@Composable
private fun XboxShelf(
    label: String,
    titles: List<XboxTitle>,
    loading: Boolean,
    settings: XboxSettings,
    favorites: XboxFavorites,
    onOpen: (XboxTitle) -> Unit,
    onSeeAll: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(OpenNowSpacing.sm)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = OpenNowSpacing.ScreenEdge),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = OpenNowPalette.TextPrimary,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (onSeeAll != null && titles.isNotEmpty()) {
                TextButton(onClick = onSeeAll) { Text("See all") }
            }
        }
        if (loading && titles.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(170.dp),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary) }
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.GridGutter),
                contentPadding = PaddingValues(horizontal = OpenNowSpacing.ScreenEdge),
            ) {
                items(titles, key = { it.productId }) { item ->
                    XboxPosterCard(
                        title = item,
                        width = settings.cardScale.railWidth.dp,
                        showTitle = settings.showTitles,
                        favorite = favorites.contains(item.productId),
                        onToggleFavorite = { favorites.toggle(item.productId) },
                        onClick = { onOpen(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun XboxGrid(
    titles: List<XboxTitle>,
    searching: Boolean,
    emptyMessage: String = "Nothing here yet",
    header: String? = null,
    onBack: (() -> Unit)? = null,
    settings: XboxSettings,
    favorites: XboxFavorites,
    onOpen: (XboxTitle) -> Unit,
) {
    if (searching && titles.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary)
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(settings.cardScale.gridWidth.dp),
        contentPadding = PaddingValues(
            start = OpenNowSpacing.ScreenEdge,
            end = OpenNowSpacing.ScreenEdge,
            bottom = 24.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.GridGutter),
        verticalArrangement = Arrangement.spacedBy(OpenNowSpacing.GridRowGap),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (header != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) {
                        TextButton(onClick = onBack) { Text("Back") }
                    }
                    Text(
                        text = header,
                        color = OpenNowPalette.TextPrimary,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (titles.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = emptyMessage,
                    color = OpenNowPalette.TextMuted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        gridItems(titles, key = { it.productId }) { item ->
            XboxPosterCard(
                title = item,
                showTitle = settings.showTitles,
                favorite = favorites.contains(item.productId),
                onToggleFavorite = { favorites.toggle(item.productId) },
                onClick = { onOpen(item) },
            )
        }
    }
}

@Composable
private fun XboxPosterCard(
    title: XboxTitle,
    modifier: Modifier = Modifier,
    width: androidx.compose.ui.unit.Dp? = null,
    showTitle: Boolean = true,
    favorite: Boolean = false,
    onToggleFavorite: () -> Unit = {},
    onClick: () -> Unit,
) {
    Column(
        (if (width != null) modifier.width(width) else modifier)
            .clip(RoundedCornerShape(OpenNowRadius.md))
            .background(OpenNowPalette.PanelAlt)
            .clickable(onClick = onClick),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(BoxArtAspect),
        ) {
            AsyncImage(
                model = title.posterUrl.ifEmpty { title.tileUrl },
                contentDescription = title.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(CardTitleGradient),
            )
            if (showTitle) {
                Text(
                    text = title.title,
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(OpenNowSpacing.sm)
                        .padding(end = 26.dp),
                )
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(0x66000000))
                    .clickable(onClick = onToggleFavorite),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (favorite) "♥" else "♡",
                    color = if (favorite) MaterialTheme.colorScheme.secondary else Color.White,
                    fontSize = 14.sp,
                )
            }
        }
    }
}

@Composable
private fun TitleDetailScreen(
    title: XboxTitle,
    favorite: Boolean,
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlay: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(240.dp),
        ) {
            AsyncImage(
                model = title.heroUrl.ifEmpty { title.posterUrl },
                contentDescription = title.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0x55000000), Color(0x33000000), OpenNowPalette.Background),
                        ),
                    ),
            )
            TextButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(OpenNowSpacing.sm),
            ) { Text("Back") }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = OpenNowSpacing.ScreenEdge),
        ) {
            Box(
                Modifier
                    .width(104.dp)
                    .aspectRatio(BoxArtAspect)
                    .clip(RoundedCornerShape(OpenNowRadius.md))
                    .background(OpenNowPalette.PanelAlt),
            ) {
                AsyncImage(
                    model = title.posterUrl.ifEmpty { title.tileUrl },
                    contentDescription = title.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Spacer(Modifier.width(OpenNowSpacing.md))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title.title,
                    color = OpenNowPalette.TextPrimary,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Black,
                )
                Spacer(Modifier.height(OpenNowSpacing.xs))
                Text(
                    text = listOfNotNull(
                        title.publisher.takeIf { it.isNotBlank() },
                        title.developer.takeIf { it.isNotBlank() && it != title.publisher },
                    ).joinToString(" · "),
                    color = OpenNowPalette.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                )
                Spacer(Modifier.height(OpenNowSpacing.sm))
                Text(
                    text = metaLine(title),
                    color = OpenNowPalette.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
                Spacer(Modifier.height(OpenNowSpacing.md))
                Row(horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.sm)) {
                    Button(
                        onClick = onPlay,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White,
                        ),
                    ) { Text("Play") }
                    OutlinedButton(onClick = onToggleFavorite) {
                        Text(if (favorite) "♥ In favourites" else "♡ Favourite")
                    }
                }
            }
        }

        if (title.categories.isNotEmpty()) {
            Spacer(Modifier.height(OpenNowSpacing.lg))
            LazyRow(
                contentPadding = PaddingValues(horizontal = OpenNowSpacing.ScreenEdge),
                horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.sm),
            ) {
                items(title.categories.take(8)) { category ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = OpenNowPalette.PanelAlt,
                    ) {
                        Text(
                            text = category,
                            color = OpenNowPalette.TextMuted,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        if (title.screenshots.isNotEmpty()) {
            Spacer(Modifier.height(OpenNowSpacing.lg))
            LazyRow(
                contentPadding = PaddingValues(horizontal = OpenNowSpacing.ScreenEdge),
                horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.sm),
            ) {
                items(title.screenshots) { shot ->
                    AsyncImage(
                        model = shot,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(240.dp)
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(OpenNowRadius.md))
                            .background(OpenNowPalette.PanelAlt),
                    )
                }
            }
        }

        Spacer(Modifier.height(OpenNowSpacing.lg))
        Text(
            text = title.description.ifBlank { title.shortDescription },
            color = OpenNowPalette.TextMuted,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = OpenNowSpacing.ScreenEdge),
        )
        Spacer(Modifier.height(OpenNowSpacing.xl))
    }
}

private fun metaLine(title: XboxTitle): String {
    val parts = mutableListOf<String>()
    title.releaseDate.substringBefore('T').takeIf { it.length >= 4 }?.let { parts.add(it) }
    title.rating.takeIf { it.isNotBlank() }?.let { parts.add("PEGI $it") }
    if (title.inputs.any { it == "touch" }) parts.add("Touch controls")
    if (title.inputs.any { it == "mkb" }) parts.add("Keyboard and mouse")
    return parts.joinToString(" · ")
}

@Composable
private fun SettingsScreen(
    settings: XboxSettings,
    account: XboxAccount?,
    onBack: () -> Unit,
    onMarketChange: (String) -> Unit,
    onLanguageChange: (String) -> Unit,
    onSignOut: () -> Unit,
    onClearCache: () -> Unit,
) {
    val context = LocalContext.current
    var openPicker by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = OpenNowSpacing.ScreenEdge, vertical = OpenNowSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("Back") }
            Text(
                text = "Settings",
                color = OpenNowPalette.TextPrimary,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
        }

        SettingsSection("Appearance")
        SettingsChoiceRow(
            label = "Accent colour",
            value = settings.accent.label,
            onClick = { openPicker = "accent" },
        )
        SettingsChoiceRow(
            label = "Card size",
            value = settings.cardScale.label,
            onClick = { openPicker = "card" },
        )
        SettingsSwitchRow(
            label = "Show titles on posters",
            description = "Draws the game name over the poster art.",
            checked = settings.showTitles,
            onCheckedChange = { settings.showTitles = it },
        )

        SettingsSection("Storefront")
        SettingsChoiceRow(
            label = "Region",
            value = MarketChoices.firstOrNull { it.first == settings.market }?.second ?: settings.market,
            onClick = { openPicker = "market" },
        )
        SettingsChoiceRow(
            label = "Catalog language",
            value = LanguageChoices.firstOrNull { it.first == settings.language }?.second
                ?: settings.language,
            onClick = { openPicker = "language" },
        )
        SettingsChoiceRow(
            label = "Reload catalog",
            value = "Fetch shelves again",
            onClick = {
                onClearCache()
                Toast.makeText(context, "Reloading the catalog…", Toast.LENGTH_SHORT).show()
            },
        )

        SettingsSection("Gameplay")
        SettingsChoiceRow(
            label = "Open games in",
            value = settings.playerMode.label,
            description = settings.playerMode.detail,
            onClick = { openPicker = "player" },
        )

        SettingsSection("Account")
        SettingsRow(
            label = "Xbox account",
            value = account?.gamertag?.ifBlank { "Signed in" } ?: "Not signed in",
        )
        if (account != null) {
            SettingsChoiceRow(label = "Sign out", value = "Forget this account", onClick = onSignOut)
        }

        SettingsSection("About")
        Text(
            text = "Xbox Cloud Gaming 1.0.0 · OpenNOW. Streaming runs in Xbox's own player, which " +
                "handles codec, DRM, and region. The app only provides the catalog, sign-in, and the " +
                "launch link.",
            color = OpenNowPalette.TextMuted,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = OpenNowSpacing.ScreenEdge),
        )
        Spacer(Modifier.height(OpenNowSpacing.xl))
    }

    when (openPicker) {
        "accent" -> ChoiceDialog(
            title = "Accent colour",
            options = XboxAccent.entries.map { it.name to it.label },
            selected = settings.accent.name,
            onSelect = { name -> XboxAccent.entries.firstOrNull { it.name == name }?.let { settings.accent = it } },
            onDismiss = { openPicker = null },
        )

        "card" -> ChoiceDialog(
            title = "Card size",
            options = CardScale.entries.map { it.name to it.label },
            selected = settings.cardScale.name,
            onSelect = { name -> CardScale.entries.firstOrNull { it.name == name }?.let { settings.cardScale = it } },
            onDismiss = { openPicker = null },
        )

        "market" -> ChoiceDialog(
            title = "Region",
            options = MarketChoices,
            selected = settings.market,
            onSelect = onMarketChange,
            onDismiss = { openPicker = null },
        )

        "language" -> ChoiceDialog(
            title = "Catalog language",
            options = LanguageChoices,
            selected = settings.language,
            onSelect = onLanguageChange,
            onDismiss = { openPicker = null },
        )

        "player" -> ChoiceDialog(
            title = "Open games in",
            options = PlayerMode.entries.map { it.name to it.label },
            selected = settings.playerMode.name,
            onSelect = { name -> PlayerMode.entries.firstOrNull { it.name == name }?.let { settings.playerMode = it } },
            onDismiss = { openPicker = null },
        )

        else -> Unit
    }
}

@Composable
private fun SettingsSection(title: String) {
    Text(
        text = title.uppercase(),
        color = OpenNowPalette.TextMuted,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.padding(
            start = OpenNowSpacing.ScreenEdge,
            end = OpenNowSpacing.ScreenEdge,
            top = OpenNowSpacing.lg,
            bottom = OpenNowSpacing.xs,
        ),
    )
}

@Composable
private fun SettingsRow(label: String, value: String, description: String? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = OpenNowSpacing.ScreenEdge, vertical = OpenNowSpacing.sm),
    ) {
        Text(label, color = OpenNowPalette.TextPrimary, style = MaterialTheme.typography.titleMedium)
        Text(value, color = OpenNowPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
        if (description != null) {
            Text(description, color = OpenNowPalette.TextMuted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun SettingsChoiceRow(
    label: String,
    value: String,
    description: String? = null,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = OpenNowSpacing.ScreenEdge, vertical = OpenNowSpacing.sm),
    ) {
        Text(label, color = OpenNowPalette.TextPrimary, style = MaterialTheme.typography.titleMedium)
        Text(value, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
        if (description != null) {
            Text(description, color = OpenNowPalette.TextMuted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    label: String,
    description: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = OpenNowSpacing.ScreenEdge, vertical = OpenNowSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = OpenNowPalette.TextPrimary, style = MaterialTheme.typography.titleMedium)
            if (description != null) {
                Text(description, color = OpenNowPalette.TextMuted, style = MaterialTheme.typography.labelSmall)
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler { onDismiss() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(OpenNowRadius.lg),
            color = OpenNowPalette.Panel,
            modifier = Modifier
                .padding(OpenNowSpacing.xl)
                .fillMaxWidth(),
        ) {
            Column(Modifier.padding(vertical = OpenNowSpacing.lg)) {
                Text(
                    text = title,
                    color = OpenNowPalette.TextPrimary,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = OpenNowSpacing.lg),
                )
                Spacer(Modifier.height(OpenNowSpacing.sm))
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    options.forEach { (key, label) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelect(key)
                                    onDismiss()
                                }
                                .padding(horizontal = OpenNowSpacing.lg, vertical = OpenNowSpacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = label,
                                color = if (key == selected) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    OpenNowPalette.TextPrimary
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (key == selected) {
                                Text("✓", color = MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun XboxSignInDialog(
    login: XboxDeviceLogin,
    phase: SignInPhase,
    error: String?,
    onCopy: () -> Unit,
    onOpenLink: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler { onDismiss() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(OpenNowRadius.lg),
            color = OpenNowPalette.Panel,
            modifier = Modifier
                .padding(OpenNowSpacing.xl)
                .fillMaxWidth(),
        ) {
            Column(
                Modifier
                    .padding(OpenNowSpacing.xl)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = "Sign in with Xbox",
                    color = OpenNowPalette.TextPrimary,
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(Modifier.height(OpenNowSpacing.sm))
                Text(
                    text = "Open microsoft.com/link on any device and enter this code. " +
                        "OpenNOW never sees your password.",
                    color = OpenNowPalette.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(OpenNowSpacing.lg))
                Surface(
                    shape = RoundedCornerShape(OpenNowRadius.md),
                    color = OpenNowPalette.PanelAlt,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SelectionContainer {
                        Text(
                            text = login.userCode.ifEmpty { "—" },
                            color = OpenNowPalette.TextPrimary,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 18.dp, horizontal = 12.dp),
                        )
                    }
                }
                Spacer(Modifier.height(OpenNowSpacing.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.sm)) {
                    OutlinedButton(onClick = onCopy, modifier = Modifier.weight(1f)) {
                        Text("Copy code")
                    }
                    Button(
                        onClick = onOpenLink,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White,
                        ),
                    ) { Text("Open link") }
                }
                Spacer(Modifier.height(OpenNowSpacing.md))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when (phase) {
                        SignInPhase.Waiting, SignInPhase.Confirming, SignInPhase.Starting -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Spacer(Modifier.width(OpenNowSpacing.sm))
                            Text(
                                text = when (phase) {
                                    SignInPhase.Confirming -> "Confirming your Xbox profile…"
                                    SignInPhase.Starting -> "Contacting Microsoft…"
                                    else -> "Waiting for approval…"
                                },
                                color = OpenNowPalette.TextMuted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }

                        SignInPhase.Error -> Text(
                            text = error ?: "Sign-in failed.",
                            color = OpenNowPalette.OnErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                        )

                        SignInPhase.Idle -> Text(
                            text = "Keep this panel open while you approve the sign-in.",
                            color = OpenNowPalette.TextMuted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Spacer(Modifier.height(OpenNowSpacing.md))
                Row(horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.sm)) {
                    if (phase == SignInPhase.Error) {
                        Button(
                            onClick = onRetry,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White,
                            ),
                        ) { Text("Try again") }
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}
