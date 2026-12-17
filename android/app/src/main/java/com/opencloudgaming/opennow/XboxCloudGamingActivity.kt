package com.opencloudgaming.opennow

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.opencloudgaming.opennow.ui.theme.OpenNowPalette
import com.opencloudgaming.opennow.ui.theme.OpenNowRadius
import com.opencloudgaming.opennow.ui.theme.OpenNowSpacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Standalone Xbox Cloud Gaming surface.
 *
 * Runs as its own activity so it cannot disturb the GeForce NOW shell: the catalog, sign-in and
 * launch path are independent, and playback stays in the Xbox web player. The layout reuses the
 * OpenNOW design system (dark near-black panels, poster rails, pill search) and only swaps the
 * accent for Xbox green.
 */
class XboxCloudGamingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            OpenNowTheme(settings = AppSettings(), physicalControllerConnected = false) {
                XboxCloudTheme { XboxCloudGamingScreen() }
            }
        }
    }
}

/** Xbox green over OpenNOW's dark surfaces: the same chrome, xCloud tones. */
internal val XboxGreen = Color(0xFF107C10)
internal val XboxGreenBright = Color(0xFF9BF00B)
internal val XboxGreenSoft = Color(0xFF3FA53F)

@Composable
private fun XboxCloudTheme(content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = XboxGreen,
            onPrimary = Color.White,
            primaryContainer = XboxGreenSoft,
            onPrimaryContainer = Color(0xFF04180A),
            secondary = XboxGreenBright,
            onSecondary = Color(0xFF06180A),
            tertiary = XboxGreenBright,
            background = base.background,
            onBackground = base.onBackground,
            surface = base.surface,
            onSurface = base.onSurface,
            surfaceVariant = base.surfaceVariant,
            onSurfaceVariant = base.onSurfaceVariant,
            errorContainer = OpenNowPalette.ErrorContainer,
            onErrorContainer = OpenNowPalette.OnErrorContainer,
        ),
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes,
        content = content,
    )
}

private sealed interface XboxDetailState {
    data object Loading : XboxDetailState
    data class Ready(val title: XboxTitle) : XboxDetailState
    data class Failed(val message: String) : XboxDetailState
}

private enum class XboxSignInPhase { Idle, Starting, Waiting, Confirming, Error }

@Composable
private fun XboxCloudGamingScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { XboxSessionStore(context) }
    val market = "US"
    val language = "en-US"

    var shelves by remember { mutableStateOf<Map<String, List<XboxTitle>>>(emptyMap()) }
    val shelfLoading = remember { mutableStateMapOf<String, Boolean>() }
    var loadError by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<XboxTitle>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var openShelf by remember { mutableStateOf<XboxGallery?>(null) }
    var account by remember { mutableStateOf(session.account) }
    var deviceLogin by remember { mutableStateOf<XboxDeviceLogin?>(null) }
    var signInPhase by remember { mutableStateOf(XboxSignInPhase.Idle) }
    var signInError by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<XboxDetailState?>(null) }

    fun loadShelf(gallery: XboxGallery) {
        if (shelfLoading[gallery.key] == true) return
        shelfLoading[gallery.key] = true
        scope.launch {
            runCatching { XboxApi.fetchGallery(gallery, market, language, 0, 30) }
                .onSuccess { page ->
                    shelves = shelves + (gallery.key to page.titles)
                    loadError = null
                }
                .onFailure { failure ->
                    if (shelves.isEmpty()) loadError = failure.message ?: "The Xbox catalog is unreachable."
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

    // Poll the device code while the panel is open, then stop.
    LaunchedEffect(deviceLogin?.deviceCode) {
        val login = deviceLogin ?: return@LaunchedEffect
        val deadline = System.currentTimeMillis() + login.expiresInSeconds.coerceAtLeast(60) * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(login.intervalSeconds.coerceAtLeast(2) * 1000L)
            when (val result = XboxApi.pollDeviceLogin(login)) {
                is XboxApi.PollResult.SignedIn -> {
                    signInPhase = XboxSignInPhase.Confirming
                    session.account = result.account
                    account = result.account
                    signInPhase = XboxSignInPhase.Idle
                    signInError = null
                    deviceLogin = null
                    Toast.makeText(
                        context,
                        "Signed in as ${result.account.gamertag.ifBlank { "your Xbox account" }}",
                        Toast.LENGTH_SHORT,
                    ).show()
                    // The signed-in catalog can carry titles the anonymous shelf hides.
                    shelves = emptyMap()
                    XboxApi.galleries.forEach { loadShelf(it) }
                    return@LaunchedEffect
                }

                is XboxApi.PollResult.Failed -> {
                    signInPhase = XboxSignInPhase.Error
                    signInError = result.message
                    return@LaunchedEffect
                }

                XboxApi.PollResult.Pending -> Unit
            }
        }
        if (deviceLogin != null) {
            signInPhase = XboxSignInPhase.Error
            signInError = "The sign-in code expired. Start the sign-in again."
        }
    }

    fun startSignIn() {
        scope.launch {
            signInPhase = XboxSignInPhase.Starting
            signInError = null
            runCatching { XboxApi.startDeviceLogin() }
                .onSuccess { login ->
                    if (login.userCode.isBlank() || login.deviceCode.isBlank()) {
                        signInPhase = XboxSignInPhase.Error
                        signInError = "Microsoft did not return a sign-in code."
                    } else {
                        deviceLogin = login
                        signInPhase = XboxSignInPhase.Waiting
                    }
                }
                .onFailure { failure ->
                    signInPhase = XboxSignInPhase.Error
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
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(Modifier.fillMaxSize()) {
            XboxTopBar(
                account = account,
                onSignIn = ::startSignIn,
                onSignOut = {
                    session.account = null
                    account = null
                },
            )
            NativeSearchField(
                query = query,
                onQueryChange = ::runSearch,
                placeholder = "Search cloud games",
                searching = searching,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = OpenNowSpacing.ScreenEdge),
            )
            Spacer(Modifier.height(OpenNowSpacing.md))

            when {
                query.isNotBlank() -> XboxResultsGrid(
                    titles = searchResults,
                    searching = searching,
                    emptyMessage = "No cloud game matches that search",
                    onOpen = { detail = XboxDetailState.Ready(it) },
                )

                openShelf != null -> {
                    val gallery = openShelf!!
                    BackHandler { openShelf = null }
                    XboxResultsGrid(
                        titles = shelves[gallery.key].orEmpty(),
                        searching = shelfLoading[gallery.key] == true,
                        header = gallery.label,
                        onBack = { openShelf = null },
                        onOpen = { detail = XboxDetailState.Ready(it) },
                    )
                }

                else -> XboxShelfList(
                    shelves = shelves,
                    loadingKeys = shelfLoading.filterValues { it }.keys,
                    error = loadError,
                    onOpen = { detail = XboxDetailState.Ready(it) },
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
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(login.verificationUri)),
                        )
                    }
                },
                onRetry = {
                    deviceLogin = null
                    startSignIn()
                },
                onDismiss = {
                    deviceLogin = null
                    signInPhase = XboxSignInPhase.Idle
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
private fun XboxTopBar(
    account: XboxAccount?,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
) {
    Row(
        modifier = Modifier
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
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Powered by OpenNOW",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        if (account != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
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
                    color = MaterialTheme.colorScheme.onBackground,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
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
private fun XboxShelfList(
    shelves: Map<String, List<XboxTitle>>,
    loadingKeys: Set<String>,
    error: String?,
    onOpen: (XboxTitle) -> Unit,
    onPlay: (XboxTitle) -> Unit,
    onSeeAll: (XboxGallery) -> Unit,
    onRetry: () -> Unit,
) {
    val hero = shelves["most-popular"]?.firstOrNull()
        ?: shelves.values.firstOrNull()?.firstOrNull()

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
                    Text(error, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(OpenNowSpacing.md))
                    Button(onClick = onRetry) { Text("Try again") }
                }
            }
        }

        items(XboxApi.galleries, key = { it.key }) { gallery ->
            val titles = shelves[gallery.key].orEmpty()
            val loading = gallery.key in loadingKeys
            if (titles.isEmpty() && !loading) return@items
            XboxShelf(
                gallery = gallery,
                titles = titles,
                loading = loading,
                onOpen = onOpen,
                onSeeAll = { onSeeAll(gallery) },
            )
        }
    }
}

@Composable
private fun XboxHero(
    title: XboxTitle,
    onPlay: () -> Unit,
    onDetails: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = OpenNowSpacing.ScreenEdge),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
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
                            listOf(
                                Color.Transparent,
                                Color(0x22000000),
                                Color(0xE6000000),
                            ),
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
}

@Composable
private fun XboxShelf(
    gallery: XboxGallery,
    titles: List<XboxTitle>,
    loading: Boolean,
    onOpen: (XboxTitle) -> Unit,
    onSeeAll: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(OpenNowSpacing.sm)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OpenNowSpacing.ScreenEdge),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = gallery.label,
                color = MaterialTheme.colorScheme.onBackground,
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
                    .height(180.dp),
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
private fun XboxResultsGrid(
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
                        color = MaterialTheme.colorScheme.onBackground,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (titles.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(emptyMessage, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    Box(
        modifier
            .clip(RoundedCornerShape(OpenNowRadius.md))
            .background(OpenNowPalette.PanelAlt)
            .clickable(onClick = onClick),
    ) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(GAME_BOX_ART_ASPECT_RATIO),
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
                        .background(GameCardOverlayGradient),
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
}

@Composable
private fun XboxSignInDialog(
    login: XboxDeviceLogin,
    phase: XboxSignInPhase,
    error: String?,
    onCopy: () -> Unit,
    onOpenLink: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler { onDismiss() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(OpenNowRadius.lg),
            color = MaterialTheme.colorScheme.surface,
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
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Black,
                )
                Spacer(Modifier.height(OpenNowSpacing.sm))
                Text(
                    text = "Open microsoft.com/link on any device and enter this code. " +
                        "OpenNOW never sees your password.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(OpenNowSpacing.lg))
                Surface(
                    shape = RoundedCornerShape(OpenNowRadius.md),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SelectionContainer {
                        Text(
                            text = login.userCode.ifEmpty { "—" },
                            color = MaterialTheme.colorScheme.onSurface,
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
                        XboxSignInPhase.Waiting, XboxSignInPhase.Confirming -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = XboxGreenBright,
                            )
                            Spacer(Modifier.width(OpenNowSpacing.sm))
                            Text(
                                text = if (phase == XboxSignInPhase.Confirming) {
                                    "Confirming your Xbox profile…"
                                } else {
                                    "Waiting for approval…"
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }

                        XboxSignInPhase.Error -> Text(
                            text = error ?: "Sign-in failed.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )

                        else -> Text(
                            text = "Keep this panel open while you approve the sign-in.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Spacer(Modifier.height(OpenNowSpacing.md))
                Row(horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.sm)) {
                    if (phase == XboxSignInPhase.Error) {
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
    state: XboxDetailState,
    onDismiss: () -> Unit,
    onPlay: (XboxTitle) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(OpenNowRadius.lg),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .padding(OpenNowSpacing.lg)
                .fillMaxWidth(),
        ) {
            when (state) {
                is XboxDetailState.Loading -> Box(
                    Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = XboxGreenBright) }

                is XboxDetailState.Failed -> Text(
                    state.message,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(OpenNowSpacing.xl),
                )

                is XboxDetailState.Ready -> Column(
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
                            model = state.title.heroUrl.ifEmpty { state.title.posterUrl },
                            contentDescription = state.title.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Transparent, Color(0xCC000000)),
                                    ),
                                ),
                        )
                    }
                    Column(Modifier.padding(OpenNowSpacing.xl)) {
                        Text(
                            state.title.title,
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Black,
                        )
                        Spacer(Modifier.height(OpenNowSpacing.xs))
                        Text(
                            listOfNotNull(
                                state.title.publisher.takeIf { it.isNotBlank() },
                                state.title.categories.firstOrNull(),
                                state.title.rating.takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Spacer(Modifier.height(OpenNowSpacing.md))
                        Row(horizontalArrangement = Arrangement.spacedBy(OpenNowSpacing.sm)) {
                            Button(
                                onClick = { onPlay(state.title) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = XboxGreen,
                                    contentColor = Color.White,
                                ),
                            ) { Text("Play on Xbox") }
                            OutlinedButton(onClick = onDismiss) { Text("Close") }
                        }
                        Spacer(Modifier.height(OpenNowSpacing.md))
                        Text(
                            state.title.description.ifBlank { state.title.shortDescription },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}
