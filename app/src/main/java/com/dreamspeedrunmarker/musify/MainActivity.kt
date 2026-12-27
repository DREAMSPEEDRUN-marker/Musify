package com.dreamspeedrunmarker.musify

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val duration: Long,
    val uri: Uri
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MusifyApp()
        }
    }
}

@Composable
fun AnimatedWaveBackground(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "waves")

    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 14000,
                easing = LinearEasing
            )
        ),
        label = "wave_phase"
    )

    Canvas(modifier = modifier) {
        val width = size.width
        val height = size.height

        for (wave in 0..5) {
            val baseY = height * (0.12f + wave * 0.145f)

            for (i in 0..75) {
                val progress = i / 75f
                val x = width * progress

                val y = baseY +
                    sin(progress * 9.0 + phase + wave).toFloat() *
                    height * 0.055f +
                    sin(progress * 17.0 - phase * 0.7 + wave).toFloat() *
                    height * 0.018f

                val brightness = abs(
                    sin(progress * 12.0 + phase + wave)
                ).toFloat()

                val alpha = 0.12f + brightness * 0.65f

                drawCircle(
                    color = Color.White.copy(alpha = alpha),
                    radius = if (i % 3 == 0) 2.1f else 1.2f,
                    center = androidx.compose.ui.geometry.Offset(x, y)
                )
            }
        }

        // Маленькие фоновые частицы
        for (i in 0..90) {
            val x = width * ((i * 37 % 97) / 97f)
            val y = height * ((i * 53 % 101) / 101f)

            drawCircle(
                color = Color.White.copy(alpha = 0.12f),
                radius = 1.1f,
                center = androidx.compose.ui.geometry.Offset(x, y)
            )
        }
    }
}

@Composable
fun MusifyApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val player = remember {
        ExoPlayer.Builder(context).build()
    }

    var tracks by remember {
        mutableStateOf(emptyList<Track>())
    }

    var search by remember {
        mutableStateOf("")
    }

    var currentIndex by remember {
        mutableIntStateOf(-1)
    }

    var playing by remember {
        mutableStateOf(false)
    }

    var position by remember {
        mutableLongStateOf(0L)
    }

    var duration by remember {
        mutableLongStateOf(0L)
    }

    val permission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    var allowed by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                permission
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            allowed = granted
        }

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
            selection =
                "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?"
            args = arrayOf("Music/%")
        } else {
            @Suppress("DEPRECATION")
            run {
                selection =
                    "${MediaStore.Audio.Media.DATA} LIKE ?"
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

            val idCol = cursor.getColumnIndexOrThrow(
                MediaStore.Audio.Media._ID
            )

            val titleCol = cursor.getColumnIndexOrThrow(
                MediaStore.Audio.Media.TITLE
            )

            val artistCol = cursor.getColumnIndexOrThrow(
                MediaStore.Audio.Media.ARTIST
            )

            val durationCol = cursor.getColumnIndexOrThrow(
                MediaStore.Audio.Media.DURATION
            )

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)

                val title =
                    cursor.getString(titleCol) ?: "Без названия"

                val artist =
                    cursor.getString(artistCol)
                        ?.takeUnless { it == "<unknown>" }
                        ?: "Неизвестный исполнитель"

                result.add(
                    Track(
                        id = id,
                        title = title,
                        artist = artist,
                        duration = cursor.getLong(durationCol),
                        uri = ContentUris.withAppendedId(
                            collection,
                            id
                        )
                    )
                )
            }
        }

        tracks = result
    }

    LaunchedEffect(Unit) {
        if (!allowed) {
            permissionLauncher.launch(permission)
        }
    }

    LaunchedEffect(allowed) {
        if (allowed) {
            scanMusic()
        }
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
            }
        }

        player.addListener(listener)

        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(playing) {
        while (playing) {
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.coerceAtLeast(0L)
            delay(400)
        }
    }

    val filtered = tracks.filter {
        it.title.contains(search, true) ||
        it.artist.contains(search, true)
    }

    val current = tracks.getOrNull(currentIndex)

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color.White,
            background = Color.Black,
            surface = Color(0xFF191919)
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black
        ) {
            Box(modifier = Modifier.fillMaxSize()) {

                AnimatedWaveBackground(
                    modifier = Modifier.fillMaxSize()
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            horizontal = 18.dp,
                            vertical = 16.dp
                        )
                ) {

                    // Верхняя панель
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Headphones,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )

                        Spacer(Modifier.width(10.dp))

                        Text(
                            "Musify",
                            color = Color.White,
                            fontSize = 27.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.weight(1f))

                        IconButton(
                            onClick = {
                                if (allowed) scanMusic()
                            }
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = "Обновить",
                                tint = Color.White
                            )
                        }
                    }

                    Spacer(Modifier.height(24.dp))

                    Text(
                        "Моя музыка",
                        color = Color.White,
                        fontSize = 29.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        "${tracks.size} треков • папка Music",
                        color = Color.LightGray,
                        fontSize = 13.sp
                    )

                    Spacer(Modifier.height(16.dp))

                    // Поиск
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = {
                            Text(
                                "Поиск музыки",
                                color = Color.Gray
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Search,
                                null,
                                tint = Color.Gray
                            )
                        },
                        shape = RoundedCornerShape(15.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Color.White,
                            unfocusedBorderColor = Color.DarkGray,
                            cursorColor = Color.White
                        )
                    )

                    Spacer(Modifier.height(14.dp))

                    if (!allowed) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                "Нужен доступ к аудиофайлам",
                                color = Color.White
                            )

                            Button(
                                onClick = {
                                    permissionLauncher.launch(permission)
                                }
                            ) {
                                Text("Разрешить доступ")
                            }
                        }
                    } else if (filtered.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    Icons.Default.Headphones,
                                    null,
                                    tint = Color.Gray,
                                    modifier = Modifier.size(48.dp)
                                )

                                Spacer(Modifier.height(12.dp))

                                Text(
                                    if (tracks.isEmpty())
                                        "В папке Music нет аудио"
                                    else
                                        "Ничего не найдено",
                                    color = Color.LightGray
                                )

                                Text(
                                    "Добавь музыку и нажми обновить",
                                    color = Color.Gray,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            items(
                                filtered,
                                key = { it.id }
                            ) { track ->

                                val index = tracks.indexOfFirst {
                                    it.id == track.id
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (index == currentIndex)
                                                Color(0xFF303030)
                                            else
                                                Color(0xFF171717),
                                            RoundedCornerShape(14.dp)
                                        )
                                        .clickable {
                                            player.setMediaItems(
                                                tracks.map {
                                                    MediaItem.fromUri(it.uri)
                                                },
                                                index,
                                                0L
                                            )
                                            player.prepare()
                                            player.play()
                                        }
                                        .padding(13.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        if (index == currentIndex && playing)
                                            Icons.Default.Equalizer
                                        else
                                            Icons.Default.MusicNote,
                                        null,
                                        tint = Color.White,
                                        modifier = Modifier.size(28.dp)
                                    )

                                    Spacer(Modifier.width(13.dp))

                                    Column(
                                        Modifier.weight(1f)
                                    ) {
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

                    // Нижний мини-плеер
                    if (current != null) {
                        Spacer(Modifier.height(12.dp))

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = Color(0xE6242424)
                            ),
                            shape = RoundedCornerShape(18.dp)
                        ) {
                            Column(
                                Modifier.padding(13.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        Modifier.weight(1f)
                                    ) {
                                        Text(
                                            "СЕЙЧАС ИГРАЕТ",
                                            color = Color.Gray,
                                            fontSize = 10.sp
                                        )

                                        Text(
                                            current.title,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )

                                        Text(
                                            current.artist,
                                            color = Color.Gray,
                                            fontSize = 12.sp
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            if (player.isPlaying) {
                                                player.pause()
                                            } else {
                                                player.play()
                                            }
                                        }
                                    ) {
                                        Icon(
                                            if (playing)
                                                Icons.Default.Pause
                                            else
                                                Icons.Default.PlayArrow,
                                            contentDescription = "Воспроизвести",
                                            tint = Color.White
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            player.seekToNextMediaItem()
                                        }
                                    ) {
                                        Icon(
                                            Icons.Default.SkipNext,
                                            contentDescription = "Следующий трек",
                                            tint = Color.White
                                        )
                                    }
                                }

                                Slider(
                                    value = if (duration > 0L)
                                        (position.toFloat() / duration)
                                            .coerceIn(0f, 1f)
                                    else
                                        0f,
                                    onValueChange = {
                                        if (duration > 0L) {
                                            position = (it * duration).toLong()
                                        }
                                    },
                                    onValueChangeFinished = {
                                        player.seekTo(position)
                                    },
                                    enabled = duration > 0L
                                )

                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        formatTime(position),
                                        color = Color.Gray,
                                        fontSize = 11.sp
                                    )

                                    Text(
                                        formatTime(duration),
                                        color = Color.Gray,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1000L
    return "%d:%02d".format(
        seconds / 60L,
        seconds % 60L
    )
}
