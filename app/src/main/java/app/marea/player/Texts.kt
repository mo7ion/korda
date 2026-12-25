package app.marea.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

/** Testi dell'interfaccia: le traduzioni sono in res/values-xx/strings.xml. */
@Composable
fun tr(id: Int, vararg args: Any): String = stringResource(id, *args)

@Composable
fun countTracks(n: Int): String = pluralStringResource(R.plurals.tracks, n, n)

val Moment.greeting: Int
    get() = when (this) {
        Moment.MORNING -> R.string.greet_morning
        Moment.AFTERNOON -> R.string.greet_afternoon
        Moment.EVENING -> R.string.greet_evening
        Moment.NIGHT -> R.string.greet_night
    }

val Moment.mixName: Int
    get() = when (this) {
        Moment.MORNING -> R.string.mix_morning
        Moment.AFTERNOON -> R.string.mix_afternoon
        Moment.EVENING -> R.string.mix_evening
        Moment.NIGHT -> R.string.mix_night
    }

val Moment.hint: Int
    get() = when (this) {
        Moment.MORNING -> R.string.hint_morning
        Moment.AFTERNOON -> R.string.hint_afternoon
        Moment.EVENING -> R.string.hint_evening
        Moment.NIGHT -> R.string.hint_night
    }
