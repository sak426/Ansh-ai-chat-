package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Sleek Gemini-style hands-free Voice Chat dock for back-and-forth natural voice conversation.
 */
@Composable
fun HandsFreeVoiceChatDock(
    isListening: Boolean,
    isThinking: Boolean,
    isSpeaking: Boolean,
    rmsLevel: Float,
    partialTranscript: String,
    isLimitReached: Boolean,
    onTapPrimaryAction: () -> Unit,
    onEndVoiceChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "voice_pulse")
    val ambientPulse by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.10f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ambient_pulse"
    )
    val dynamicScale by animateFloatAsState(
        targetValue = when {
            isListening -> 1f + (rmsLevel * 0.28f)
            isSpeaking -> ambientPulse
            isThinking -> 1.04f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 120),
        label = "orb_scale"
    )

    val statusTitle = when {
        isLimitReached -> "Daily limit reached"
        isListening -> "Listening..."
        isThinking -> "Ansh AI is thinking..."
        isSpeaking -> "Ansh AI is speaking..."
        else -> "Hands-Free Voice Chat"
    }

    val statusSubtitle = when {
        isLimitReached -> "Credits reset automatically at midnight"
        partialTranscript.isNotBlank() -> "\"$partialTranscript\""
        isListening -> "Speak your question naturally in any language"
        isThinking -> "Verifying answer & preparing natural voice"
        isSpeaking -> "Tap stop to interrupt and ask a follow-up"
        else -> "Tap the mic button to speak"
    }

    val orbContainerColor = when {
        isListening -> MaterialTheme.colorScheme.primary
        isSpeaking -> MaterialTheme.colorScheme.secondary
        isThinking -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val orbContentColor = when {
        isListening -> MaterialTheme.colorScheme.onPrimary
        isSpeaking -> MaterialTheme.colorScheme.onSecondary
        isThinking -> MaterialTheme.colorScheme.onTertiary
        else -> MaterialTheme.colorScheme.onSurface
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    color = if (isListening || isSpeaking) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                    shape = RoundedCornerShape(26.dp)
                )
                .testTag("hands_free_voice_dock")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                // Pulsing live voice indicator orb
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(54.dp)
                ) {
                    if (isListening || isSpeaking) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .scale(dynamicScale)
                                .clip(CircleShape)
                                .background(orbContainerColor.copy(alpha = 0.24f))
                        )
                    }
                    FilledIconButton(
                        onClick = onTapPrimaryAction,
                        enabled = !isLimitReached && !isThinking,
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = orbContainerColor,
                            contentColor = orbContentColor,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("voice_chat_primary_orb_button")
                    ) {
                        Icon(
                            imageVector = when {
                                isSpeaking -> Icons.Rounded.Stop
                                isListening -> Icons.Rounded.GraphicEq
                                isThinking -> Icons.Rounded.AutoAwesome
                                else -> Icons.Rounded.Mic
                            },
                            contentDescription = when {
                                isSpeaking -> "Stop speaking and listen"
                                isListening -> "Stop listening"
                                else -> "Tap to speak"
                            }
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = statusTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = statusSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (partialTranscript.isNotBlank()) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                FilledIconButton(
                    onClick = onEndVoiceChat,
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("voice_chat_end_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CallEnd,
                        contentDescription = "End Voice Chat mode"
                    )
                }
            }
        }
    }
}
