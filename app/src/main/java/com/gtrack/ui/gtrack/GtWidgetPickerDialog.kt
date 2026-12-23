package com.gtrack.ui.gtrack

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gtrack.widgets.WidgetType

/**
 * Sélecteur de widget pour un emplacement de page.
 * Reprend le langage visuel de la configuration G-Track (panneau sombre, chips, catégories).
 */
@Composable
fun GtWidgetPickerDialog(
    current: WidgetType?,
    onSelect: (WidgetType) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .widthIn(max = 430.dp)
                    .fillMaxWidth(0.92f)
                    .fillMaxHeight(0.88f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(GtColors.Panel)
                    .border(1.dp, GtColors.Line, RoundedCornerShape(14.dp))
                    .padding(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "CHOISIR UN WIDGET",
                            color = GtColors.Text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.4.sp
                        )
                        Text(
                            "L'emplacement sera remplacé immédiatement.",
                            color = GtColors.Muted,
                            fontSize = 9.sp
                        )
                    }
                    GtBarIcon("✕", onDismiss)
                }

                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    GtWidgets.groupedChoices().forEach { (category, types) ->
                        item(key = "cat:${category.name}") {
                            Text(
                                stringResource(category.titleRes).uppercase(),
                                color = Color(0xFF5C6D7E),
                                fontSize = 9.sp,
                                letterSpacing = 1.5.sp,
                                modifier = Modifier.padding(top = 8.dp, bottom = 3.dp)
                            )
                        }
                        items(types, key = { it.id }) { type ->
                            val selected = type == current
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (selected) GtColors.Cyan.copy(alpha = 0.07f)
                                        else Color.Transparent
                                    )
                                    .clickable { onSelect(type) }
                                    .padding(horizontal = 8.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    gtWidgetLabel(type),
                                    color = if (selected) GtColors.Cyan else GtColors.Text,
                                    fontSize = 11.sp
                                )
                                Spacer(Modifier.weight(1f))
                                if (selected) {
                                    Text("✓", color = GtColors.Cyan, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
