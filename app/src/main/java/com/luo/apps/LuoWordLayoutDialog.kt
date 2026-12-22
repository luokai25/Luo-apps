package com.luo.apps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
internal fun LuoWordLayoutDialog(
    initial: LuoWordLayoutSettings?,
    onApply: (LuoWordLayoutSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var top by remember(initial) { mutableStateOf(initial?.marginTopMm?.toString().orEmpty()) }
    var right by remember(initial) { mutableStateOf(initial?.marginRightMm?.toString().orEmpty()) }
    var bottom by remember(initial) { mutableStateOf(initial?.marginBottomMm?.toString().orEmpty()) }
    var left by remember(initial) { mutableStateOf(initial?.marginLeftMm?.toString().orEmpty()) }
    var before by remember(initial) { mutableStateOf(initial?.paragraphBeforePt?.toString().orEmpty()) }
    var after by remember(initial) { mutableStateOf(initial?.paragraphAfterPt?.toString().orEmpty()) }
    var line by remember(initial) { mutableStateOf(initial?.lineSpacing?.toString().orEmpty()) }
    var header by remember(initial) { mutableStateOf(initial?.headerText.orEmpty()) }
    var footer by remember(initial) { mutableStateOf(initial?.footerText.orEmpty()) }
    var pageNumbers by remember(initial) { mutableStateOf(initial?.pageNumbers ?: false) }
    var trackChanges by remember(initial) { mutableStateOf(initial?.trackChanges ?: false) }
    var revisionAuthor by remember(initial) { mutableStateOf(initial?.revisionAuthor ?: "Luo Word") }
    var clearHeader by remember(initial) { mutableStateOf(initial?.clearHeader ?: false) }
    var clearFooter by remember(initial) { mutableStateOf(initial?.clearFooter ?: false) }
    var sectionIndex by remember(initial) { mutableStateOf(initial?.sectionIndex?.toString().orEmpty()) }
    var paragraphIndex by remember(initial) { mutableStateOf(initial?.paragraphIndex?.toString().orEmpty()) }
    var pageWidth by remember(initial) { mutableStateOf(initial?.pageWidthMm?.toString().orEmpty()) }
    var pageHeight by remember(initial) { mutableStateOf(initial?.pageHeightMm?.toString().orEmpty()) }
    var orientation by remember(initial) { mutableStateOf(initial?.pageOrientation.orEmpty()) }
    var alignment by remember(initial) { mutableStateOf(initial?.paragraphAlignment.orEmpty()) }
    var indentLeft by remember(initial) { mutableStateOf(initial?.indentLeftPt?.toString().orEmpty()) }
    var indentRight by remember(initial) { mutableStateOf(initial?.indentRightPt?.toString().orEmpty()) }
    var firstIndent by remember(initial) { mutableStateOf(initial?.firstLineIndentPt?.toString().orEmpty()) }
    var keepWithNext by remember(initial) { mutableStateOf(initial?.keepWithNext) }
    var pageBreakBefore by remember(initial) { mutableStateOf(initial?.pageBreakBefore) }
    var widowControl by remember(initial) { mutableStateOf(initial?.widowControl) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF111722),
        title = { Text("DOCX page layout", color = Color.White) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Document-wide settings. Blank numeric fields preserve source values. Blank header/footer fields remove Luo-managed text only; existing author content is kept.", color = Color(0xFFB8C4D2))
                Text("Page margins · mm", color = Color(0xFF8FC7FF))
                OutlinedTextField(top, { top = it }, label = { Text("Top") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(right, { right = it }, label = { Text("Right") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(bottom, { bottom = it }, label = { Text("Bottom") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(left, { left = it }, label = { Text("Left") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Paragraph layout · pt", color = Color(0xFF8FC7FF))
                OutlinedTextField(before, { before = it }, label = { Text("Space before") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(after, { after = it }, label = { Text("Space after") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(line, { line = it }, label = { Text("Line spacing multiplier (e.g. 1.15)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Target scope", color = Color(0xFF8FC7FF))
                OutlinedTextField(sectionIndex, { sectionIndex = it }, label = { Text("Section number (blank = all)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(paragraphIndex, { paragraphIndex = it }, label = { Text("Paragraph number (blank = all)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Page geometry · mm", color = Color(0xFF8FC7FF))
                OutlinedTextField(pageWidth, { pageWidth = it }, label = { Text("Page width") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(pageHeight, { pageHeight = it }, label = { Text("Page height") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(orientation, { orientation = it }, label = { Text("Orientation: portrait / landscape") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Paragraph formatting · pt", color = Color(0xFF8FC7FF))
                OutlinedTextField(alignment, { alignment = it }, label = { Text("Alignment: left / center / right / both") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(indentLeft, { indentLeft = it }, label = { Text("Left indent") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(indentRight, { indentRight = it }, label = { Text("Right indent") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(firstIndent, { firstIndent = it }, label = { Text("First-line indent") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = keepWithNext == true, onCheckedChange = { keepWithNext = it })
                    Text("Keep paragraph with next", color = Color(0xFFE4EAF1))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = pageBreakBefore == true, onCheckedChange = { pageBreakBefore = it })
                    Text("Page break before paragraph", color = Color(0xFFE4EAF1))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = widowControl == true, onCheckedChange = { widowControl = if (it) true else false })
                    Text("Prevent widow/orphan lines", color = Color(0xFFE4EAF1))
                }
                Text("Header and footer", color = Color(0xFF8FC7FF))
                OutlinedTextField(header, { header = it }, label = { Text("Header text (document-wide)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = clearHeader, onCheckedChange = { clearHeader = it })
                    Text("Remove Luo-managed header", color = Color(0xFFE4EAF1))
                }
                OutlinedTextField(footer, { footer = it }, label = { Text("Footer text (document-wide)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = clearFooter, onCheckedChange = { clearFooter = it })
                    Text("Remove Luo-managed footer", color = Color(0xFFE4EAF1))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = pageNumbers, onCheckedChange = { pageNumbers = it })
                    Text("Automatic page number in footer", color = Color(0xFFE4EAF1))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = trackChanges, onCheckedChange = { trackChanges = it })
                    Text("Record edits as native Word Track Changes", color = Color(0xFFE4EAF1))
                }
                OutlinedTextField(revisionAuthor, { revisionAuthor = it }, label = { Text("Track Changes author") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Text and paragraph changes are marked for review in Microsoft Word. Complex paragraphs with unsupported embedded objects are left untouched.", color = Color(0xFF9EADBD))
                error?.let { Text(it, color = Color(0xFFFF8A80)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                try {
                    fun number(raw: String, label: String): Double? =
                        if (raw.isBlank()) null else (
                            raw.trim().toDoubleOrNull()
                                ?: throw IllegalArgumentException("$label must be a number.")
                        )
                    fun index(raw: String, label: String): Int? =
                        if (raw.isBlank()) null else (raw.trim().toIntOrNull()?.takeIf { it > 0 }
                            ?: throw IllegalArgumentException("$label must be a positive whole number."))
                    val settings = LuoWordLayoutSettings(
                        marginTopMm = number(top, "Top margin"),
                        marginRightMm = number(right, "Right margin"),
                        marginBottomMm = number(bottom, "Bottom margin"),
                        marginLeftMm = number(left, "Left margin"),
                        paragraphBeforePt = number(before, "Space before"),
                        paragraphAfterPt = number(after, "Space after"),
                        lineSpacing = number(line, "Line spacing"),
                        headerText = header,
                        footerText = footer,
                        pageNumbers = pageNumbers,
                        trackChanges = trackChanges,
                        revisionAuthor = revisionAuthor,
                        clearHeader = clearHeader,
                        clearFooter = clearFooter,
                        sectionIndex = index(sectionIndex, "Section number"),
                        paragraphIndex = index(paragraphIndex, "Paragraph number"),
                        pageWidthMm = number(pageWidth, "Page width"),
                        pageHeightMm = number(pageHeight, "Page height"),
                        pageOrientation = orientation.trim().lowercase().ifBlank { null },
                        paragraphAlignment = alignment.trim().lowercase().ifBlank { null },
                        indentLeftPt = number(indentLeft, "Left indent"),
                        indentRightPt = number(indentRight, "Right indent"),
                        firstLineIndentPt = number(firstIndent, "First-line indent"),
                        keepWithNext = keepWithNext,
                        pageBreakBefore = pageBreakBefore,
                        widowControl = widowControl
                    )
                    settings.validate()
                    error = null
                    onApply(settings)
                } catch (failure: IllegalArgumentException) {
                    error = failure.message ?: "Check the layout values."
                }
            }) { Text("Apply layout", color = Color(0xFF8FC7FF)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Color(0xFFB8C4D2)) } }
    )
}
