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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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

private data class DetailState(val title: XboxTitle)

private enum class SignInPhase { Idle, Starting, Waiting, Confirming, Error }

@Composable
internal fun XboxApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { XboxSession(context) }
    val market = remember { XboxApi.deviceMarket() }
    val language = remember { XboxApi.deviceLanguage() }

    var shelves by remember { mutableStateOf<Map<String, List<XboxTitle>>>(emptyMap()) }
    val shelfLoading = remember { mutableStateMapOf<String, Boolean>() }
    val shelfTitles = remember { mutableStateMapOf<String, String>() }
    var loadError by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<XboxTitle>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var openShelf by remember { mutableStateOf<XboxGallery?>(null) }
    var account by remember { mutableStateOf(session.account) }
    var deviceLogin by remember { mutableStateOf<XboxDeviceLogin?>(null) }
    var signInPhase by remember { mutableStateOf(SignInPhase.Idle) }
    var signInError by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<DetailState?>(null) }

    fun loadShelf(gallery: XboxGallery) {
        if (shelfLoading[gallery.key] == true) return
        shelfLoading[gallery.key] = true
        scope.launch {
            runCatching { XboxApi.fetchGallery(gallery, market, language, 0, 30) }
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

    LaunchedEffect(Unit) {
        XboxApi.galleries.forEach { loadShelf(it) }
    }

    fun play(item: XboxTitle) {
        val url = runCatching { XboxApi.playerUrl(item.productId, XboxApi.slugFor(item)) }.getOrNull()
        if (url == null) {
            Toast.makeText(context, "That title has no launch link.", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure {
                Toast.makeText(context, "No browser could open the Xbox player.", Toast.LENGTH_SHORT).show()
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
                    shelves = emptyMap()
                    XboxApi.galleries.forEach { loadShelf(it) }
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
            runCatching { XboxApi.search(value, market, language) }
                .onSuccess { searchResults = it }
                .onFailure { searchResults = emptyList() }
            searching = false
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(OpenNowPalette.Background),
    ) {
        Column(Modifier.fillMaxSize()) {
            XboxTopBar(
                account = account,
                market = market,
                onSignIn = ::startSignIn,
                onSignOut = {
                    session.account = null
                    account = null
                },
            )
            XboxSearchField(query = query, onQueryChange = ::runSearch, searching = searching)
            Spacer(Modifier.height(OpenNowSpacing.sm))

            when {
                query.isNotBlank() -> XboxGrid(
                    titles = searchResults,
                    searching = searching,
                    emptyMessage = "No cloud game matches that search",
                    onOpen = { detail = DetailState(it) },
                )

                openShelf != null -> {
                    val gallery = openShelf!!
                    BackHandler { openShelf = null }
                    XboxGrid(
                        titles = shelves[gallery.key].orEmpty(),
                        searching = shelfLoading[gallery.key] == true,
                        header = shelfTitles[gallery.key] ?: gallery.label,
                        onBack = { openShelf = null },
                        onOpen = { detail = DetailState(it) },
                    )
                }

                else -> XboxHome(
                    shelves = shelves,
                    shelfTitles = shelfTitles,
                    loadingKeys = shelfLoading.filterValues { it }.keys,
                    error = loadError,
                    onOpen = { detail = DetailState(it) },
                    onPlay = ::play,
                    onSeeAll = { openShelf = it },
                    onRetry = {
                        shelves = emptyMap()
                        loadError = null
                        XboxApi.galleries.forEach { loadShelf(it) }
                    },
                )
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

        detail?.let { state ->
            BackHandler { detail = null }
            XboxDetailOverlay(
                state = state,
                onDismiss = { detail = null },
                onPlay = { item ->
                    detail = null
                    play(item)
                },
            )
        }
    }
}

@Composable
internal fun OpenNowXboxTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = XboxGreen,
            onPrimary = Color.White,
            primaryContainer = XboxGreenSoft,
            onPrimaryContainer = Color(0xFF04180A),
            secondary = XboxGreenBright,
            onSecondary = Color(0xFF06180A),
            tertiary = XboxGreenBright,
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
private fun XboxTopBar(
    account: XboxAccount?,
    market: String,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = OpenNowSpacing.ScreenEdge, vertical = OpenNowSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(XboxGreenBright),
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
                        .size(32.dp)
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
                Spacer(Modifier.width(OpenNowSpacing.sm))
                Text(
                    text = account.gamertag.ifBlank { "Xbox account" },
                    color = OpenNowPalette.TextPrimary,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = onSignOut) { Text("Sign out") }
            }
        } else {
            Button(
                onClick = onSignIn,
                colors = ButtonDefaults.buttonColors(
                    containerColor = XboxGreen,
                    contentColor = Color.White,
                ),
            ) { Text("Sign in with Xbox") }
        }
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
            .padding(horizontal = OpenNowSpacing.ScreenEdge)
            .height(52.dp),
        shape = RoundedCornerShape(26.dp),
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
                    cursorBrush = SolidColor(XboxGreenBright),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (searching) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = XboxGreenBright,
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
    loadingKeys: Set<String>,
    error: String?,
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
                            containerColor = XboxGreen,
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
                gallery = gallery,
                label = shelfTitles[gallery.key] ?: gallery.label,
                titles = titles,
                loading = loading,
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
                        containerColor = XboxGreen,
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
    gallery: XboxGallery,
    label: String,
    titles: List<XboxTitle>,
    loading: Boolean,
    onOpen: (XboxTitle) -> Unit,
    onSeeAll: () -> Unit,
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
            if (titles.isNotEmpty()) {
                TextButton(onClick = onSeeAll) { Text("See all") }
            }
        }
        if (loading && titles.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(170.dp),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = XboxGreenBright) }
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.GridGutter),
                contentPadding = PaddingValues(horizontal = OpenNowSpacing.ScreenEdge),
            ) {
                items(titles, key = { it.productId }) { item ->
                    XboxPosterCard(
                        title = item,
                        modifier = Modifier.width(132.dp),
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
    onOpen: (XboxTitle) -> Unit,
) {
    if (searching && titles.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = XboxGreenBright)
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(132.dp),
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
            XboxPosterCard(title = item, onClick = { onOpen(item) })
        }
    }
}

@Composable
private fun XboxPosterCard(
    title: XboxTitle,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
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
            Text(
                text = title.title,
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(OpenNowSpacing.sm),
            )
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
                            containerColor = XboxGreen,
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
                                color = XboxGreenBright,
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
                                containerColor = XboxGreen,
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

@Composable
private fun XboxDetailOverlay(
    state: DetailState,
    onDismiss: () -> Unit,
    onPlay: (XboxTitle) -> Unit,
) {
    val title = state.title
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
                .padding(OpenNowSpacing.lg)
                .fillMaxWidth(),
        ) {
            Column(
                Modifier
                    .height(560.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(200.dp),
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
                                Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))),
                            ),
                    )
                }
                Column(Modifier.padding(OpenNowSpacing.xl)) {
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
                            title.categories.firstOrNull(),
                            title.rating.takeIf { it.isNotBlank() },
                        ).joinToString(" · "),
                        color = OpenNowPalette.TextMuted,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Spacer(Modifier.height(OpenNowSpacing.md))
                    Row(horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.sm)) {
                        Button(
                            onClick = { onPlay(title) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = XboxGreen,
                                contentColor = Color.White,
                            ),
                        ) { Text("Play on Xbox") }
                        OutlinedButton(onClick = onDismiss) { Text("Close") }
                    }
                    Spacer(Modifier.height(OpenNowSpacing.md))
                    Text(
                        text = title.description.ifBlank { title.shortDescription },
                        color = OpenNowPalette.TextMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}
