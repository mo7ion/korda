package app.marea.player

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** Lingua scelta nell'app. Da Android 13 la conserva il sistema, prima la conserva Korda. */
object Lang {
    val all = listOf(
        "it" to "Italiano", "en" to "English", "es" to "Español", "fr" to "Français",
        "de" to "Deutsch", "pt" to "Português", "ru" to "Русский"
    )

    private fun prefs(context: Context) = context.getSharedPreferences("korda", Context.MODE_PRIVATE)

    fun welcomed(context: Context): Boolean = prefs(context).getBoolean("welcomed", false)

    fun setWelcomed(context: Context) = prefs(context).edit().putBoolean("welcomed", true).apply()

    fun wrap(context: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return context
        val tag = prefs(context).getString("lang", null) ?: return context
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale.forLanguageTag(tag))
        return context.createConfigurationContext(config)
    }

    fun choose(activity: Activity, tag: String) {
        if (Build.VERSION.SDK_INT >= 33) {
            activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        } else {
            prefs(activity).edit().putString("lang", tag).commit()
            activity.recreate()
        }
    }
}

/** Primo avvio, e poi "Lingua e informazioni" dalla Raccolta. */
@Composable
fun WelcomeScreen(vm: MareaViewModel, welcomed: Boolean, onLanguage: (String) -> Unit, onStart: () -> Unit) {
    val device = LocalConfiguration.current.locales[0].language
    val current = if (Lang.all.any { it.first == device }) device else "en"
    Column(Modifier.fillMaxSize().background(Night).safeDrawingPadding().padding(horizontal = 24.dp)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                painterResource(R.drawable.ic_launcher_foreground), null,
                Modifier.size(132.dp), tint = androidx.compose.ui.graphics.Color.Unspecified
            )
            Text("Korda", fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(tr(R.string.choose_language), Modifier.padding(top = 4.dp, bottom = 16.dp), color = Mist)
            Lang.all.forEach { (tag, name) ->
                val selected = tag == current
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp))
                        .background(if (selected) Amber else Deep)
                        .clickable { if (!selected) onLanguage(tag) }
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    Text(
                        name, color = if (selected) Night else Foam,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
            if (welcomed) {
                var editKey by remember { mutableStateOf(false) }
                TextButton(onClick = { editKey = true }) { Text(tr(R.string.key_title)) }
                if (editKey) KeyDialog(vm) { editKey = false }
            }
            Text(
                "© 2026 Korda\n" + tr(R.string.credits),
                Modifier.padding(vertical = 20.dp),
                color = Mist, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center
            )
            Row {
                TextButton(onClick = { vm.openWeb("https://www.youtube.com/t/terms") }) { Text(tr(R.string.yt_terms), fontSize = 12.sp) }
                TextButton(onClick = { vm.openWeb("https://policies.google.com/privacy") }) { Text(tr(R.string.google_privacy), fontSize = 12.sp) }
            }
        }
        Button(onClick = onStart, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).height(54.dp)) {
            Text(tr(R.string.start), fontWeight = FontWeight.Bold)
        }
    }
}
