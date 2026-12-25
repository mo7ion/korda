package app.marea.player

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Ciò che serve per disegnare un brano, da qualunque parte arrivi. */
data class Playing(val key: Any, val title: String, val artist: String, val seed: Long, val art: Any?)

fun Track.asPlaying() = Playing(
    id, title, artist, if (remoteId == null) albumId else id, if (remoteId == null) coverUri(albumId) else artworkUrl
)

fun LinkedTrack.asPlaying() = Playing(title + artist, title, artist, title.hashCode().toLong(), art)

/** Colori ricavati dalla copertina: tre per lo sfondo e uno chiaro, sempre leggibile, per testi e comandi. */
data class ArtColors(val base: Color, val first: Color, val second: Color, val accent: Color)

private val idle = ArtColors(Night, Night, Night, Amber)

private fun tone(color: Int, light: Float, maxSaturation: Float): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color, hsl)
    hsl[1] = hsl[1].coerceAtMost(maxSaturation)
    hsl[2] = light
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun arrange(main: Int, vivid: Int, soft: Int) = ArtColors(
    base = tone(main, 0.13f, 0.40f),
    first = tone(vivid, 0.31f, 0.60f),
    second = tone(soft, 0.25f, 0.50f),
    accent = tone(vivid, 0.86f, 0.80f)
)

private suspend fun readColors(context: Context, art: Any?): ArtColors? = withContext(Dispatchers.Default) {
    if (art == null) return@withContext null
    runCatching {
        val request = ImageRequest.Builder(context).data(art).allowHardware(false).size(128).build()
        val picture = context.imageLoader.execute(request).drawable?.toBitmap() ?: return@runCatching null
        val readable = if (picture.config == Bitmap.Config.HARDWARE) picture.copy(Bitmap.Config.ARGB_8888, false) else picture
        val palette = Palette.from(readable).generate()
        val main = palette.dominantSwatch?.rgb ?: return@runCatching null
        val vivid = (palette.vibrantSwatch ?: palette.lightVibrantSwatch ?: palette.darkVibrantSwatch ?: palette.mutedSwatch)?.rgb ?: main
        val soft = (palette.mutedSwatch ?: palette.darkMutedSwatch ?: palette.darkVibrantSwatch)?.rgb ?: main
        arrange(main, vivid, soft)
    }.getOrNull()
}

/** I colori sfumano da un brano all'altro invece di scattare. */
@Composable
fun rememberArtColors(playing: Playing?): ArtColors {
    val context = LocalContext.current
    var target by remember { mutableStateOf(idle) }
    LaunchedEffect(playing?.key, playing?.art) {
        target = if (playing == null) idle else readColors(context, playing.art) ?: coverTint(playing.seed).toArgb().let { arrange(it, it, it) }
    }
    val base by animateColorAsState(target.base, tween(900), label = "base")
    val first by animateColorAsState(target.first, tween(900), label = "primo")
    val second by animateColorAsState(target.second, tween(900), label = "secondo")
    val accent by animateColorAsState(target.accent, tween(900), label = "accento")
    return ArtColors(base, first, second, accent)
}

/** Macchie di colore morbide che si spostano lentamente. */
@Composable
fun FlowingBackground(colors: ArtColors, modifier: Modifier = Modifier) {
    val turn = rememberInfiniteTransition(label = "sfondo").animateFloat(
        0f, (2 * PI).toFloat(), infiniteRepeatable(tween(26_000, easing = LinearEasing)), label = "sfondo"
    )
    Canvas(modifier) {
        val a = turn.value
        val radius = size.maxDimension * 0.62f
        fun spot(color: Color, x: Float, y: Float, strength: Float) {
            val center = Offset(size.width * x, size.height * y)
            drawRect(Brush.radialGradient(listOf(color.copy(alpha = strength), color.copy(alpha = 0f)), center, radius))
        }
        drawRect(colors.base)
        spot(colors.first, 0.15f + 0.18f * sin(a), 0.30f + 0.12f * cos(a), 0.95f)
        spot(colors.second, 0.90f + 0.15f * cos(a), 0.55f + 0.16f * sin(a), 0.95f)
        spot(colors.first, 0.45f + 0.25f * cos(2 * a), 1.00f + 0.08f * sin(a), 0.55f)
    }
}

fun Modifier.glass(shape: Shape, strength: Float = 0.12f): Modifier = this
    .clip(shape)
    .background(Foam.copy(alpha = strength))
    .border(1.dp, Brush.verticalGradient(listOf(Foam.copy(alpha = 0.26f), Foam.copy(alpha = 0.06f))), shape)

/** Pulsante a vetro: si abbassa sotto il dito e l'icona cambia con una dissolvenza. */
@Composable
fun GlassButton(
    icon: Int, label: String, size: Dp, iconSize: Dp, tint: Color = Foam, strength: Float = 0.12f, onClick: () -> Unit
) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.88f else 1f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "tocco")
    Box(
        Modifier.size(size).graphicsLayer {
            scaleX = scale
            scaleY = scale
        }.glass(CircleShape, strength)
            .clickable(touch, ripple(), onClickLabel = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            icon,
            transitionSpec = { (fadeIn(tween(160)) + scaleIn(tween(160), 0.6f)) togetherWith (fadeOut(tween(120)) + scaleOut(tween(120), 0.6f)) },
            label = "icona"
        ) { Icon(painterResource(it), label, Modifier.size(iconSize), tint = tint) }
    }
}

/** Scelta compatta, per i filtri della ricerca. */
@Composable
fun GlassPill(text: String, selected: Boolean, onClick: () -> Unit) {
    val back by animateColorAsState(if (selected) Foam else Foam.copy(alpha = 0.10f), tween(220), label = "filtro")
    val front by animateColorAsState(if (selected) Night else Foam, tween(220), label = "filtro")
    Box(
        Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(back)
            .clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = front, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
}
