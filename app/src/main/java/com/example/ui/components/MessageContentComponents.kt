package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ChatMessage
import kotlinx.coroutines.delay

private sealed interface AiContentBlock {
    data class TextBlock(val markdown: String) : AiContentBlock
    data class CodeBlock(val language: String, val code: String) : AiContentBlock
    data class FormattedBlock(val label: String, val content: String) : AiContentBlock
}

/**
 * Renders an AI response with Gemini-style formatting:
 * - Fenced code blocks (` ```lang ... ``` `) with a top-right Copy button
 * - Formatted callout/quote/math blocks (`> ...` or `$$ ... $$`) with a top-right Copy button
 * - Rich inline markdown (bold, italic, inline code, headings)
 */
@Composable
fun FormattedAiMessageContent(
    text: String,
    onCopyText: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val blocks = remember(text) { parseMarkdownBlocks(text) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        blocks.forEachIndexed { idx, block ->
            when (block) {
                is AiContentBlock.CodeBlock -> {
                    CopyableCodeBlockCard(
                        language = block.language,
                        code = block.code,
                        blockIndex = idx,
                        onCopy = { onCopyText(block.code) }
                    )
                }

                is AiContentBlock.FormattedBlock -> {
                    CopyableFormattedBlockCard(
                        label = block.label,
                        content = block.content,
                        blockIndex = idx,
                        onCopy = { onCopyText(block.content) }
                    )
                }

                is AiContentBlock.TextBlock -> {
                    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
                    val primaryColor = MaterialTheme.colorScheme.onBackground
                    val styled = remember(block.markdown, codeBg, primaryColor) {
                        buildRichMarkdownAnnotatedString(block.markdown, codeBg, primaryColor)
                    }
                    SelectionContainer {
                        Text(
                            text = styled,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CopyableCodeBlockCard(
    language: String,
    code: String,
    blockIndex: Int,
    onCopy: () -> Unit
) {
    var justCopied by remember(code) { mutableStateOf(false) }

    LaunchedEffect(justCopied) {
        if (justCopied) {
            delay(1800L)
            justCopied = false
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(14.dp)
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Top bar with language label and dedicated Copy button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
            ) {
                Text(
                    text = language.ifBlank { "code" }.lowercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace
                )

                Surface(
                    onClick = {
                        onCopy()
                        justCopied = true
                    },
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Transparent,
                    modifier = Modifier.testTag("copy_code_block_$blockIndex")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        Icon(
                            imageVector = if (justCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                            contentDescription = "Copy code block",
                            tint = if (justCopied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (justCopied) "Copied" else "Copy",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (justCopied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            SelectionContainer {
                Text(
                    text = code,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 20.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun CopyableFormattedBlockCard(
    label: String,
    content: String,
    blockIndex: Int,
    onCopy: () -> Unit
) {
    var justCopied by remember(content) { mutableStateOf(false) }

    LaunchedEffect(justCopied) {
        if (justCopied) {
            delay(1800L)
            justCopied = false
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(12.dp)
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 2.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )

                Surface(
                    onClick = {
                        onCopy()
                        justCopied = true
                    },
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Transparent,
                    modifier = Modifier.testTag("copy_formatted_block_$blockIndex")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        Icon(
                            imageVector = if (justCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                            contentDescription = "Copy formatted block",
                            tint = if (justCopied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (justCopied) "Copied" else "Copy",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (justCopied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(22.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.primary)
                )
                Spacer(modifier = Modifier.width(10.dp))
                SelectionContainer {
                    Text(
                        text = content,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = if (label == "Formula") FontFamily.Monospace else FontFamily.Default,
                            lineHeight = 21.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

/**
 * Gemini-style minimal action bar below every AI response:
 * Listen/Stop (TTS), Like, Dislike, and Copy full response.
 */
@Composable
fun AiMessageActionBar(
    message: ChatMessage,
    isSpeakingThisMessage: Boolean,
    onToggleSpeak: () -> Unit,
    onLike: () -> Unit,
    onDislike: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier
) {
    var copiedRecently by remember(message.id) { mutableStateOf(false) }

    LaunchedEffect(copiedRecently) {
        if (copiedRecently) {
            delay(1600L)
            copiedRecently = false
        }
    }

    val isLiked = message.feedback == "like"
    val isDisliked = message.feedback == "dislike"

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier.padding(top = 4.dp)
    ) {
        // 1. Listen / Stop Speaking (Natural TTS)
        IconButton(
            onClick = onToggleSpeak,
            modifier = Modifier
                .size(48.dp)
                .testTag("ai_action_speak_${message.id}")
        ) {
            Icon(
                imageVector = if (isSpeakingThisMessage) Icons.Rounded.StopCircle else Icons.Rounded.VolumeUp,
                contentDescription = if (isSpeakingThisMessage) "Stop reading aloud" else "Listen to response",
                tint = if (isSpeakingThisMessage) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(19.dp)
            )
        }

        // 2. Like (Thumbs Up)
        IconButton(
            onClick = onLike,
            modifier = Modifier
                .size(48.dp)
                .testTag("ai_action_like_${message.id}")
        ) {
            Icon(
                imageVector = if (isLiked) Icons.Rounded.ThumbUp else Icons.Outlined.ThumbUp,
                contentDescription = if (isLiked) "Remove like" else "Like response",
                tint = if (isLiked) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp)
            )
        }

        // 3. Dislike (Thumbs Down)
        IconButton(
            onClick = onDislike,
            modifier = Modifier
                .size(48.dp)
                .testTag("ai_action_dislike_${message.id}")
        ) {
            Icon(
                imageVector = if (isDisliked) Icons.Rounded.ThumbDown else Icons.Outlined.ThumbDown,
                contentDescription = if (isDisliked) "Remove dislike" else "Dislike response",
                tint = if (isDisliked) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp)
            )
        }

        // 4. Copy Full Response
        IconButton(
            onClick = {
                onCopy()
                copiedRecently = true
            },
            modifier = Modifier
                .size(48.dp)
                .testTag("ai_action_copy_${message.id}")
        ) {
            Icon(
                imageVector = if (copiedRecently) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                contentDescription = "Copy full response",
                tint = if (copiedRecently) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

private fun parseMarkdownBlocks(rawText: String): List<AiContentBlock> {
    val lines = rawText.replace("\r\n", "\n").split("\n")
    val result = mutableListOf<AiContentBlock>()
    val textBuffer = StringBuilder()

    fun flushText() {
        val trimmed = textBuffer.toString().trim()
        if (trimmed.isNotEmpty()) {
            result.add(AiContentBlock.TextBlock(trimmed))
        }
        textBuffer.clear()
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        // 1. Fenced code block ```lang ... ```
        if (trimmed.startsWith("```")) {
            flushText()
            val lang = trimmed.removePrefix("```").trim().take(24)
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines.add(lines[i])
                i++
            }
            if (i < lines.size && lines[i].trim().startsWith("```")) {
                i++ // consume closing fence
            }
            result.add(AiContentBlock.CodeBlock(language = lang, code = codeLines.joinToString("\n").trimEnd()))
            continue
        }

        // 2. Display math block $$ ... $$
        if (trimmed.startsWith("$$")) {
            flushText()
            if (trimmed.length > 4 && trimmed.endsWith("$$")) {
                val formula = trimmed.removePrefix("$$").removeSuffix("$$").trim()
                if (formula.isNotEmpty()) {
                    result.add(AiContentBlock.FormattedBlock(label = "Formula", content = formula))
                }
                i++
                continue
            }
            val mathLines = mutableListOf<String>()
            val firstRemainder = trimmed.removePrefix("$$").trim()
            if (firstRemainder.isNotEmpty()) mathLines.add(firstRemainder)
            i++
            while (i < lines.size && !lines[i].trim().endsWith("$$")) {
                mathLines.add(lines[i])
                i++
            }
            if (i < lines.size) {
                val lastRemainder = lines[i].trim().removeSuffix("$$").trim()
                if (lastRemainder.isNotEmpty()) mathLines.add(lastRemainder)
                i++
            }
            val content = mathLines.joinToString("\n").trim()
            if (content.isNotEmpty()) {
                result.add(AiContentBlock.FormattedBlock(label = "Formula", content = content))
            }
            continue
        }

        // 3. Formatted callout / blockquote (> ...)
        if (trimmed.startsWith(">")) {
            flushText()
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                quoteLines.add(lines[i].trim().removePrefix(">").trimStart())
                i++
            }
            val quoteText = quoteLines.joinToString("\n").trim()
            if (quoteText.isNotEmpty()) {
                result.add(AiContentBlock.FormattedBlock(label = "Highlight", content = quoteText))
            }
            continue
        }

        textBuffer.append(line)
        if (i < lines.lastIndex) textBuffer.append('\n')
        i++
    }

    flushText()
    return if (result.isEmpty()) listOf(AiContentBlock.TextBlock(rawText)) else result
}

private fun buildRichMarkdownAnnotatedString(
    markdown: String,
    inlineCodeBg: Color,
    headingColor: Color
): AnnotatedString = buildAnnotatedString {
    val lines = markdown.split("\n")
    lines.forEachIndexed { lineIdx, rawLine ->
        val trimmed = rawLine.trimStart()
        when {
            trimmed.startsWith("### ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = headingColor)) {
                    appendInlineMarkdown(trimmed.removePrefix("### "), inlineCodeBg)
                }
            }
            trimmed.startsWith("## ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp, color = headingColor)) {
                    appendInlineMarkdown(trimmed.removePrefix("## "), inlineCodeBg)
                }
            }
            trimmed.startsWith("# ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp, color = headingColor)) {
                    appendInlineMarkdown(trimmed.removePrefix("# "), inlineCodeBg)
                }
            }
            else -> appendInlineMarkdown(rawLine, inlineCodeBg)
        }
        if (lineIdx < lines.lastIndex) append("\n")
    }
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    line: String,
    inlineCodeBg: Color
) {
    var i = 0
    while (i < line.length) {
        // Bold **text**
        if (i + 1 < line.length && line[i] == '*' && line[i + 1] == '*') {
            val end = line.indexOf("**", startIndex = i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(line.substring(i + 2, end))
                }
                i = end + 2
                continue
            }
        }
        // Inline code `code`
        if (line[i] == '`') {
            val end = line.indexOf('`', startIndex = i + 1)
            if (end > i + 1) {
                withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = inlineCodeBg,
                        fontSize = 13.sp
                    )
                ) {
                    append(" ${line.substring(i + 1, end)} ")
                }
                i = end + 1
                continue
            }
        }
        // Italic *text* (only when not a bullet list marker "* ")
        if (line[i] == '*' && i + 1 < line.length && line[i + 1] != ' ') {
            val end = line.indexOf('*', startIndex = i + 1)
            if (end > i + 1 && line[end - 1] != ' ') {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(line.substring(i + 1, end))
                }
                i = end + 1
                continue
            }
        }
        append(line[i])
        i++
    }
}
