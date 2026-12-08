package app.airhand.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.airhand.android.R
import app.airhand.android.core.Codec
import app.airhand.android.core.Preset
import app.airhand.android.core.Quality
import app.airhand.android.ui.phone.presetName
import app.airhand.android.ui.theme.airhandSwitchColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QualityControls(
    quality: Quality,
    usableCodecs: List<Codec>,
    onChange: (Quality) -> Unit,
    modifier: Modifier = Modifier,
    autoCodec: Boolean = false,
    onCodecChange: ((Codec?) -> Unit)? = null,
) {
    val currentPreset = Preset.match(quality)

    Column(modifier = modifier.fillMaxWidth()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Preset.entries.forEach { p ->
                FilterChip(
                    selected = p == currentPreset,
                    onClick = { onChange(p.quality(quality.codec)) },
                    label = { Text(presetName(p)) },
                )
            }
            if (currentPreset == null) {
                FilterChip(
                    selected = true,
                    onClick = {},
                    enabled = false,
                    label = { Text(stringResource(R.string.preset_custom)) },
                )
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp))

        Text(stringResource(R.string.quality_resolution), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Quality.RES_OPTIONS.forEach { res ->
                val label = if (res == 0) stringResource(R.string.quality_native) else if (res == 2160) "4K" else "${res}p"
                FilterChip(
                    selected = quality.maxShort == res,
                    onClick = { onChange(quality.copy(maxShort = res)) },
                    label = { Text(label) },
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.quality_fps), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Quality.FPS_OPTIONS.forEach { fps ->
                FilterChip(
                    selected = quality.fps == fps,
                    onClick = { onChange(quality.copy(fps = fps)) },
                    label = { Text("$fps") },
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.quality_bitrate), style = MaterialTheme.typography.titleSmall)
            Text(Quality.formatKbps(quality.kbps), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = Quality.kbpsToSlider(quality.kbps),
            onValueChange = { v -> onChange(quality.copy(kbps = Quality.sliderToKbps(v))) },
            valueRange = 0f..100f,
        )

        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.quality_adaptive), style = MaterialTheme.typography.bodyLarge)
            Switch(checked = quality.adaptive, onCheckedChange = { onChange(quality.copy(adaptive = it)) }, colors = airhandSwitchColors())
        }

        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.codec), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onCodecChange != null) {
                FilterChip(
                    selected = autoCodec,
                    onClick = { onCodecChange(null) },
                    label = { Text(stringResource(R.string.codec_auto)) },
                )
            }
            Codec.PRIORITY.reversed().forEach { c ->
                val ok = c in usableCodecs
                FilterChip(
                    selected = !autoCodec && quality.codec == c,
                    onClick = {
                        if (onCodecChange != null) onCodecChange(c) else onChange(quality.copy(codec = c))
                    },
                    enabled = ok,
                    label = { Text(c.label) },
                )
            }
        }
    }
}
