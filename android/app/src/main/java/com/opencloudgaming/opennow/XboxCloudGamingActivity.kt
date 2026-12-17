package com.opencloudgaming.opennow

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Standalone Xbox Cloud Gaming surface.
 *
 * Runs as its own activity so it cannot disturb the GeForce NOW shell: the catalog, sign-in and
 * launch path are independent, and playback stays in the Xbox web player.
 */
class XboxCloudGamingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            OpenNowTheme(settings = AppSettings(), physicalControllerConnected = false) {
                XboxCloudGamingScreen()
            }
        }
    }
}

private sealed interface XboxDetailState {
    data object Loading : XboxDetailState
    data class Ready(val title: XboxTitle) : XboxDetailState
    data class Failed(val message: String) : XboxDetailState
}

@Composable
private fun XboxCloudGamingScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { XboxSessionStore(context) }
    val market = "US"
    val language = "en-US"

    var gallery by remember { mutableStateOf(XboxApi.galleries.first()) }
    var titles by remember { mutableStateOf<List<XboxTitle>>(emptyList()) }
    var total by remember { mutableStateOf(0) }
    var page by remember { mutableStateOf(0) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<XboxTitle>>(emptyList()) }
    var account by remember { mutableStateOf(session.account) }
    var deviceLogin by remember { mutableStateOf<XboxDeviceLogin?>(null) }
    var signInState by remember { mutableStateOf("idle") }
    var signInError by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<XboxDetailState?>(null) }

    fun load(target: XboxGallery, reset: Boolean) {
        scope.launch {
            loading = true
            error = null
            val nextPage = if (reset) 0 else page + 1
            runCatching { XboxApi.fetchGallery(target.key, market, language, nextPage, 24) }
                .onSuccess { result ->
                    titles = if (reset) result.titles else titles + result.titles
                    total = result.total
                    page = nextPage
                    hasMore = result.hasMore
                }
                .onFailure { error = it.message ?: "The Xbox catalog is unreachable." }
            loading = false
        }
    }

    LaunchedEffect(gallery) { load(gallery, reset = true) }

    // Poll the device code while the panel is open, then stop.
    LaunchedEffect(deviceLogin) {
        val login = deviceLogin ?: return@LaunchedEffect
        while (true) {
            delay((login.intervalSeconds.coerceAtLeast(1)) * 1000L)
            when (val result = runCatching { XboxApi.pollDeviceLogin(login) }.getOrNull()) {
                is XboxApi.PollResult.SignedIn -> {
                    session.account = result.account
                    account = result.account
                    signInState = "done"
                    deviceLogin = null
                    return@LaunchedEffect
                }
                is XboxApi.PollResult.Failed -> {
                    signInState = "error"
                    signInError = result.message
                    deviceLogin = null
                    return@LaunchedEffect
                }
                else -> Unit
            }
        }
    }

    val shown = if (query.isBlank()) titles else searchResults

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            XboxHeader(
                account = account,
                market = market,
                onSignIn = {
                    scope.launch {
                        signInState = "starting"
                        signInError = null
                        runCatching { XboxApi.startDeviceLogin() }
                            .onSuccess {
                                deviceLogin = it
                                signInState = "pending"
                            }
                            .onFailure {
                                signInError = it.message
                                signInState = "error"
                            }
                    }
                },
                onSignOut = {
                    session.account = null
                    account = null
                },
            )
            XboxSearchField(query) { value ->
                query = value
                if (value.isBlank()) {
                    searchResults = emptyList()
                } else {
                    scope.launch {
                        searchResults = runCatching { XboxApi.search(value, market, language) }
                            .getOrDefault(emptyList())
                    }
                }
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(XboxApi.galleries) { item ->
                    XboxChip(
                        label = item.label,
                        selected = query.isBlank() && item.key == gallery.key,
                    ) {
                        query = ""
                        searchResults = emptyList()
                        gallery = item
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = when {
                    error != null -> "The Xbox catalog is unavailable"
                    query.isNotBlank() -> "Results for \"$query\""
                    else -> "$total cloud games"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )

            if (loading && shown.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(132.dp),
                    contentPadding = PaddingValues(20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (shown.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                Text(
                                    text = when {
                                        error != null -> error ?: ""
                                        query.isNotBlank() -> "No cloud game matches that search"
                                        else -> "No cloud games in this shelf"
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(12.dp))
                                Button(onClick = { load(gallery, reset = true) }) { Text("Try again") }
                            }
                        }
                    }
                    items(shown, key = { it.productId }) { item ->
                        XboxCard(item) { detail = XboxDetailState.Ready(item) }
                    }
                    if (hasMore && query.isBlank()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                OutlinedButton(
                                    enabled = !loading,
                                    onClick = { load(gallery, reset = false) },
                                ) { Text(if (loading) "Loading…" else "Load more") }
                            }
                        }
                    }
                }
            }
        }

        deviceLogin?.let { login ->
            XboxSignInDialog(
                login = login,
                state = signInState,
                error = signInError,
                onOpenLink = {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(login.verificationUri)),
                    )
                },
                onDismiss = {
                    deviceLogin = null
                    signInState = "idle"
                },
            )
        }

        detail?.let { state ->
            BackHandler { detail = null }
            XboxDetailOverlay(
                state = state,
                onDismiss = { detail = null },
                onPlay = { item ->
                    val url = runCatching {
                        XboxApi.playerUrl(item.productId, XboxApi.slugFor(item))
                    }.getOrNull()
                    if (url != null) {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                },
            )
        }
    }
}

@Composable
private fun XboxHeader(
    account: XboxAccount?,
    market: String,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "Xbox Cloud Gaming",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 26.sp,
                fontWeight = FontWeight.Black,
            )
            Text(
                text = "Catalog · $market",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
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
                Spacer(Modifier.width(10.dp))
                Text(
                    text = account.gamertag.ifBlank { "Xbox account" },
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = onSignOut) { Text("Sign out") }
            }
        } else {
            Button(
                onClick = onSignIn,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) { Text("Sign in") }
        }
    }
}

@Composable
private fun XboxSearchField(query: String, onQueryChange: (String) -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
            ),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            decorationBox = { inner ->
                if (query.isEmpty()) {
                    Text(
                        text = "Search Xbox Cloud Gaming",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                    )
                }
                inner()
            },
        )
    }
}

@Composable
private fun XboxChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun XboxCard(title: XboxTitle, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = title.posterUrl.ifEmpty { title.tileUrl },
            contentDescription = title.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = title.title,
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (title.publisher.isNotBlank()) {
            Text(
                text = title.publisher,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun XboxSignInDialog(
    login: XboxDeviceLogin,
    state: String,
    error: String?,
    onOpenLink: () -> Unit,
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
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .padding(24.dp)
                .fillMaxWidth(),
        ) {
            Column(Modifier.padding(24.dp)) {
                Text(
                    "Xbox account",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Enter this code at microsoft.com/link. OpenNOW never sees your password.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(16.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = login.userCode.ifEmpty { "—" },
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                    )
                }
                if (error != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = onOpenLink) { Text("Open microsoft.com/link") }
                    OutlinedButton(onClick = onDismiss) {
                        Text(if (state == "pending") "Waiting…" else "Cancel")
                    }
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
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .padding(20.dp)
                .fillMaxWidth(),
        ) {
            when (state) {
                is XboxDetailState.Loading -> Box(
                    Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }

                is XboxDetailState.Failed -> Text(
                    state.message,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(24.dp),
                )

                is XboxDetailState.Ready -> Column(
                    Modifier
                        .height(520.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    AsyncImage(
                        model = state.title.heroUrl.ifEmpty { state.title.posterUrl },
                        contentDescription = state.title.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                    )
                    Column(Modifier.padding(20.dp)) {
                        Text(
                            state.title.title,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Black,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            listOfNotNull(
                                state.title.publisher.takeIf { it.isNotBlank() },
                                state.title.categories.firstOrNull(),
                                state.title.rating.takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { onPlay(state.title) }) { Text("Play") }
                            OutlinedButton(onClick = onDismiss) { Text("Close") }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            state.title.description.ifBlank { state.title.shortDescription },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                    }
                }
            }
        }
    }
}
