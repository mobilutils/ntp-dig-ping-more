package io.github.mobilutils.ntp_dig_ping_more.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val DISABLED_TEXT_ALPHA = 0.38f

@Composable
fun AccessibleSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    leadingControl: Boolean = false,
    fillMaxWidth: Boolean = true,
    labelStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    labelFontWeight: FontWeight? = null,
    labelFontFamily: FontFamily? = null,
    labelColor: Color = Color.Unspecified,
    descriptionColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    controlSpacing: Dp = 12.dp,
    trailing: @Composable (() -> Unit)? = null,
) {
    AccessibleToggleRow(
        checked = checked,
        onCheckedChange = onCheckedChange,
        label = label,
        role = Role.Switch,
        modifier = modifier,
        description = description,
        enabled = enabled,
        leadingControl = leadingControl,
        fillMaxWidth = fillMaxWidth,
        labelStyle = labelStyle,
        labelFontWeight = labelFontWeight,
        labelFontFamily = labelFontFamily,
        labelColor = labelColor,
        descriptionColor = descriptionColor,
        controlSpacing = controlSpacing,
        trailing = trailing,
        control = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
            )
        },
    )
}

@Composable
fun AccessibleCheckboxRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    leadingControl: Boolean = true,
    fillMaxWidth: Boolean = true,
    labelStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    labelFontWeight: FontWeight? = null,
    labelFontFamily: FontFamily? = null,
    labelColor: Color = Color.Unspecified,
    descriptionColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    controlSpacing: Dp = 8.dp,
    trailing: @Composable (() -> Unit)? = null,
) {
    AccessibleToggleRow(
        checked = checked,
        onCheckedChange = onCheckedChange,
        label = label,
        role = Role.Checkbox,
        modifier = modifier,
        description = description,
        enabled = enabled,
        leadingControl = leadingControl,
        fillMaxWidth = fillMaxWidth,
        labelStyle = labelStyle,
        labelFontWeight = labelFontWeight,
        labelFontFamily = labelFontFamily,
        labelColor = labelColor,
        descriptionColor = descriptionColor,
        controlSpacing = controlSpacing,
        trailing = trailing,
        control = {
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
            )
        },
    )
}

@Composable
fun AccessibleRadioRow(
    selected: Boolean,
    onSelect: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    fillMaxWidth: Boolean = false,
    labelStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    labelColor: Color = Color.Unspecified,
    descriptionColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    controlSpacing: Dp = 4.dp,
    trailing: @Composable (() -> Unit)? = null,
) {
    val resolvedLabelColor = labelColor
        .takeOrElse { MaterialTheme.colorScheme.onSurface }
        .let { if (enabled) it else it.copy(alpha = DISABLED_TEXT_ALPHA) }
    val resolvedDescColor = if (enabled) {
        descriptionColor
    } else {
        descriptionColor.copy(alpha = DISABLED_TEXT_ALPHA)
    }

    Row(
        modifier = modifier
            .then(if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier)
            .heightIn(min = 48.dp)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onSelect,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = enabled,
        )
        if (controlSpacing > 0.dp) {
            Spacer(Modifier.width(controlSpacing))
        }
        Column(modifier = if (fillMaxWidth) Modifier.weight(1f) else Modifier) {
            Text(
                text = label,
                style = labelStyle,
                color = resolvedLabelColor,
            )
            if (description != null) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = resolvedDescColor,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
private fun AccessibleToggleRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String,
    role: Role,
    modifier: Modifier,
    description: String?,
    enabled: Boolean,
    leadingControl: Boolean,
    fillMaxWidth: Boolean,
    labelStyle: TextStyle,
    labelFontWeight: FontWeight?,
    labelFontFamily: FontFamily?,
    labelColor: Color,
    descriptionColor: Color,
    controlSpacing: Dp,
    trailing: @Composable (() -> Unit)?,
    control: @Composable () -> Unit,
) {
    val resolvedLabelColor = labelColor
        .takeOrElse { MaterialTheme.colorScheme.onSurface }
        .let { if (enabled) it else it.copy(alpha = DISABLED_TEXT_ALPHA) }
    val resolvedDescColor = if (enabled) {
        descriptionColor
    } else {
        descriptionColor.copy(alpha = DISABLED_TEXT_ALPHA)
    }

    val textBlock: @Composable (Modifier) -> Unit = { colModifier ->
        Column(modifier = colModifier) {
            Text(
                text = label,
                style = labelStyle,
                fontWeight = labelFontWeight,
                fontFamily = labelFontFamily,
                color = resolvedLabelColor,
            )
            if (description != null) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = resolvedDescColor,
                )
            }
        }
    }

    if (trailing == null) {
        Row(
            modifier = modifier
                .then(if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier)
                .heightIn(min = 48.dp)
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = role,
                    onValueChange = onCheckedChange,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingControl) {
                control()
                Spacer(Modifier.width(controlSpacing))
                textBlock(if (fillMaxWidth) Modifier.weight(1f) else Modifier)
            } else {
                textBlock(if (fillMaxWidth) Modifier.weight(1f) else Modifier)
                Spacer(Modifier.width(controlSpacing))
                control()
            }
        }
    } else {
        // Place trailing interactive content outside the toggleable node so it remains a separate focus target.
        Row(
            modifier = modifier
                .then(if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = checked,
                        enabled = enabled,
                        role = role,
                        onValueChange = onCheckedChange,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leadingControl) {
                    control()
                    Spacer(Modifier.width(controlSpacing))
                    textBlock(Modifier.weight(1f))
                } else {
                    textBlock(Modifier.weight(1f))
                    Spacer(Modifier.width(controlSpacing))
                    control()
                }
            }
            trailing()
        }
    }
}
