package montafra.beam.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import montafra.beam.BeamFont
import montafra.beam.R
import montafra.beam.ui.theme.CardGap
import montafra.beam.ui.theme.LocalCardSpacing
import montafra.beam.ui.theme.cardShapeBottom
import montafra.beam.ui.theme.cardShapeMiddle
import montafra.beam.ui.theme.cardShapeSingle
import montafra.beam.ui.theme.cardShapeTop

/** One license the APK has to carry: what it covers, the license's name, and its text in assets. */
private data class LicenseEntry(val name: String, val license: String, val asset: String)

private const val ApacheLicense = "Apache License 2.0"
private const val ApacheAsset = "licenses/Apache-2.0.txt"

private val beamLicense = LicenseEntry("Beam", "MIT License", "licenses/Beam-MIT.txt")

/** What the build compiles in from Maven (and the icon set the drawables come from), all Apache-2.0. */
private val libraryLicenses = listOf(
    LicenseEntry("AndroidX & Jetpack Compose", ApacheLicense, ApacheAsset),
    LicenseEntry("Material Components for Android", ApacheLicense, ApacheAsset),
    LicenseEntry("Kotlin & kotlinx.coroutines", ApacheLicense, ApacheAsset),
    LicenseEntry("Material icons", ApacheLicense, ApacheAsset),
)

/** The font picker's own list, so a font can't ship without its license being listed here. */
private fun fontLicenses(): List<LicenseEntry> = BeamFont.entries.map { font ->
    val license = when {
        font.licenseFile.endsWith("-OFL.txt") -> "SIL Open Font License 1.1"
        else -> font.licenseFile.substringAfterLast('-').removeSuffix(".txt")
    }
    LicenseEntry(font.label, license, "licenses/fonts/${font.licenseFile}")
}

/**
 * The open-source licenses page, from the app info sheet: Beam's own MIT license, then every
 * bundled font and the libraries, each a card that opens to its full text.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesSheet(onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState()
    val fonts = remember { fontLicenses() }
    // Which cards are open, by name. All start closed: the texts are long and nobody needs them all.
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    val toggle = { name: String -> expanded[name] = expanded[name] != true }
    BeamSheet(
        onDismiss = onDismiss,
        sheetState = sheetState,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ico_license),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
            Text(
                text = stringResource(R.string.openSourceLicenses),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            LicenseCard(
                entry = beamLicense,
                expanded = expanded[beamLicense.name] == true,
                onToggle = { toggle(beamLicense.name) },
                shape = cardShapeSingle(),
            )
            Spacer(Modifier.height(LocalCardSpacing.current.group))
            LicenseGroup(stringResource(R.string.licensesFonts), fonts, expanded, toggle)
            Spacer(Modifier.height(LocalCardSpacing.current.group))
            LicenseGroup(stringResource(R.string.licensesLibraries), libraryLicenses, expanded, toggle)
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** A titled stack of license cards, shaped and spaced like a settings section. */
@Composable
private fun LicenseGroup(
    title: String,
    entries: List<LicenseEntry>,
    expanded: Map<String, Boolean>,
    onToggle: (String) -> Unit,
) {
    SectionHeader(title)
    Spacer(Modifier.height(8.dp))
    entries.forEachIndexed { index, entry ->
        if (index > 0) CardGap()
        LicenseCard(
            entry = entry,
            expanded = expanded[entry.name] == true,
            onToggle = { onToggle(entry.name) },
            shape = when {
                entries.size == 1 -> cardShapeSingle()
                index == 0 -> cardShapeTop()
                index == entries.lastIndex -> cardShapeBottom()
                else -> cardShapeMiddle()
            },
        )
    }
}

/** One component: its name and license as a header that opens the license's full text. */
@Composable
private fun LicenseCard(
    entry: LicenseEntry,
    expanded: Boolean,
    onToggle: () -> Unit,
    shape: Shape,
) {
    val context = LocalContext.current
    CollapsibleCard(
        expanded = expanded,
        onToggle = onToggle,
        shape = shape,
        header = {
            Column {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = entry.license,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    ) {
        // Composed only while the card is open, so a closed card never reads its asset.
        val text = remember(entry.asset) { readLicense(context, entry.asset) }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        )
    }
}

/**
 * A license text from assets, reflowed for a phone. The files are hard-wrapped at about 72
 * columns, which on a narrow card breaks most lines twice, so the lines of a paragraph are
 * joined back up. A line that ends short of the wrap width (a heading, a copyright line, the
 * Apache title block) keeps its own line, and dashed rules become plain paragraph breaks. Some
 * upstream files use CRLF, hence the normalising first.
 */
private fun readLicense(context: Context, asset: String): String {
    val raw = runCatching {
        context.assets.open(asset).bufferedReader().use { it.readText() }
    }.getOrNull() ?: return ""
    val out = StringBuilder()
    var prev: String? = null // the paragraph's last line so far, null between paragraphs
    for (line in raw.replace("\r\n", "\n").lines()) {
        val t = line.trim()
        if (t.isEmpty() || t.all { it == '-' || it == '=' }) {
            if (prev != null) out.append("\n\n")
            prev = null
            continue
        }
        when {
            prev == null -> Unit
            prev.length >= ReflowMinLine -> out.append(' ')
            else -> out.append('\n')
        }
        out.append(t)
        prev = t
    }
    return out.toString().trimEnd()
}

/** A line at least this long was wrapped by the file, not ended by its author. */
private const val ReflowMinLine = 50
