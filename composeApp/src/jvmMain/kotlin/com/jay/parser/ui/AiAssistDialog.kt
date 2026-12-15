package com.jay.parser.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jay.parser.ai.*
import com.jay.parser.models.ExportOrder
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

@Composable
internal fun AiAssistDialog(
    projectId: String,
    apiKey: String,
    initialFile: File?,
    findExisting: (File) -> List<ExportOrder>,
    chooseFile: () -> File?,
    review: (File, AiAssistMode, AiAssistDraft, ExportOrder?) -> ExportOrder,
    onApply: (File, ExportOrder) -> Unit,
    onClose: () -> Unit
) {
    val client = remember { AiAssistClient() }
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf(initialFile) }
    var mode by remember {
        mutableStateOf(if (initialFile?.let(findExisting)?.singleOrNull()?.lines?.isNotEmpty() == true) {
            AiAssistMode.PO_NUMBER
        } else AiAssistMode.WHOLE_ORDER)
    }
    var hint by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf<AiAssistDraft?>(null) }
    var reviewed by remember { mutableStateOf<ExportOrder?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val selected = file
    val existing = selected?.let(findExisting).orEmpty()
    val canSubmit = selected != null && existing.size < 2 &&
        (mode == AiAssistMode.WHOLE_ORDER || existing.singleOrNull()?.lines?.isNotEmpty() == true)

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        modifier = Modifier.widthIn(min = 550.dp),
        title = { Text("AI Assist") },
        text = {
            Column(
                Modifier.heightIn(max = 490.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(selected?.name ?: "No purchase order selected.")
                if (draft == null) {
                    OutlinedButton(enabled = !busy, onClick = {
                        chooseFile()?.let {
                            file = it
                            mode = if (findExisting(it).singleOrNull()?.lines?.isNotEmpty() == true) {
                                AiAssistMode.PO_NUMBER
                            } else AiAssistMode.WHOLE_ORDER
                            error = null
                        }
                    }) { Text("Choose PDF or XLSX") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(mode == AiAssistMode.PO_NUMBER, { mode = AiAssistMode.PO_NUMBER },
                            { Text("PO number only") }, enabled = !busy)
                        FilterChip(mode == AiAssistMode.WHOLE_ORDER, { mode = AiAssistMode.WHOLE_ORDER },
                            { Text("Whole order") }, enabled = !busy)
                    }
                    if (existing.size > 1) {
                        Text("This file contains multiple parsed orders. AI Assist handles one order per file.")
                    } else if (mode == AiAssistMode.PO_NUMBER) {
                        Text(existing.singleOrNull()?.let {
                            "Current PO number: ${it.orderNumber.ifBlank { "(blank)" }}. All other fields stay unchanged."
                        } ?: "Run the regular parser first to correct just the PO number.")
                    }
                    OutlinedTextField(
                        hint, { hint = it.take(2000) }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Optional instructions") }, maxLines = 4,
                        placeholder = { Text("The PO number is in the upper-right corner.") }
                    )
                    Text("Send shares the selected PDF or visible XLSX cell data and your hint with OpenAI. API usage may incur charges. The master list stays on this device.")
                } else if (reviewed == null) {
                    val current = draft!!
                    Text("Check the suggestions against the PO before using them.")
                    current.poNumberSource?.takeIf(String::isNotBlank)?.let { Text("AI found the PO number at: $it") }
                    current.issues.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                    DraftField("PO number", current.orderNumber, { draft = current.copy(orderNumber = it) })
                    if (mode == AiAssistMode.WHOLE_ORDER) {
                        DraftField("Customer ID or exact master-list name", current.customerName, { draft = current.copy(customerName = it) })
                        DraftField("Ship-to name", current.shipToCustomer, { draft = current.copy(shipToCustomer = it) })
                        DraftField("Address line 1", current.addressLine1, { draft = current.copy(addressLine1 = it) })
                        DraftField("Address line 2", current.addressLine2, { draft = current.copy(addressLine2 = it) })
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DraftField("City", current.city, { draft = current.copy(city = it) }, Modifier.weight(2f))
                            DraftField("State / Province", current.state, { draft = current.copy(state = it) }, Modifier.weight(1f))
                            DraftField("Postal code", current.zip, { draft = current.copy(zip = it) }, Modifier.weight(1f))
                        }
                        current.items.forEachIndexed { index, item ->
                            fun edit(next: AiAssistItem) {
                                draft = current.copy(items = current.items.toMutableList().apply { set(index, next) })
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Line ${index + 1}")
                                TextButton(onClick = { draft = current.copy(items = current.items.filterIndexed { i, _ -> i != index }) }) {
                                    Text("Remove")
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DraftField("SKU", item.sku, { edit(item.copy(sku = it)) }, Modifier.weight(2f))
                                DraftField("PO qty", item.quantity, { edit(item.copy(quantity = it)) }, Modifier.weight(1f))
                                DraftField("UOM", item.uom, { edit(item.copy(uom = it)) }, Modifier.weight(1f))
                                DraftField("PO price", item.unitPrice, { edit(item.copy(unitPrice = it)) }, Modifier.weight(1f))
                            }
                        }
                        TextButton(enabled = current.items.size < 200, onClick = {
                            draft = current.copy(items = current.items + AiAssistItem(null, null, null, null))
                        }) { Text("Add item line") }
                    }
                } else {
                    val order = reviewed!!
                    Text("Customer: ${order.customer?.name} (${order.customer?.id})")
                    Text("PO number: ${order.orderNumber}")
                    if (mode == AiAssistMode.WHOLE_ORDER) {
                        Text("Review the resolved Sage quantities and master-list unit prices:")
                        order.lines.forEach { line ->
                            Text("${line.sku}: PO qty ${line.quantityRaw} → Sage qty ${line.quantityForExport}; unit price ${line.unitPriceResolved}")
                        }
                        if (existing.isNotEmpty()) Text("Using this draft replaces the existing result for this file only.")
                    } else {
                        Text("Only the PO number will change.")
                    }
                    Text("Nothing is exported until you choose Export CSV.")
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            when {
                reviewed != null -> TextButton(onClick = {
                    if (selected != null) onApply(selected, reviewed!!)
                }) { Text("Use reviewed order") }
                draft != null -> TextButton(onClick = {
                    val candidate = draft ?: return@TextButton
                    if (selected == null) return@TextButton
                    error = null
                    try {
                        reviewed = review(selected, mode, candidate, existing.singleOrNull())
                    } catch (e: IllegalArgumentException) {
                        error = e.message ?: "Check the order fields."
                    } catch (_: Exception) {
                        error = "The order could not be resolved against the local master list."
                    }
                }) { Text("Review Sage result") }
                else -> TextButton(enabled = !busy && canSubmit, onClick = {
                    if (selected == null) return@TextButton
                    val requestMode = mode
                    val requestHint = hint
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            draft = runInterruptible(Dispatchers.IO) {
                                client.extract(projectId, apiKey, selected, requestMode, requestHint)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: AiAssistException) {
                            error = e.message
                        } catch (e: IllegalArgumentException) {
                            error = e.message
                        } catch (_: Exception) {
                            error = "Could not read the file or connect to OpenAI. No changes were applied."
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Send to OpenAI") }
            }
        },
        dismissButton = {
            Row {
                if (reviewed != null) {
                    TextButton(onClick = { reviewed = null }) { Text("Back to draft") }
                }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun DraftField(label: String, value: String?, onChange: (String) -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    OutlinedTextField(value.orEmpty(), onChange, modifier, singleLine = true, label = { Text(label) })
}
