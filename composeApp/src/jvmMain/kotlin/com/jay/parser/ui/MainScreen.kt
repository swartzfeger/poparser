package com.jay.parser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import com.jay.parser.ai.AiAssistClient
import com.jay.parser.ai.AiAssistSettings
import com.jay.parser.ai.reviewAiDraft
import com.jay.parser.export.SageCsvExporter
import com.jay.parser.models.ExportOrder
import com.jay.parser.parser.InactiveCustomerException
import com.jay.parser.parser.OrderEnricher
import com.jay.parser.parser.OrderFileParser
import java.awt.Component
import java.awt.Container
import java.awt.Cursor
import java.awt.FileDialog
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.io.File
import java.io.InputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.LocalDate
import javax.swing.SwingUtilities
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString

private val AppColors = darkColorScheme(
    background = Color(0xFF0E1116),
    surface = Color(0xFF171B22),
    primary = Color(0xFF6EA8FF),
    secondary = Color(0xFF8B9BB4),
    onBackground = Color(0xFFE8EDF5),
    onSurface = Color(0xFFE8EDF5)
)

data class UiState(
    val status: String = "Idle",
    val message: String = "Choose purchase order files to begin."
)

@Composable
fun FrameWindowScope.MainScreen(
    noShipVia: Boolean,
    noShipTo: Boolean,
    noInvoiceNote: Boolean,
    roundUpToNearestCent: Boolean,
    aiProjectId: String = "",
    aiApiKey: String = ""
) {
    val queuedFiles = remember { mutableStateListOf<File>() }
    var parsedResults by remember { mutableStateOf<List<Pair<File, ExportOrder>>>(emptyList()) }
    val parsedOrders = parsedResults.map { it.second }
    var showAiAssist by remember { mutableStateOf(false) }
    var isParsing by remember { mutableStateOf(false) }
    var uiState by remember { mutableStateOf(UiState()) }
    var inactiveCustomerMessage by remember { mutableStateOf<String?>(null) }
    var isDragOver by remember { mutableStateOf(false) }
    val fileParser = remember { OrderFileParser() }
    val enricher = remember { OrderEnricher() }
    val exporter = remember { SageCsvExporter() }
    val clipboard = LocalClipboardManager.current
    fun resultsFor(file: File): List<ExportOrder> =
        parsedResults.filter { it.first.absoluteFile.normalize() == file.absoluteFile.normalize() }.map { it.second }

    // ==================== MACOS RAINBOW CURSOR HELPERS ====================
    fun setBusyCursor() {
        SwingUtilities.invokeLater {
            println("[CURSOR] Setting busy cursor")
            val waitCursor = Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR)
            window.cursor = waitCursor
            window.rootPane?.cursor = waitCursor
            window.contentPane?.cursor = waitCursor
        }
    }

    fun resetCursor() {
        SwingUtilities.invokeLater {
            println("[CURSOR] Resetting to default cursor")
            val defaultCursor = Cursor.getDefaultCursor()
            window.cursor = defaultCursor
            window.rootPane?.cursor = defaultCursor
            window.contentPane?.cursor = defaultCursor
        }
    }
    // =====================================================================

    fun addFiles(files: List<File>) {
        val existing = queuedFiles.map { it.absolutePath }.toSet()
        val newFiles = files
            .filter {
                it.extension.equals("pdf", ignoreCase = true) ||
                        it.extension.equals("xlsx", ignoreCase = true) ||
                        it.extension.equals("doc", ignoreCase = true) ||
                        it.extension.equals("docx", ignoreCase = true) ||
                        it.extension.equals("txt", ignoreCase = true)
            }
            .filterNot { it.absolutePath in existing }

        if (newFiles.isNotEmpty()) {
            queuedFiles.addAll(newFiles)
            parsedResults = emptyList()
            uiState = UiState(
                status = "Ready",
                message = "${queuedFiles.size} file(s) queued."
            )
        } else if (files.isNotEmpty()) {
            uiState = UiState(
                status = "Ready",
                message = "No new supported files were added."
            )
        }
    }

    DisposableEffect(window) {
        val listener = object : DropTargetAdapter() {
            private val uriListFlavor: DataFlavor? = runCatching {
                DataFlavor("text/uri-list;class=java.lang.String")
            }.getOrNull()

            private fun supportsFiles(flavors: Array<DataFlavor>): Boolean {
                return flavors.any { flavor ->
                    flavor == DataFlavor.javaFileListFlavor ||
                            flavor == DataFlavor.stringFlavor ||
                            flavor.primaryType.equals("text", ignoreCase = true) &&
                            flavor.subType.equals("uri-list", ignoreCase = true) ||
                            isOutlookFileGroupDescriptorFlavor(flavor) ||
                            isOutlookFileContentsFlavor(flavor)
                }
            }

            private fun isOutlookFileGroupDescriptorFlavor(flavor: DataFlavor): Boolean {
                val name = flavor.humanPresentableName.orEmpty()
                val mime = flavor.mimeType.orEmpty()
                return name.contains("FileGroupDescriptor", ignoreCase = true) ||
                        mime.contains("FileGroupDescriptor", ignoreCase = true)
            }

            private fun isOutlookFileContentsFlavor(flavor: DataFlavor): Boolean {
                val name = flavor.humanPresentableName.orEmpty()
                val mime = flavor.mimeType.orEmpty()
                return name.contains("FileContents", ignoreCase = true) ||
                        mime.contains("FileContents", ignoreCase = true)
            }

            private fun transferDataBytes(data: Any?): ByteArray? {
                return when (data) {
                    is ByteArray -> data
                    is InputStream -> data.use { it.readBytes() }
                    is ByteBuffer -> {
                        val duplicate = data.slice()
                        ByteArray(duplicate.remaining()).also { duplicate.get(it) }
                    }
                    else -> null
                }
            }

            private fun sanitizeDroppedFilename(name: String): String {
                val cleaned = name
                    .substringAfterLast('\\')
                    .substringAfterLast('/')
                    .replace(Regex("""[<>:"/\\|?*\u0000-\u001F]"""), "_")
                    .trim()

                return cleaned.ifBlank { "outlook-dropped-file.pdf" }
            }

            private fun parseFileGroupDescriptorNames(data: ByteArray, unicode: Boolean): List<String> {
                if (data.size < 4) return emptyList()

                val count = runCatching {
                    ByteBuffer.wrap(data, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
                }.getOrDefault(0)

                if (count <= 0 || count > 100) return emptyList()

                val descriptorSize = if (unicode) 592 else 332
                val nameOffset = 72
                val unicodeNameBytes = 520
                val ansiNameBytes = 260

                return (0 until count).mapNotNull { index ->
                    val descriptorOffset = 4 + index * descriptorSize
                    if (descriptorOffset + nameOffset >= data.size) return@mapNotNull null

                    val rawName = if (unicode) {
                        val start = descriptorOffset + nameOffset
                        val maxEnd = minOf(start + unicodeNameBytes, data.size)
                        var end = start
                        while (end + 1 < maxEnd) {
                            if (data[end] == 0.toByte() && data[end + 1] == 0.toByte()) break
                            end += 2
                        }
                        if (end <= start) "" else String(data, start, end - start, StandardCharsets.UTF_16LE)
                    } else {
                        val start = descriptorOffset + nameOffset
                        val maxEnd = minOf(start + ansiNameBytes, data.size)
                        var end = start
                        while (end < maxEnd && data[end] != 0.toByte()) end++
                        if (end <= start) "" else String(data, start, end - start, StandardCharsets.ISO_8859_1)
                    }

                    sanitizeDroppedFilename(rawName)
                }.filter { it.isNotBlank() }
            }

            private fun extractOutlookVirtualFiles(transferable: Transferable): List<File> {
                val flavors = transferable.transferDataFlavors.toList()

                val descriptorFlavor = flavors.firstOrNull { isOutlookFileGroupDescriptorFlavor(it) }
                    ?: return emptyList()

                val descriptorBytes = runCatching {
                    transferDataBytes(transferable.getTransferData(descriptorFlavor))
                }.getOrNull() ?: return emptyList()

                val unicode = descriptorFlavor.humanPresentableName.contains("W", ignoreCase = true) ||
                        descriptorFlavor.mimeType.contains("FileGroupDescriptorW", ignoreCase = true)

                val fileNames = parseFileGroupDescriptorNames(descriptorBytes, unicode)
                if (fileNames.isEmpty()) return emptyList()

                val contentFlavors = flavors.filter { isOutlookFileContentsFlavor(it) }
                if (contentFlavors.isEmpty()) return emptyList()

                return fileNames.mapIndexedNotNull { index, originalName ->
                    val contentFlavor = contentFlavors.getOrNull(index) ?: contentFlavors.firstOrNull()
                    if (contentFlavor == null) return@mapIndexedNotNull null

                    val content = runCatching {
                        transferDataBytes(transferable.getTransferData(contentFlavor))
                    }.getOrNull() ?: return@mapIndexedNotNull null

                    val safeName = sanitizeDroppedFilename(originalName)
                    val tempFile = Files.createTempFile("po-parser-outlook-drop-", "-$safeName").toFile()
                    tempFile.writeBytes(content)
                    tempFile.deleteOnExit()
                    tempFile
                }
            }

            private fun extractDroppedFiles(transferable: Transferable): List<File> {
                val filesFromNativeList = runCatching {
                    if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                        @Suppress("UNCHECKED_CAST")
                        transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>
                    } else {
                        null
                    }
                }.getOrNull()

                if (!filesFromNativeList.isNullOrEmpty()) {
                    return filesFromNativeList
                }

                val uriText = runCatching {
                    when {
                        uriListFlavor != null && transferable.isDataFlavorSupported(uriListFlavor) ->
                            transferable.getTransferData(uriListFlavor) as? String

                        transferable.isDataFlavorSupported(DataFlavor.stringFlavor) ->
                            transferable.getTransferData(DataFlavor.stringFlavor) as? String

                        else -> null
                    }
                }.getOrNull()

                val filesFromUriText = uriText
                    ?.lineSequence()
                    ?.map { it.trim() }
                    ?.filter { it.isNotBlank() && !it.startsWith("#") }
                    ?.mapNotNull { token ->
                        runCatching {
                            when {
                                token.startsWith("file:", ignoreCase = true) -> File(URI(token))
                                else -> File(token)
                            }
                        }.getOrNull()
                    }
                    ?.filter { it.exists() }
                    ?.toList()
                    .orEmpty()

                if (filesFromUriText.isNotEmpty()) {
                    return filesFromUriText
                }

                return extractOutlookVirtualFiles(transferable)
            }

            private fun acceptOrRejectDrag(dtde: DropTargetDragEvent) {
                if (supportsFiles(dtde.currentDataFlavors)) {
                    dtde.acceptDrag(DnDConstants.ACTION_COPY)
                    isDragOver = true
                } else {
                    dtde.rejectDrag()
                    isDragOver = false
                }
            }

            override fun dragEnter(dtde: DropTargetDragEvent) {
                acceptOrRejectDrag(dtde)
            }

            override fun dragOver(dtde: DropTargetDragEvent) {
                acceptOrRejectDrag(dtde)
            }

            override fun dragExit(dte: java.awt.dnd.DropTargetEvent) {
                isDragOver = false
            }

            override fun drop(dtde: DropTargetDropEvent) {
                try {
                    println("========== DND DROP DEBUG ==========")
                    dtde.currentDataFlavors.forEach {
                        println("DND current flavor: ${it.humanPresentableName} | mime=${it.mimeType} | class=${it.representationClass}")
                    }
                    dtde.transferable.transferDataFlavors.forEach {
                        println("DND transferable flavor: ${it.humanPresentableName} | mime=${it.mimeType} | class=${it.representationClass}")
                    }
                    println("====================================")

                    if (!supportsFiles(dtde.currentDataFlavors)) {
                        dtde.rejectDrop()
                        isDragOver = false
                        return
                    }

                    dtde.acceptDrop(DnDConstants.ACTION_COPY)

                    val droppedFiles = extractDroppedFiles(dtde.transferable)

                    if (droppedFiles.isEmpty()) {
                        uiState = UiState(
                            status = "Unsupported Drop Source",
                            message = "Outlook did not provide the attachment as a readable file. Please use Choose Files, or save the attachment first and drag it from File Explorer."
                        )
                        dtde.dropComplete(false)
                        return
                    }

                    addFiles(droppedFiles)
                    dtde.dropComplete(true)
                } catch (e: Exception) {
                    uiState = UiState(
                        status = "Error",
                        message = "Drop failed: ${e.message ?: "Unknown error"}"
                    )
                    runCatching { dtde.dropComplete(false) }
                } finally {
                    isDragOver = false
                }
            }
        }

        val installedTargets = mutableListOf<Pair<Component, DropTarget?>>()

        fun installDropTarget(component: Component) {
            installedTargets += component to component.dropTarget
            component.dropTarget = DropTarget(component, DnDConstants.ACTION_COPY, listener, true)
        }

        fun installRecursively(component: Component) {
            installDropTarget(component)
            if (component is Container) {
                component.components.forEach { child ->
                    installRecursively(child)
                }
            }
        }

        SwingUtilities.invokeLater {
            installRecursively(window)
            installRecursively(window.rootPane)
            installRecursively(window.rootPane.contentPane)
        }

        onDispose {
            installedTargets.forEach { (component, previous) ->
                component.dropTarget = previous
            }
        }
    }

    MaterialTheme(colorScheme = AppColors) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    HeaderSection()

                    FilePickerBanner(isDragOver = isDragOver)

                    ActionRow(
                        onChooseFiles = {
                            val selected = pickOrderFiles()
                            addFiles(selected)
                        },
                        onClear = {
                            queuedFiles.clear()
                            parsedResults = emptyList()
                            inactiveCustomerMessage = null
                            uiState = UiState()
                        },
                        onParse = {
                            if (queuedFiles.isEmpty() || isParsing) return@ActionRow
                            val filesToParse = queuedFiles.toList()
                            isParsing = true
                            uiState = UiState(status = "Processing", message = "Starting parse of ${filesToParse.size} file(s)...")

                            // IMMEDIATELY set the cursor on the UI thread
                            setBusyCursor()

                            // Run the heavy OCR/parsing on a background thread so the UI stays responsive
                            Thread {
                                val startTime = System.currentTimeMillis()

                                try {
                                    val results = mutableListOf<Pair<File, ExportOrder>>()
                                    val inactiveCustomers = linkedSetOf<String>()

                                    filesToParse.forEachIndexed { index, file ->
                                        val fileNum = index + 1

                                        SwingUtilities.invokeLater {
                                            uiState = UiState(
                                                status = "Processing",
                                                message = "Parsing file $fileNum/${filesToParse.size}: ${file.name}..."
                                            )
                                        }

                                        val parsedOrdersList = fileParser.parse(file)

                                        if (parsedOrdersList.isEmpty()) {
                                            println("No orders found in file: ${file.name}")
                                        }

                                        parsedOrdersList.forEach { parsed ->
                                            try {
                                                val enriched = enricher.enrich(file.name, parsed)
                                                results.add(file to enriched)
                                            } catch (e: InactiveCustomerException) {
                                                inactiveCustomers.add(e.customerName)
                                                println("Blocked inactive customer order from ${file.name}: ${e.message}")
                                            } catch (e: Exception) {
                                                println("Error enriching order from ${file.name}: ${e.message}")
                                                e.printStackTrace()
                                            }
                                        }
                                    }

                                    val elapsedSeconds = (System.currentTimeMillis() - startTime) / 1000.0

                                    SwingUtilities.invokeLater {
                                        parsedResults = results
                                        isParsing = false
                                        inactiveCustomerMessage = null
                                        if (inactiveCustomers.isNotEmpty()) {
                                            inactiveCustomerMessage = inactiveCustomers.joinToString("\n\n") { customerName ->
                                                InactiveCustomerException(customerName).message.orEmpty()
                                            }
                                            uiState = UiState(
                                                status = if (results.isEmpty()) "Blocked" else "Complete with warnings",
                                                message = "Parsed ${results.size} active order(s); blocked ${inactiveCustomers.size} inactive customer(s) in ${"%.2f".format(elapsedSeconds)}s."
                                            )
                                        } else {
                                            uiState = UiState(
                                                status = "Complete",
                                                message = "Successfully parsed ${results.size} orders from ${filesToParse.size} files in ${"%.2f".format(elapsedSeconds)}s."
                                            )
                                        }
                                        resetCursor()
                                    }
                                } catch (e: Exception) {
                                    SwingUtilities.invokeLater {
                                        isParsing = false
                                        uiState = UiState(
                                            status = "Error",
                                            message = "Parsing failed: ${e.message ?: "Unknown error"}"
                                        )
                                        resetCursor()
                                    }
                                    e.printStackTrace()
                                }
                            }.start()
                        },
                        aiAssistEnabled = AiAssistSettings.isConfigured(aiProjectId, aiApiKey) && !isParsing,
                        onAiAssist = { showAiAssist = true },
                        onExport = {
                            if (parsedOrders.isEmpty()) {
                                uiState = UiState(
                                    status = "Idle",
                                    message = "Parse at least one file before exporting."
                                )
                            } else {
                                try {
                                    val outputFile = pickSaveCsvFile()
                                    if (outputFile != null) {
                                        exporter.export(
                                            orders = parsedOrders,
                                            outputFile = outputFile,
                                            orderDate = LocalDate.now(),
                                            noShipVia = noShipVia,
                                            noShipTo = noShipTo,
                                            noInvoiceNote = noInvoiceNote,
                                            roundUpToNearestCent = roundUpToNearestCent
                                        )

                                        uiState = UiState(
                                            status = "Exported",
                                            message = "CSV written to: ${outputFile.absolutePath}"
                                        )
                                    } else {
                                        uiState = UiState(
                                            status = "Ready",
                                            message = "Export canceled."
                                        )
                                    }
                                } catch (e: Exception) {
                                    uiState = UiState(
                                        status = "Error",
                                        message = "Export failed: ${e.message ?: "Unknown error"}"
                                    )
                                }
                            }
                        }
                    )

                    StatusPanel(uiState = uiState)

                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            QueuePanel(
                                files = queuedFiles,
                                onRemove = { index ->
                                    queuedFiles.removeAt(index)
                                    parsedResults = emptyList()
                                    uiState = UiState(
                                        status = if (queuedFiles.isEmpty()) "Idle" else "Ready",
                                        message = if (queuedFiles.isEmpty()) {
                                            "Choose purchase order files to begin."
                                        } else {
                                            "${queuedFiles.size} file(s) queued."
                                        }
                                    )
                                }
                            )
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            ResultsPanel(
                                orders = parsedOrders,
                                onCopyOrder = { order ->
                                    clipboard.setText(AnnotatedString(buildOrderDebugText(order)))
                                    uiState = UiState(
                                        status = "Copied",
                                        message = "Parsed order copied to clipboard."
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }

        if (showAiAssist && AiAssistSettings.isConfigured(aiProjectId, aiApiKey)) {
            AiAssistDialog(
                projectId = aiProjectId,
                apiKey = aiApiKey,
                initialFile = queuedFiles.filter(AiAssistClient::supports).singleOrNull(),
                findExisting = ::resultsFor,
                chooseFile = {
                    val picker = FileDialog(window, "Choose a PDF or XLSX Purchase Order", FileDialog.LOAD)
                    picker.setFilenameFilter { _, name -> AiAssistClient.supports(File(name)) }
                    picker.isVisible = true
                    picker.files.singleOrNull()?.takeIf(AiAssistClient::supports)
                },
                review = { file, mode, draft, existing -> reviewAiDraft(file, mode, draft, existing, enricher) },
                onApply = { file, order ->
                    val source = file.absoluteFile.normalize()
                    val updated = file to order
                    if (parsedResults.any { it.first.absoluteFile.normalize() == source }) {
                        parsedResults = parsedResults.map { if (it.first.absoluteFile.normalize() == source) updated else it }
                    } else {
                        parsedResults = parsedResults + updated
                    }
                    if (queuedFiles.none { it.absoluteFile.normalize() == source }) queuedFiles.add(file)
                    showAiAssist = false
                    uiState = UiState("Complete", "Reviewed AI Assist order added: ${order.orderNumber}.")
                },
                onClose = { showAiAssist = false }
            )
        }

        inactiveCustomerMessage?.let { message ->
            AlertDialog(
                onDismissRequest = { inactiveCustomerMessage = null },
                title = { Text("Inactive Customer") },
                text = { Text(message) },
                confirmButton = {
                    TextButton(onClick = { inactiveCustomerMessage = null }) {
                        Text("OK")
                    }
                }
            )
        }
    }
}

@Composable
private fun HeaderSection() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "PO Parser",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Import PDF, XLSX, DOC, DOCX, or TXT purchase orders, extract customer and item data, and export Sage-ready CSV.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary
        )
    }
}

@Composable
private fun FilePickerBanner(isDragOver: Boolean) {
    val backgroundColor = if (isDragOver) Color(0xFF1B2A3C) else Color(0xFF121720)
    val borderColor = if (isDragOver) Color(0xFF6EA8FF) else Color(0xFF3A4558)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(backgroundColor, RoundedCornerShape(20.dp)),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = backgroundColor),
            border = BorderStroke(2.dp, borderColor),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 32.dp, horizontal = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (isDragOver) {
                            "Drop PDF, XLSX, DOC, DOCX, or TXT files here"
                        } else {
                            "Use Choose Files or drag files here"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (isDragOver) {
                            "Release to add files to the queue"
                        } else {
                            "Drag and drop is enabled"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = "PDF, XLSX, Word DOC/DOCX, and plain-text purchase orders supported",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionRow(
    onChooseFiles: () -> Unit,
    onClear: () -> Unit,
    onParse: () -> Unit,
    aiAssistEnabled: Boolean,
    onAiAssist: () -> Unit,
    onExport: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(onClick = onChooseFiles) {
            Text("Choose Files")
        }

        OutlinedButton(onClick = onClear) {
            Text("Clear Queue")
        }

        Spacer(modifier = Modifier.width(8.dp))

        Button(onClick = onParse) {
            Text("Parse Files")
        }

        OutlinedButton(onClick = onAiAssist, enabled = aiAssistEnabled) {
            Text("AI Assist")
        }

        Button(onClick = onExport) {
            Text("Export CSV")
        }
    }
}

@Composable
private fun StatusPanel(uiState: UiState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF171B22)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Status: ${uiState.status}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = uiState.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary
            )
        }
    }
}

@Composable
private fun QueuePanel(
    files: List<File>,
    onRemove: (Int) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxSize(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF171B22)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Queued Files (${files.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            HorizontalDivider(color = Color(0xFF2B3442))

            if (files.isEmpty()) {
                Text(
                    text = "No files queued.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(files) { index, file ->
                        FileRow(
                            index = index,
                            file = file,
                            onRemove = { onRemove(index) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultsPanel(
    orders: List<ExportOrder>,
    onCopyOrder: (ExportOrder) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxSize(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF171B22)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Parsed Orders (${orders.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            HorizontalDivider(color = Color(0xFF2B3442))

            if (orders.isEmpty()) {
                Text(
                    text = "No parsed results yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(orders) { index, order ->
                        ResultOrderCard(
                            index = index,
                            order = order,
                            onCopy = { onCopyOrder(order) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultOrderCard(
    index: Int,
    order: ExportOrder,
    onCopy: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF11161D)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "${index + 1}. ${order.sourceFilename}",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )

            Text(
                text = "Customer: ${order.customer?.name ?: order.customerNameRaw.orEmpty()}",
                style = MaterialTheme.typography.bodyMedium
            )

            Text(
                text = "Order #: ${order.orderNumber}",
                style = MaterialTheme.typography.bodyMedium
            )

            Text(
                text = "Ship To Name: ${order.shipToCustomer.orEmpty()}",
                style = MaterialTheme.typography.bodyMedium
            )

            Text(
                text = "Addr 1: ${order.addressLine1.orEmpty()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary
            )

            Text(
                text = "Addr 2: ${order.addressLine2.orEmpty()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary
            )

            Text(
                text = "City/State/Zip: ${listOfNotNull(order.city, order.state, order.zip).joinToString(" ")}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary
            )

            Text(
                text = "Lines: ${order.lines.size}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary
            )

            Text(
                text = "Total Boxes: ${order.packaging.totalBoxes?.toString() ?: "Review"}",
                style = MaterialTheme.typography.bodyMedium
            )

            Text(
                text = "Box Size: ${order.packaging.boxPlan.ifBlank { "Review required" }}",
                style = MaterialTheme.typography.bodyMedium
            )

            Text(
                text = "Order Volume / Weight: ${formatMeasurement(order.packaging.orderPackedVolumeCubicInches)} cu in / ${formatMeasurement(order.packaging.orderWeightPounds)} lb",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary
            )

            Text(
                text = "Packaging: ${order.packaging.status}",
                style = MaterialTheme.typography.bodySmall,
                color = if (order.packaging.status == "Complete") {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )

            OutlinedButton(onClick = onCopy) {
                Text("Copy Parsed Order")
            }
        }
    }
}

@Composable
private fun FileRow(
    index: Int,
    file: File,
    onRemove: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF11161D)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${index + 1}. ${file.name}",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.width(0.dp))
                Text(
                    text = file.absolutePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            OutlinedButton(onClick = onRemove) {
                Text("Remove")
            }
        }
    }
}

private fun FrameWindowScope.pickOrderFiles(): List<File> {
    val dialog = FileDialog(window, "Choose Purchase Order Files", FileDialog.LOAD).apply {
        isMultipleMode = true
        file = "*.*"
        isVisible = true
    }

    return dialog.files?.toList().orEmpty()
}

private fun FrameWindowScope.pickSaveCsvFile(): File? {
    val dialog = FileDialog(window, "Save Sage CSV", FileDialog.SAVE).apply {
        file = "sage-export.csv"
        isVisible = true
    }

    val directory = dialog.directory ?: return null
    val filename = dialog.file ?: return null

    val finalName = if (filename.endsWith(".csv", ignoreCase = true)) filename else "$filename.csv"
    return File(directory, finalName)
}

private fun buildOrderDebugText(order: ExportOrder): String {
    return buildString {
        appendLine("File: ${order.sourceFilename}")
        appendLine("Customer: ${order.customer?.name ?: order.customerNameRaw.orEmpty()}")
        appendLine("Order #: ${order.orderNumber}")
        appendLine("Ship To: ${order.shipToCustomer.orEmpty()}")
        appendLine("Address 1: ${order.addressLine1.orEmpty()}")
        appendLine("Address 2: ${order.addressLine2.orEmpty()}")
        appendLine("City: ${order.city.orEmpty()}")
        appendLine("State: ${order.state.orEmpty()}")
        appendLine("Zip: ${order.zip.orEmpty()}")
        appendLine("Terms: ${order.termsResolved.orEmpty()}")
        appendLine("Lines: ${order.lines.size}")
        appendLine("Total Boxes: ${order.packaging.totalBoxes?.toString() ?: "Review"}")
        appendLine("Box Plan: ${order.packaging.boxPlan.ifBlank { "Review required" }}")
        appendLine("Order Packed Volume: ${order.packaging.orderPackedVolumeCubicInches}")
        appendLine("Order Weight: ${order.packaging.orderWeightPounds}")
        appendLine("Packaging Status: ${order.packaging.status}")
        appendLine()

        order.lines.forEachIndexed { index, line ->
            appendLine("Line ${index + 1}")
            appendLine("  sku               = ${line.sku}")
            appendLine("  description       = ${line.description}")
            appendLine("  quantityRaw       = ${line.quantityRaw}")
            appendLine("  quantityForExport = ${line.quantityForExport}")
            appendLine("  unitPriceRef      = ${line.unitPriceReference}")
            appendLine("  unitPriceResolved = ${line.unitPriceResolved}")
            appendLine("  glAccount         = ${line.glAccount}")
            appendLine("  itemDimensions    = ${line.itemDimensions}")
            appendLine("  itemUnitVolume    = ${line.itemUnitVolumeCubicInches}")
            appendLine("  itemUnitWeight    = ${line.itemUnitWeightPounds}")
            appendLine()
        }
    }
}

private fun formatMeasurement(value: Double?): String = value
    ?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }
    ?: "Unknown"
