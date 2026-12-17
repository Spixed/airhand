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
import androidx.compose.material3.MaterialTheme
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
import app.airhand.android.ui.components.AirhandChoiceChip
import app.airhand.android.ui.components.AirhandDivider
import app.airhand.android.ui.components.AirhandSlider
import app.airhand.android.ui.components.AirhandSwitch
import app.airhand.android.ui.phone.presetName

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
    val c = MaterialTheme.colorScheme

    Column(modifier = modifier.fillMaxWidth()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Preset.entries.forEach { p ->
                AirhandChoiceChip(
                    label = presetName(p),
                    selected = p == currentPreset,
                    onClick = { onChange(p.quality(quality.codec)) },
                )
            }
            if (currentPreset == null) {
                AirhandChoiceChip(
                    label = stringResource(R.string.preset_custom),
                    selected = true,
                    enabled = false,
                    onClick = {},
                )
            }
        }

        AirhandDivider(Modifier.padding(vertical = 12.dp), startIndent = 0.dp)

        Text(stringResource(R.string.quality_resolution), style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Quality.RES_OPTIONS.forEach { res ->
                val label = if (res == 0) stringResource(R.string.quality_native) else if (res == 2160) "4K" else "${res}p"
                AirhandChoiceChip(
                    label = label,
                    selected = quality.maxShort == res,
                    onClick = { onChange(quality.copy(maxShort = res)) },
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.quality_fps), style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Quality.FPS_OPTIONS.forEach { fps ->
                AirhandChoiceChip(
                    label = "$fps",
                    selected = quality.fps == fps,
                    onClick = { onChange(quality.copy(fps = fps)) },
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.quality_bitrate), style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
            Text(Quality.formatKbps(quality.kbps), style = MaterialTheme.typography.labelLarge, color = c.onSurface)
        }
        Spacer(Modifier.height(4.dp))
        AirhandSlider(
            value = Quality.kbpsToSlider(quality.kbps),
            onValueChange = { v -> onChange(quality.copy(kbps = Quality.sliderToKbps(v))) },
            valueRange = 0f..100f,
            valueLabel = { v -> Quality.formatKbps(Quality.sliderToKbps(v)) },
        )

        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.quality_adaptive), style = MaterialTheme.typography.bodyLarge)
            AirhandSwitch(checked = quality.adaptive, onCheckedChange = { onChange(quality.copy(adaptive = it)) })
        }

        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.codec), style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onCodecChange != null) {
                AirhandChoiceChip(
                    label = stringResource(R.string.codec_auto),
                    selected = autoCodec,
                    onClick = { onCodecChange(null) },
                )
            }
            Codec.PRIORITY.reversed().forEach { codec ->
                val ok = codec in usableCodecs
                AirhandChoiceChip(
                    label = codec.label,
                    selected = !autoCodec && quality.codec == codec,
                    enabled = ok,
                    onClick = {
                        if (onCodecChange != null) onCodecChange(codec) else onChange(quality.copy(codec = codec))
                    },
                )
            }
        }
    }
}
