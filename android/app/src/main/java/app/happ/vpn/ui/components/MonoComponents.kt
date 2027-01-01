package app.happ.vpn.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.happ.vpn.ui.theme.Mono
import app.happ.vpn.ui.theme.MonoSize
import java.util.Locale

/**
 * Flat building blocks shared by every screen. No elevation, no gradients, no ripples
 * beyond the platform default: fills, 1 dp hairlines and square-ish 3 dp corners only.
 */

@Composable
fun MonoField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    textStyle: TextStyle = TextStyle.Default,
    enabled: Boolean = true
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        textStyle = textStyle,
        label = { Text(label) },
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        shape = RoundedCornerShape(3.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Mono.White,
            unfocusedTextColor = Mono.White,
            disabledTextColor = Mono.Gray,
            focusedContainerColor = Mono.Surface,
            unfocusedContainerColor = Mono.Surface,
            disabledContainerColor = Mono.Surface,
            cursorColor = Mono.Accent,
            focusedBorderColor = Mono.Accent,
            unfocusedBorderColor = Mono.Line,
            disabledBorderColor = Mono.LineSoft,
            errorBorderColor = Mono.Danger,
            focusedLabelColor = Mono.Accent,
            unfocusedLabelColor = Mono.Gray,
            disabledLabelColor = Mono.Line
        )
    )
}

@Composable
fun MonoPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(3.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Mono.Accent,
            contentColor = Mono.OnAccent,
            disabledContainerColor = Mono.AccentSoft,
            disabledContentColor = Mono.Gray
        ),
        border = BorderStroke(1.dp, if (enabled) Mono.Accent else Mono.Line),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            disabledElevation = 0.dp,
            hoveredElevation = 0.dp,
            focusedElevation = 0.dp
        )
    ) {
        Text(text, fontSize = MonoSize(13))
    }
}

@Composable
fun MonoSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(3.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = Mono.Accent2,
            disabledContentColor = Mono.Gray
        ),
        border = BorderStroke(1.dp, if (enabled) Mono.Line else Mono.LineSoft)
    ) {
        Text(text, fontSize = MonoSize(13))
    }
}

@Composable
fun MonoDialogFrame(
    title: String,
    onDismissRequest: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = onDismissRequest) {
        Box(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .background(Mono.Surface, RoundedCornerShape(4.dp))
                .border(1.dp, Mono.Line, RoundedCornerShape(4.dp))
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, color = Mono.White, fontSize = MonoSize(18))
                content()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions
                )
            }
        }
    }
}

@Composable
fun MonoSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(Locale.ROOT),
        modifier = modifier.padding(top = 8.dp, bottom = 4.dp),
        color = Mono.Gray,
        fontSize = MonoSize(11),
        letterSpacing = 1.2.sp
    )
}

@Composable
fun MonoDivider(modifier: Modifier = Modifier) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Mono.LineSoft))
}

@Composable
fun MonoSpacer(height: Int) {
    Spacer(Modifier.height(height.dp))
}

@Composable
fun MonochromeSwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = Mono.OnAccent,
    checkedTrackColor = Mono.Accent,
    checkedBorderColor = Mono.Accent,
    uncheckedThumbColor = Mono.Gray,
    uncheckedTrackColor = Mono.Surface,
    uncheckedBorderColor = Mono.Line,
    disabledCheckedThumbColor = Mono.Gray,
    disabledCheckedTrackColor = Mono.Line,
    disabledUncheckedThumbColor = Mono.Line,
    disabledUncheckedTrackColor = Mono.Black
)

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = Mono.Gray, fontSize = MonoSize(12))
}
