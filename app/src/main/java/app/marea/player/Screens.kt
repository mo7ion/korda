package app.marea.player

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Calendar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

// ---------- Adesso ----------

private fun skyOf(moment: Moment): List<Color> = when (moment) {
    Moment.MORNING -> listOf(Color(0xFFFFA24C), Color(0xFFB5385F))
    Moment.AFTERNOON -> listOf(Color(0xFFE0567A), Color(0xFF6B2C78))
    Moment.EVENING -> listOf(Color(0xFF9C3B78), Color(0xFF38204F))
    Moment.NIGHT -> listOf(Color(0xFF4A2C63), Color(0xFF1D1526))
}

@Composable
fun NowScreen(vm: MareaViewModel, onMenu: (MenuTarget) -> Unit) {
    val data by Store.data.collectAsStateWithLifecycle()
    val tracks = vm.tracks.orEmpty()
    val moment = Moment.of(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
    val recent = remember(vm.byId, data.history) {
        data.history.filter { it.famous != null || it.trackId in vm.byId }.take(15)
    }
    val loved = remember(vm.byId, data.stats) {
        data.stats.entries.filter { it.value.count >= 3 }.sortedByDescending { it.value.count }
            .mapNotNull { vm.byId[it.key] }.take(12)
    }
    var opened by remember { mutableStateOf<StoreSong?>(null) }
    val trending = (vm.trending as? Load.Ready)?.tracks.orEmpty()
    val pool = remember(tracks, trending, data.stats) {
        (trending + tracks + data.stats.keys.mapNotNull { vm.byId[it] }).distinctBy { it.id }
    }

    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr(moment.greeting), Modifier.weight(1f), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                IconAction(R.drawable.ic_info, tr(R.string.language_info), Mist) { vm.infoOpen = true }
            }
        }
        item {
            ChordCard(moment, pool.size) { vm.playAll(tideMix(pool, data.stats, moment), shuffle = false) }
        }
        if (recent.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionTitle(tr(R.string.sec_recent)) }
                    TextButton(
                        onClick = {
                            vm.shelf = shelves.indexOf(R.string.history)
                            vm.tab = Tab.COLLECTION
                        },
                        modifier = Modifier.padding(top = 16.dp, end = 8.dp)
                    ) { Text(tr(R.string.history), fontWeight = FontWeight.Bold) }
                }
            }
            item {
                val songs = recent.mapNotNull { h -> h.trackId?.let { vm.byId[it] } }
                val famous = recent.mapNotNull { it.famous }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(recent, key = { it.key }) { h ->
                        val track = h.trackId?.let { vm.byId[it] }
                        val song = h.famous
                        if (track != null) {
                            TrackCard(track, vm.player.trackId == track.id, { onMenu(MenuTarget(track)) }) {
                                vm.play(songs, songs.indexOf(track))
                            }
                        } else if (song != null) {
                            StoreCard(null, song, { opened = song }) { if (!vm.playFamous(song, famous)) opened = song }
                        }
                    }
                }
            }
        }
        if (vm.hits.isNotEmpty()) {
            item { SectionTitle(tr(R.string.hits)) }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    itemsIndexed(vm.hits) { i, s ->
                        StoreCard(i + 1, s, { opened = s }) { if (!vm.playFamous(s, vm.hits)) opened = s }
                    }
                }
            }
        }
        shelf(R.string.trending, trending.take(12), vm, onMenu)
        shelf(R.string.sec_loved, loved, vm, onMenu)
        shelf(R.string.all_time, vm.allTime, vm, onMenu)
        section(R.string.more_songs, trending.drop(12), vm, onMenu)
        if (vm.trending is Load.Loading) item { SkeletonRows() }
        if (vm.trending is Load.Failed) item { Offline { vm.loadTrending() } }
    }
    opened?.let { FamousSheet(vm, it) { opened = null } }
}

/** Posizione in classifica, copertina e titolo: il brano lo suona l'app musicale collegata. */
@Composable
private fun StoreCard(rank: Int?, song: StoreSong, onOptions: () -> Unit, onClick: () -> Unit) {
    Column(
        Modifier.width(148.dp).clip(RoundedCornerShape(10.dp))
            .combinedClickable(onLongClick = onOptions, onClick = onClick).padding(bottom = 8.dp)
    ) {
        Cover(song.title.hashCode().toLong(), song.title, Modifier.size(148.dp), corner = 10, art = song.artworkUrl)
        Text(
            if (rank == null) song.title else "$rank. ${song.title}", Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium
        )
        Text(
            song.artist, Modifier.padding(horizontal = 4.dp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = Mist, fontSize = 13.sp
        )
    }
}

/** Fila di copertine da scorrere di lato; tenendo premuto si apre il menu del brano. */
private fun androidx.compose.foundation.lazy.LazyListScope.shelf(
    title: Int, list: List<Track>, vm: MareaViewModel, onMenu: (MenuTarget) -> Unit
) {
    if (list.isEmpty()) return
    item { SectionTitle(tr(title)) }
    item {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            itemsIndexed(list, key = { _, t -> t.id }) { i, t ->
                TrackCard(t, vm.player.trackId == t.id, { onMenu(MenuTarget(t)) }) { vm.play(list, i) }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(
    title: Int, list: List<Track>, vm: MareaViewModel, onMenu: (MenuTarget) -> Unit
) {
    if (list.isEmpty()) return
    item { SectionTitle(tr(title)) }
    itemsIndexed(list) { i, t ->
        TrackRow(t, vm.player.trackId == t.id, { onMenu(MenuTarget(t)) }) { vm.play(list, i) }
    }
}

/** Il riquadro d'apertura: colori diversi secondo l'ora e corde che vibrano. */
@Composable
private fun ChordCard(moment: Moment, total: Int, onPlay: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp).heightIn(min = 176.dp).clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(skyOf(moment)))
    ) {
        Canvas(Modifier.matchParentSize()) {
            // Sei corde fissate ai bordi: più sono in basso, più vibrano.
            for (n in 0 until 6) {
                val y = size.height * (0.30f + n * 0.12f)
                val swing = size.height * 0.012f * (n + 1)
                val path = Path()
                path.moveTo(0f, y)
                for (i in 1..80) {
                    val t = i / 80f
                    val fixed = sin(t * PI.toFloat())
                    path.lineTo(size.width * t, y + sin(t * PI.toFloat() * (3 + n)) * fixed * swing)
                }
                drawPath(path, Foam.copy(alpha = 0.10f + n * 0.03f), style = Stroke(width = (1f + n * 0.4f).dp.toPx()))
            }
        }
        Column(Modifier.padding(24.dp)) {
            Text(tr(moment.mixName), fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(4.dp))
            Text(tr(R.string.mix_line, tr(moment.hint), countTracks(total)), color = Foam)
            Spacer(Modifier.height(28.dp))
            Button(onClick = onPlay, modifier = Modifier.height(52.dp)) {
                Icon(painterResource(R.drawable.ic_play), null)
                Spacer(Modifier.width(8.dp))
                Text(tr(R.string.listen), fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ---------- Cerca ----------

@Composable
private fun Offline(onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(tr(R.string.no_net_title), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(tr(R.string.no_net_body), color = Mist)
        TextButton(onClick = onRetry) { Text(tr(R.string.retry)) }
    }
}

@Composable
fun SearchScreen(vm: MareaViewModel, onMenu: (MenuTarget) -> Unit) {
    val focus = LocalFocusManager.current
    val query = vm.query
    val genre = vm.genre
    val phone = vm.tracks.orEmpty()
    // La ricerca parte solo dopo una pausa nella digitazione.
    val term by produceState(query.trim(), query) {
        if (query.isNotBlank()) delay(400)
        value = query.trim()
    }
    BackHandler(enabled = query.isNotEmpty() || genre != null) {
        if (query.isNotEmpty()) vm.query = "" else vm.genre = null
    }

    Column(Modifier.fillMaxSize()) {
        TextField(
            value = query,
            onValueChange = { vm.query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            placeholder = { Text(tr(R.string.search_field), color = Mist) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null, tint = Mist) },
            trailingIcon = {
                if (query.isNotEmpty()) IconAction(R.drawable.ic_close, tr(R.string.clear), size = 20) { vm.query = "" }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                Store.saveSearch(query)
                focus.clearFocus()
            }),
            shape = RoundedCornerShape(12.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Foam.copy(alpha = 0.12f), unfocusedContainerColor = Foam.copy(alpha = 0.10f),
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
            )
        )
        if (query.isNotBlank()) Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                SearchFilter.ALL to R.string.filter_all, SearchFilter.SONGS to R.string.filter_songs,
                SearchFilter.ARTISTS to R.string.artists, SearchFilter.PLAYLISTS to R.string.playlists
            ).forEach { (f, label) -> GlassPill(tr(label), vm.filter == f) { vm.filter = f } }
        }
        when {
            query.isNotBlank() && term.isNotEmpty() -> key(term) { Results(vm, term, phone, onMenu) }
            query.isNotBlank() -> SkeletonRows()
            genre != null -> key(genre) { GenreList(vm, genre, onMenu) }
            else -> GenreGrid(vm) { vm.genre = it }
        }
    }
}

@Composable
private fun GenreGrid(vm: MareaViewModel, onPick: (String) -> Unit) {
    val data by Store.data.collectAsStateWithLifecycle()
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (data.searches.isNotEmpty()) item {
            Column {
                Text(tr(R.string.recent_searches), Modifier.padding(top = 8.dp, bottom = 4.dp), fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
                data.searches.take(6).forEach { text ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { vm.query = text },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(painterResource(R.drawable.ic_history), null, Modifier.size(20.dp), tint = Mist)
                        Text(text, Modifier.weight(1f).padding(horizontal = 14.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconAction(R.drawable.ic_close, tr(R.string.search_remove, text), Mist, 18) { Store.removeSearch(text) }
                    }
                }
            }
        }
        item {
            Text(tr(R.string.genres), Modifier.padding(top = 8.dp), fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
        }
        itemsIndexed(Catalog.genres.chunked(2)) { row, pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEachIndexed { i, name ->
                    val seed = (row * 2 + i).toLong()
                    val tint = coverTint(seed)
                    Box(
                        Modifier.weight(1f).height(84.dp).clip(RoundedCornerShape(12.dp))
                            .background(Brush.linearGradient(listOf(tint, lerp(tint, Night, 0.55f))))
                            .clickable { onPick(name) }
                    ) {
                        Strings(Modifier.matchParentSize(), seed)
                        Text(
                            name, Modifier.align(Alignment.BottomStart).padding(12.dp),
                            fontWeight = FontWeight.ExtraBold, fontSize = 16.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GenreList(vm: MareaViewModel, genre: String, onMenu: (MenuTarget) -> Unit) {
    var attempt by remember { mutableStateOf(0) }
    val state by produceState<Load>(Load.Loading, attempt) {
        value = Load.Loading
        value = vm.fetch { Catalog.trending(genre) }
    }
    val list = (state as? Load.Ready)?.tracks.orEmpty()
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Row(Modifier.padding(start = 8.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                IconAction(R.drawable.ic_back, tr(R.string.back)) { vm.genre = null }
                Text(genre, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        if (state is Load.Loading) item { SkeletonRows() }
        if (state is Load.Failed) item { Offline { attempt++ } }
        if (list.isNotEmpty()) item { PlayButtons(vm, list) }
        itemsIndexed(list, key = { _, t -> t.id }) { i, t ->
            TrackRow(t, vm.player.trackId == t.id, { onMenu(MenuTarget(t)) }) { vm.play(list, i) }
        }
    }
}

/** Tutto ciò che riguarda [term]: artisti, brani famosi da aprire altrove e brani da ascoltare qui. */
@Composable
private fun Results(vm: MareaViewModel, term: String, phone: List<Track>, onMenu: (MenuTarget) -> Unit) {
    val focus = LocalFocusManager.current
    // Aprire un risultato vuol dire che la ricerca è servita: la si ricorda.
    fun done() {
        Store.saveSearch(term)
        focus.clearFocus()
    }
    val scope = rememberCoroutineScope()
    val scroll = rememberLazyListState()
    val country = LocalConfiguration.current.locales[0].country
    var attempt by remember { mutableStateOf(0) }
    var extra by remember { mutableStateOf(emptyList<Track>()) }
    var pages by remember { mutableStateOf(1) }
    var loadingMore by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var allFamous by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<StoreSong?>(null) }

    val online by produceState<Load>(Load.Loading, attempt) {
        value = Load.Loading
        value = vm.fetch { Catalog.search(term) }
    }
    val filter = vm.filter
    val showSongs = filter == SearchFilter.ALL || filter == SearchFilter.SONGS
    // null: ancora in arrivo.
    val foundArtists by produceState<List<ArtistCard>?>(null, attempt) { value = vm.optional { Catalog.artists(term) } }
    val foundPlaylists by produceState<List<PlaylistCard>?>(null, attempt) { value = vm.optional { Catalog.playlists(term) } }
    val artists = foundArtists.orEmpty()
    val playlists = foundPlaylists.orEmpty()
    val data by Store.data.collectAsStateWithLifecycle()
    val mine = remember(data.playlists) { data.playlists.filter { normalize(term) in normalize(it.name) } }
    val famous by produceState(emptyList<StoreSong>(), attempt) {
        delay(300) // Apple accetta poche richieste al minuto
        value = vm.optional { Catalog.famous(term, country) }
    }
    val state = online
    val songs = remember(state, extra, phone) {
        (searchTracks(phone, term) + (state as? Load.Ready)?.tracks.orEmpty() + extra).distinctBy { it.id }
    }

    // Le sezioni arrivano in momenti diversi: finché non tocchi la lista si resta all'inizio.
    val dragged by scroll.interactionSource.collectIsDraggedAsState()
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(dragged) {
        if (dragged) {
            touched = true
            focus.clearFocus()
        }
    }
    LaunchedEffect(state, foundArtists, foundPlaylists, famous) { if (!touched) scroll.scrollToItem(0) }
    LaunchedEffect(filter) { scroll.scrollToItem(0) }

    LazyColumn(state = scroll, contentPadding = PaddingValues(bottom = 16.dp)) {
        if (filter == SearchFilter.ARTISTS) {
            items(artists, key = { it.id }) { a ->
                GroupRow(onlineId(a.id), a.name, "Audius", corner = 28, art = a.picture) {
                    done()
                    vm.detail = Detail.Artist(a.name, a.id)
                }
            }
            if (foundArtists == null) item { SkeletonRows() }
            else if (artists.isEmpty()) item { NothingFound() }
        }
        if (filter == SearchFilter.PLAYLISTS) {
            playlistRows(mine, playlists, vm) { done() }
            if (foundPlaylists == null) item { SkeletonRows() }
            else if (mine.isEmpty() && playlists.isEmpty()) item { NothingFound() }
        }
        if (filter == SearchFilter.ALL && artists.isNotEmpty()) {
            item { SectionTitle(tr(R.string.artists)) }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(artists, key = { it.id }) { a ->
                        Column(
                            Modifier.width(92.dp).clip(RoundedCornerShape(12.dp)).clickable {
                                done()
                                vm.detail = Detail.Artist(a.name, a.id)
                            },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Cover(onlineId(a.id), a.name, Modifier.size(92.dp), corner = 46, art = a.picture)
                            Text(
                                a.name, Modifier.padding(vertical = 8.dp), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, fontSize = 13.sp, fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
        if (showSongs && famous.isNotEmpty()) {
            item { SectionTitle(tr(R.string.famous)) }
            item {
                Text(
                    tr(R.string.famous_hint), Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
                    color = Mist, fontSize = 13.sp, lineHeight = 18.sp
                )
            }
            items(if (allFamous) famous else famous.take(4)) { s ->
                StoreRow(s, onOptions = { opened = s }) {
                    done()
                    if (!vm.playFamous(s, famous)) opened = s
                }
            }
            if (!allFamous && famous.size > 4) item { MoreButton { allFamous = true } }
        }
        if (showSongs) item { SectionTitle(tr(R.string.play_here)) }
        if (state is Load.Failed) item { Offline { attempt++ } }
        if (showSongs && state is Load.Ready && songs.isEmpty()) item { NothingFound() }
        if (showSongs) itemsIndexed(songs, key = { _, t -> t.id }) { i, t ->
            TrackRow(t, vm.player.trackId == t.id, { onMenu(MenuTarget(t)) }) {
                done()
                vm.play(songs, i)
            }
        }
        if (showSongs && (state is Load.Loading || loadingMore)) item { SkeletonRows(if (loadingMore) 2 else 6) }
        if (showSongs && state is Load.Ready && state.tracks.isNotEmpty() && !finished && !loadingMore) item {
            MoreButton {
                loadingMore = true
                scope.launch {
                    val next = vm.fetch { Catalog.search(term, pages * Catalog.PAGE) }
                    if (next is Load.Ready) {
                        val known = songs.map { it.id }.toSet()
                        val fresh = next.tracks.filter { it.id !in known }
                        extra = extra + fresh
                        pages++
                        finished = fresh.isEmpty()
                    } else {
                        vm.say(R.string.no_net_body)
                    }
                    loadingMore = false
                }
            }
        }
        if (filter == SearchFilter.ALL && (mine.isNotEmpty() || playlists.isNotEmpty())) {
            item { SectionTitle(tr(R.string.playlists)) }
            playlistRows(mine, playlists.take(6), vm) { done() }
        }
        if (state is Load.Ready) item {
            Text(tr(R.string.powered), Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = Mist, fontSize = 12.sp)
        }
    }

    opened?.let { FamousSheet(vm, it) { opened = null } }
}

private fun androidx.compose.foundation.lazy.LazyListScope.playlistRows(
    mine: List<Playlist>, online: List<PlaylistCard>, vm: MareaViewModel, onOpen: () -> Unit
) {
    items(mine, key = { "mia" + it.id }) { p ->
        val first = p.trackIds.firstNotNullOfOrNull { vm.byId[it] }?.asPlaying()
        GroupRow(first?.seed ?: p.id, p.name, countTracks(p.trackIds.size), art = first?.art) {
            onOpen()
            vm.detail = Detail.OfPlaylist(p.id)
        }
    }
    items(online, key = { "online" + it.id }) { p ->
        val details = if (p.count > 0) p.author + " · " + countTracks(p.count) else p.author
        GroupRow(onlineId(p.id), p.name, details, art = p.picture) {
            onOpen()
            vm.detail = Detail.OnlinePlaylist(p.id, p.name)
        }
    }
}

@Composable
private fun NothingFound() {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(tr(R.string.none_title), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(tr(R.string.none_body), color = Mist)
    }
}

@Composable
private fun MoreButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.padding(start = 8.dp)) {
        Text(tr(R.string.show_more), fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StoreRow(song: StoreSong, onOptions: () -> Unit, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Cover(song.title.hashCode().toLong(), song.title, Modifier.size(52.dp), art = song.artworkUrl)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Mist, fontSize = 13.sp)
        }
        IconAction(R.drawable.ic_more, tr(R.string.options_for, song.title), Mist, onClick = onOptions)
    }
}

// ---------- Raccolta ----------

private val shelves = listOf(
    R.string.favorites, R.string.playlists, R.string.history, R.string.on_phone, R.string.albums, R.string.artists
)

@Composable
fun CollectionScreen(vm: MareaViewModel, access: PhoneAccess, onMenu: (MenuTarget) -> Unit) {
    val shelf = vm.shelf
    var naming by remember { mutableStateOf(false) }
    val data by Store.data.collectAsStateWithLifecycle()
    val tracks = vm.tracks.orEmpty()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr(R.string.tab_collection), Modifier.weight(1f), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
            IconAction(R.drawable.ic_info, tr(R.string.language_info), Mist) { vm.infoOpen = true }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            shelves.forEachIndexed { i, name ->
                FilterChip(selected = shelf == i, onClick = { vm.shelf = i }, label = { Text(tr(name)) })
            }
        }
        when (shelves[shelf]) {
            R.string.history -> HistoryList(vm, onMenu)
            R.string.favorites -> {
                val list = data.favorites.mapNotNull { vm.byId[it] }
                if (list.isEmpty()) EmptyState(tr(R.string.nofav_title), tr(R.string.nofav_body))
                else TrackList(vm, list, null, onMenu)
            }
            R.string.playlists -> LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                item { MenuRow(R.drawable.ic_add, tr(R.string.new_playlist), Amber) { naming = true } }
                items(data.playlists, key = { it.id }) { p ->
                    val list = p.trackIds.mapNotNull { vm.byId[it] }
                    val first = list.firstOrNull()
                    GroupRow(
                        first?.albumId ?: p.id, p.name, countTracks(list.size),
                        art = if (first?.remoteId == null) coverUri(first?.albumId ?: 0L) else first.artworkUrl
                    ) {
                        vm.detail = Detail.OfPlaylist(p.id)
                    }
                }
            }
            R.string.on_phone -> when {
                !access.granted -> AskPhoneAccess(access)
                tracks.isEmpty() -> EmptyState(tr(R.string.empty_title), tr(R.string.empty_body))
                else -> TrackList(vm, tracks, null, onMenu)
            }
            R.string.albums -> {
                val albums = remember(tracks) {
                    tracks.groupBy { it.albumId }.values.sortedBy { normalize(it.first().album) }
                }
                LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(albums, key = { it.first().albumId }) { list ->
                        val a = list.first()
                        GroupRow(a.albumId, a.album, a.artist) { vm.detail = Detail.Album(a.albumId) }
                    }
                }
            }
            else -> {
                val artists = remember(tracks) {
                    tracks.groupBy { it.artist }.toList().sortedBy { normalize(it.first) }
                }
                LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(artists, key = { it.first }) { (name, list) ->
                        GroupRow(list.first().albumId, name, countTracks(list.size), corner = 28) {
                            vm.detail = Detail.Artist(name)
                        }
                    }
                }
            }
        }
    }
    if (naming) NameDialog(onDismiss = { naming = false }) { name ->
        Store.createPlaylist(name)
        naming = false
    }
}

/** Tutti gli ascolti, giorno per giorno. */
@Composable
private fun HistoryList(vm: MareaViewModel, onMenu: (MenuTarget) -> Unit) {
    val data by Store.data.collectAsStateWithLifecycle()
    var opened by remember { mutableStateOf<StoreSong?>(null) }
    var confirming by remember { mutableStateOf(false) }
    val shown = remember(vm.byId, data.history) { data.history.filter { it.famous != null || it.trackId in vm.byId } }
    if (shown.isEmpty()) {
        EmptyState(tr(R.string.history_empty), tr(R.string.history_empty_body))
        return
    }
    val days = remember(shown) {
        shown.groupBy { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate() }
    }
    val songs = remember(shown) { shown.mapNotNull { h -> h.trackId?.let { vm.byId[it] } } }
    val famous = remember(shown) { shown.mapNotNull { it.famous } }
    val today = LocalDate.now()
    val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(LocalConfiguration.current.locales[0])

    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        days.forEach { (day, list) ->
            item(key = "giorno$day") {
                SectionTitle(
                    when (day) {
                        today -> tr(R.string.today)
                        today.minusDays(1) -> tr(R.string.yesterday)
                        else -> day.format(format)
                    }
                )
            }
            items(list, key = { it.key }) { h ->
                val track = h.trackId?.let { vm.byId[it] }
                val song = h.famous
                if (track != null) {
                    TrackRow(track, vm.player.trackId == track.id, { onMenu(MenuTarget(track)) }) { vm.play(songs, songs.indexOf(track)) }
                } else if (song != null) {
                    StoreRow(song, { opened = song }) { if (!vm.playFamous(song, famous)) opened = song }
                }
            }
        }
        item { MenuRow(R.drawable.ic_trash, tr(R.string.history_clear), Mist) { confirming = true } }
    }
    opened?.let { FamousSheet(vm, it) { opened = null } }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(tr(R.string.history_clear)) },
        text = { Text(tr(R.string.history_clear_body)) },
        confirmButton = {
            TextButton(onClick = {
                confirming = false
                Store.clearHistory()
            }) { Text(tr(R.string.delete)) }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text(tr(R.string.cancel)) } }
    )
}

@Composable
private fun GroupRow(
    coverId: Long, title: String, subtitle: String, corner: Int = 12, art: Any? = coverUri(coverId), onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Cover(coverId, title, Modifier.size(56.dp), corner, art)
        Column(Modifier.padding(start = 14.dp)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Mist, fontSize = 13.sp)
        }
    }
}

@Composable
private fun PlayButtons(vm: MareaViewModel, list: List<Track>) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(onClick = { vm.playAll(list, false) }, Modifier.weight(1f).height(48.dp)) {
            Icon(painterResource(R.drawable.ic_play), null)
            Spacer(Modifier.width(6.dp))
            Text(tr(R.string.listen))
        }
        OutlinedButton(onClick = { vm.playAll(list, true) }, Modifier.weight(1f).height(48.dp)) {
            Icon(painterResource(R.drawable.ic_shuffle), null)
            Spacer(Modifier.width(6.dp))
            Text(tr(R.string.shuffle))
        }
    }
}

@Composable
private fun TrackList(
    vm: MareaViewModel, list: List<Track>, playlistId: Long?, onMenu: (MenuTarget) -> Unit
) {
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        item { PlayButtons(vm, list) }
        itemsIndexed(list, key = { _, t -> t.id }) { i, t ->
            TrackRow(t, vm.player.trackId == t.id, { onMenu(MenuTarget(t, playlistId)) }) { vm.play(list, i) }
        }
    }
}

@Composable
fun DetailScreen(vm: MareaViewModel, detail: Detail, onMenu: (MenuTarget) -> Unit) {
    val data by Store.data.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf(false) }
    val tracks = vm.tracks.orEmpty()
    val playlist = (detail as? Detail.OfPlaylist)?.let { d -> data.playlists.find { it.id == d.id } }
    val artistId = (detail as? Detail.Artist)?.remoteId
    val remote by produceState<Load?>(null, detail) {
        val source: (() -> List<Track>)? = when {
            artistId != null -> { { Catalog.byArtist(artistId) } }
            detail is Detail.OnlinePlaylist -> { { Catalog.ofPlaylist(detail.id) } }
            else -> null
        }
        value = null
        if (source != null) {
            value = Load.Loading
            value = vm.fetch(source)
        }
    }
    val list = when (detail) {
        is Detail.Album -> tracks.filter { it.albumId == detail.id }.sortedBy { it.trackNumber }
        is Detail.Artist ->
            if (artistId == null) tracks.filter { it.artist == detail.name }
            else (remote as? Load.Ready)?.tracks.orEmpty()
        is Detail.OnlinePlaylist -> (remote as? Load.Ready)?.tracks.orEmpty()
        is Detail.OfPlaylist -> playlist?.trackIds.orEmpty().mapNotNull { vm.byId[it] }
    }
    val title = when (detail) {
        is Detail.Album -> list.firstOrNull()?.album ?: tr(R.string.album)
        is Detail.Artist -> detail.name
        is Detail.OnlinePlaylist -> detail.name
        is Detail.OfPlaylist -> playlist?.name ?: tr(R.string.playlist)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_back, tr(R.string.back)) { vm.detail = null }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    countTracks(list.size) + " · " + formatTime(list.sumOf { it.durationMs }),
                    color = Mist, fontSize = 13.sp
                )
            }
            if (playlist != null) IconAction(R.drawable.ic_trash, tr(R.string.delete_playlist), Mist) { confirming = true }
        }
        if (remote is Load.Loading) SkeletonRows()
        else if (remote is Load.Failed) EmptyState(tr(R.string.no_net_title), tr(R.string.no_net_body))
        else if (list.isEmpty()) EmptyState(tr(R.string.hollow_title), tr(R.string.hollow_body))
        else TrackList(vm, list, playlist?.id, onMenu)
    }

    if (confirming && playlist != null) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(tr(R.string.delete_ask, playlist.name)) },
        text = { Text(tr(R.string.delete_body)) },
        confirmButton = {
            TextButton(onClick = {
                confirming = false
                vm.detail = null
                Store.deletePlaylist(playlist.id)
            }) { Text(tr(R.string.delete)) }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text(tr(R.string.cancel)) } }
    )
}
