package com.ecosort.app.ui.scan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ecosort.app.R
import com.ecosort.app.model.Recyclability
import com.ecosort.app.model.TrashpediaItem
import com.ecosort.app.ui.common.Pill
import com.ecosort.app.ui.common.disposalBin
import com.ecosort.app.ui.common.icon
import com.ecosort.app.ui.common.streamColors
import com.ecosort.app.ui.theme.Spacing

/**
 * The Trashpedia guidance popup: item-level disposal detail for one
 * detection, beyond the answer panel's category-level hint.
 *
 * Bin colour and icon are the app's one existing scheme (see
 * `DisposalBinUi.kt`) so this popup never disagrees with the camera overlay
 * or History about which bin something goes in -- only the text underneath is
 * new.
 */
@Composable
fun TrashpediaGuidanceDialog(
    item: TrashpediaItem,
    onDismiss: () -> Unit,
) {
    val colors = item.category.streamColors()
    val bin = item.category.disposalBin()

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colors.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = bin.icon(),
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(26.dp),
                )
            }
        },
        title = { Text(text = item.name, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Pill(text = stringResource(bin.labelRes))
                    Pill(text = stringResource(item.recyclability.labelRes()))
                }
                Text(text = item.instructions, style = MaterialTheme.typography.bodyLarge)
                if (item.note != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(
                            text = stringResource(R.string.trashpedia_note_label).uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = item.note,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.trashpedia_source_attribution),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.trashpedia_dismiss))
            }
        },
    )
}

private fun Recyclability.labelRes(): Int = when (this) {
    Recyclability.RECYCLABLE -> R.string.trashpedia_recyclable_yes
    Recyclability.NOT_RECYCLABLE -> R.string.trashpedia_recyclable_no
    Recyclability.CONDITIONAL -> R.string.trashpedia_recyclable_conditional
}
