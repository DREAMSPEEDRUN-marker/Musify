package com.dreamspeedrunmarker.musify

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

private data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val duration: Long,
    val uri: Uri
)

private val themeNames = listOf(
    "Зелёная", "Синяя", "Фиолетовая", "Красная",
    "Оранжевая", "Белая", "Голубая", "Розовая"
)

private val themeColors = listOf(
    Color(0xFF42F58D),
    Color(0xFF399BFF),
    Color(0xFFB36BFF),
    Color(0xFFFF4D5E),
    Color(0xFFFFA33B),
    Color(0xFFFFFFFF),
    Color(0xFF35D9E8),
    Color(0xFFFF75C8)
)

class MainActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val token = SessionToken(
            this,
            ComponentName(this, MusifyPlaybackService::class.java)
        )
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture?.addListener(
            { runCatching { controllerFuture?.get() } },
            ContextCompat.getMainExecutor(this)
        )

        setContent { MusifyApp() }
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onDestroy()
    }
}

@Composable
private fun WaveBackground(
    accent: Color,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(11000, easing = LinearEasing)
        ),
        label = "phase"
    )

    Canvas(modifier) {
        val w = size.width
        val h = size.height

        for (line in 0..23) {
            for (point in 0..90) {
                val xPart = point / 90f
                val x = w * xPart
                val linePart = line / 23f

                val y = h * (0.34f + linePart * 0.43f) +
                    sin(xPart * 8.0 + phase + line * 0.12).toFloat() * h * 0.09f +
                    sin(xPart * 15.0 - phase * 0.65 + line * 0.2).toFloat() * h * 0.035f

                val glow = abs(
                    sin(xPart * 8.0 + phase + line * 0.12)
                ).toFloat()

                drawCircle(
                    color = accent.copy(alpha = 0.12f + glow * 0.58f),
                    radius = if (line % 3 == 0) 2.0f else 1.2f,
                    center = Offset(x, y)
                )
            }
        }

        for (i in 0..100) {
            val x = w * ((i * 37 % 97) / 97f)
            val y = h * ((i * 53 % 101) / 101f)
            drawCircle(
                color = Color.White.copy(alpha = 0.09f),
                radius = 1.1f,
                center = Offset(x, y)
            )
        }
    }
}

@Composable
private fun MusifyApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("musify_settings", 0)
    }

    var themeIndex by remember {
        mutableIntStateOf(prefs.getInt("theme", 0).coerceIn(0, 7))
    }
    val accent = themeColors[themeIndex]

    val player = remember { MusifyPlayer.get(context) }

    var tracks by remember { mutableStateOf(emptyList<Track>()) }
    var search by remember { mutableStateOf("") }
    var currentIndex by remember { mutableIntStateOf(-1) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var showPlayer by remember { mutableStateOf(false) }
    var showThemes by remember { mutableStateOf(false) }
    var showSplash by remember { mutableStateOf(true) }
    var favorites by remember { mutableStateOf(setOf<Long>()) }

    val permission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    var allowed by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context, permission
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { allowed = it }

    fun scanMusic() {
        val result = mutableListOf<Track>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        val projection = if (Build.VERSION.SDK_INT >= 29) {
            arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.RELATIVE_PATH
            )
        } else {
            arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATA
            )
        }

        val selection: String
        val args: Array<String>

        if (Build.VERSION.SDK_INT >= 29) {
            selection = "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?"
            args = arrayOf("Music/%")
        } else {
            @Suppress("DEPRECATION")
            run {
                selection = "${MediaStore.Audio.Media.DATA} LIKE ?"
                args = arrayOf("%/Music/%")
            }
        }

        context.contentResolver.query(
            collection,
            projection,
            selection,
            args,
            "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val title = cursor.getString(titleCol) ?: "Без названия"
                val artist = cursor.getString(artistCol)
                    ?.takeUnless { it == "<unknown>" }
                    ?: "Неизвестный исполнитель"

                result.add(
                    Track(
                        id = id,
                        title = title,
                        artist = artist,
                        duration = cursor.getLong(durationCol),
                        uri = ContentUris.withAppendedId(collection, id)
                    )
                )
            }
        }

        tracks = result
    }

    LaunchedEffect(Unit) {
        delay(1900)
        showSplash = false
        if (!allowed) permissionLauncher.launch(permission)
    }

    LaunchedEffect(allowed) {
        if (allowed) scanMusic()
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(value: Boolean) {
                playing = value
            }

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int
            ) {
                currentIndex = player.currentMediaItemIndex
                duration = player.duration.coerceAtLeast(0L)
                position = 0L
            }
        }

        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
        }
    }

    LaunchedEffect(playing) {
        while (playing) {
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.coerceAtLeast(0L)
            delay(350)
        }
    }

    val current = tracks.getOrNull(currentIndex)
    val filtered = tracks.filter {
        it.title.contains(search, true) ||
            it.artist.contains(search, true)
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = accent,
            onPrimary = Color.Black,
            secondary = accent,
            background = Color.Black,
            surface = Color(0xFF171717)
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black
        ) {
            Box(Modifier.fillMaxSize()) {
                WaveBackground(
                    accent = accent,
                    modifier = Modifier.fillMaxSize()
                )

                if (showSplash) {
                    SplashScreen()
                } else if (showPlayer && current != null) {
                    PlayerScreen(
                        track = current,
                        accent = accent,
                        playing = playing,
                        position = position,
                        duration = duration,
                        isFavorite = favorites.contains(current.id),
                        repeatMode = player.repeatMode,
                        shuffle = player.shuffleModeEnabled,
                        onBack = { showPlayer = false },
                        onPlayPause = {
                            if (player.isPlaying) player.pause()
                            else player.play()
                        },
                        onNext = { player.seekToNextMediaItem() },
                        onPrevious = { player.seekToPreviousMediaItem() },
                        onSeek = { position = it },
                        onSeekFinished = { player.seekTo(position) },
                        onFavorite = {
                            favorites = if (favorites.contains(current.id)) {
                                favorites - current.id
                            } else {
                                favorites + current.id
                            }
                        },
                        onRepeat = {
                            player.repeatMode = when (player.repeatMode) {
                                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                else -> Player.REPEAT_MODE_OFF
                            }
                        },
                        onShuffle = {
                            player.shuffleModeEnabled = !player.shuffleModeEnabled
                        },
                        onThemes = { showThemes = true }
                    )
                } else {
                    LibraryScreen(
                        tracks = filtered,
                        allCount = tracks.size,
                        search = search,
                        allowed = allowed,
                        accent = accent,
                        current = current,
                        playing = playing,
                        onSearch = { search = it },
                        onRefresh = { if (allowed) scanMusic() },
                        onPermission = { permissionLauncher.launch(permission) },
                        onTrackClick = { track ->
                            ContextCompat.startForegroundService(
                                context,
                                Intent(context, MusifyPlaybackService::class.java)
                            )
                            val index = tracks.indexOfFirst { it.id == track.id }
                            player.setMediaItems(
                                tracks.map { track ->
                MediaItem.Builder()
                    .setUri(track.uri)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(track.title)
                            .setArtist(track.artist)
                            .build()
                    )
                    .build()
            },
                                index,
                                0L
                            )
                            player.prepare()
                            player.play()
                            showPlayer = true
                        },
                        onMiniPlayer = { showPlayer = true },
                        onThemes = { showThemes = true }
                    )
                }

                if (showThemes) {
                    ThemeDialog(
                        selected = themeIndex,
                        onSelect = {
                            themeIndex = it
                            prefs.edit().putInt("theme", it).apply()
                        },
                        onDismiss = { showThemes = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun SplashScreen() {
    var showName by remember { mutableStateOf(false) }
    val mAlpha by animateFloatAsState(
        targetValue = if (showName) 1f else 0.75f,
        animationSpec = tween(900),
        label = "logo_m"
    )

    LaunchedEffect(Unit) {
        delay(500)
        showName = true
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "M",
                color = Color.White.copy(alpha = mAlpha),
                fontSize = 76.sp,
                fontWeight = FontWeight.Black
            )
            AnimatedVisibility(
                visible = showName,
                enter = fadeIn(tween(1000)) +
                    slideInHorizontally(
                        initialOffsetX = { it / 2 },
                        animationSpec = tween(1000, easing = FastOutSlowInEasing)
                    )
            ) {
                Text(
                    "usify",
                    color = Color.White,
                    fontSize = 54.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun AlbumPlaceholder(
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp
) {
    Box(
        Modifier.size(size)
            .background(Color.Black, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Default.Headphones,
            contentDescription = "Musify",
            tint = Color.White,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
private fun LibraryScreen(
    tracks: List<Track>,
    allCount: Int,
    search: String,
    allowed: Boolean,
    accent: Color,
    current: Track?,
    playing: Boolean,
    onSearch: (String) -> Unit,
    onRefresh: () -> Unit,
    onPermission: () -> Unit,
    onTrackClick: (Track) -> Unit,
    onMiniPlayer: () -> Unit,
    onThemes: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().padding(
            start = 18.dp, end = 18.dp, top = 18.dp, bottom = 10.dp
        )
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(44.dp).background(Color(0x77252525), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Headphones, null, tint = Color.White)
            }

            Spacer(Modifier.weight(1f))

            Text(
                "Musify",
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black
            )

            Spacer(Modifier.weight(1f))

            IconButton(onClick = onThemes) {
                Icon(Icons.Default.Tune, "Темы", tint = Color.White)
            }
        }

        Spacer(Modifier.height(28.dp))

        Text(
            "Моя музыка",
            color = Color.White,
            fontSize = 32.sp,
            fontWeight = FontWeight.ExtraBold
        )
        Text(
            "$allCount треков • папка Music",
            color = Color.LightGray,
            fontSize = 13.sp
        )

        Spacer(Modifier.height(18.dp))

        OutlinedTextField(
            value = search,
            onValueChange = onSearch,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("Поиск музыки") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            shape = RoundedCornerShape(18.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = accent,
                unfocusedBorderColor = Color.DarkGray,
                focusedLeadingIconColor = accent,
                unfocusedLeadingIconColor = Color.Gray,
                cursorColor = accent
            )
        )

        Spacer(Modifier.height(16.dp))

        if (!allowed) {
            Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Разреши доступ к аудиофайлам", color = Color.White)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onPermission,
                        colors = ButtonDefaults.buttonColors(containerColor = accent)
                    ) {
                        Text("Разрешить", color = Color.Black)
                    }
                }
            }
        } else if (tracks.isEmpty()) {
            Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.MusicOff,
                        null,
                        tint = Color.Gray,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("Музыка не найдена", color = Color.White)
                    Text("Добавь аудио в папку Music", color = Color.Gray)
                    TextButton(onClick = onRefresh) {
                        Text("Обновить библиотеку", color = accent)
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                items(tracks, key = { it.id }) { track ->
                    Row(
                        Modifier.fillMaxWidth()
                            .background(Color(0x66171717), RoundedCornerShape(16.dp))
                            .clickable { onTrackClick(track) }
                            .padding(13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AlbumPlaceholder(
                            size = 48.dp,
                            iconSize = 27.dp
                        )

                        Spacer(Modifier.width(13.dp))

                        Column(Modifier.weight(1f)) {
                            Text(
                                track.title,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                track.artist,
                                color = Color.Gray,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Text(
                            formatTime(track.duration),
                            color = Color.Gray,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        if (current != null) {
            Row(
                Modifier.fillMaxWidth()
                    .background(Color(0x88202020), RoundedCornerShape(18.dp))
                    .clickable(onClick = onMiniPlayer)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AlbumPlaceholder(size = 42.dp, iconSize = 24.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        current.title,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(current.artist, color = Color.Gray, fontSize = 11.sp)
                }
                Icon(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    null,
                    tint = Color.White
                )
            }
        }

        Spacer(Modifier.height(8.dp))

    }
}

@Composable
private fun PlayerScreen(
    track: Track,
    accent: Color,
    playing: Boolean,
    position: Long,
    duration: Long,
    isFavorite: Boolean,
    repeatMode: Int,
    shuffle: Boolean,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekFinished: () -> Unit,
    onFavorite: () -> Unit,
    onRepeat: () -> Unit,
    onShuffle: () -> Unit,
    onThemes: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().padding(
            horizontal = 22.dp, vertical = 16.dp
        ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircleAction(Icons.Default.KeyboardArrowDown, "Назад", onBack)
            Spacer(Modifier.weight(1f))
            Text(
                "Плейлист",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .background(Color(0x77292929), CircleShape)
                    .clickable(onClick = onBack)
                    .padding(horizontal = 22.dp, vertical = 13.dp)
            )
            Spacer(Modifier.weight(1f))
            CircleAction(Icons.Default.MoreVert, "Темы", onThemes)
        }

        Spacer(Modifier.weight(0.65f))

        Box(
            Modifier.fillMaxWidth().weight(2.4f),
            contentAlignment = Alignment.Center
        ) {
            WaveBackground(
                accent = accent,
                modifier = Modifier.fillMaxSize()
            )
            AlbumPlaceholder(
                size = 230.dp,
                iconSize = 105.dp
            )
        }

        Spacer(Modifier.height(18.dp))

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    color = Color.White,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(5.dp))
                Text(track.artist, color = Color.LightGray, fontSize = 15.sp)
            }
            IconButton(onClick = onFavorite) {
                Icon(
                    if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    null,
                    tint = if (isFavorite) accent else Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        Slider(
            value = if (duration > 0L)
                (position.toFloat() / duration).coerceIn(0f, 1f)
            else 0f,
            onValueChange = {
                if (duration > 0L) onSeek((it * duration).toLong())
            },
            onValueChangeFinished = onSeekFinished,
            enabled = duration > 0L,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = Color.DarkGray
            )
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(position), color = Color.LightGray, fontSize = 12.sp)
            Text(
                "-${formatTime((duration - position).coerceAtLeast(0L))}",
                color = Color.LightGray,
                fontSize = 12.sp
            )
        }

        Spacer(Modifier.height(20.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircleAction(
                Icons.Default.Repeat,
                "Повтор",
                onRepeat,
                tint = if (repeatMode != Player.REPEAT_MODE_OFF) accent else Color.White
            )

            IconButton(onClick = onPrevious, modifier = Modifier.size(54.dp)) {
                Icon(
                    Icons.Default.SkipPrevious,
                    null,
                    tint = Color.White,
                    modifier = Modifier.size(38.dp)
                )
            }

            Box(
                Modifier.size(82.dp)
                    .background(Color(0xFF333333), CircleShape)
                    .clickable(onClick = onPlayPause),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    null,
                    tint = Color.White,
                    modifier = Modifier.size(48.dp)
                )
            }

            IconButton(onClick = onNext, modifier = Modifier.size(54.dp)) {
                Icon(
                    Icons.Default.SkipNext,
                    null,
                    tint = Color.White,
                    modifier = Modifier.size(38.dp)
                )
            }

            CircleAction(
                Icons.Default.Shuffle,
                "Перемешать",
                onShuffle,
                tint = if (shuffle) accent else Color.White
            )
        }

        Spacer(Modifier.height(20.dp))

        Spacer(Modifier.weight(0.35f))
    }
}

@Composable
private fun CircleAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
    tint: Color = Color.White
) {
    Box(
        Modifier.size(54.dp)
            .background(Color(0x77292929), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, description, tint = tint)
    }
}

@Composable
private fun ThemeDialog(
    selected: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF191919),
        title = {
            Text("Оформление Musify", color = Color.White)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Выбери цвет волн и элементов плеера", color = Color.LightGray)

                themeNames.forEachIndexed { index, name ->
                    Row(
                        Modifier.fillMaxWidth()
                            .background(
                                if (selected == index) Color(0xFF303030)
                                else Color.Transparent,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelect(index) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(25.dp)
                                .background(themeColors[index], CircleShape)
                        )
                        Spacer(Modifier.width(13.dp))
                        Text(name, color = Color.White, modifier = Modifier.weight(1f))
                        if (selected == index) {
                            Icon(
                                Icons.Default.Check,
                                null,
                                tint = themeColors[index]
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Готово", color = Color.White)
            }
        }
    )
}

private fun formatTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1000L
    return "%d:%02d".format(seconds / 60L, seconds % 60L)
}
