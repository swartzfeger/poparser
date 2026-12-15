package com.jay.parser.ai

import com.jay.parser.mappers.ItemMapper
import com.jay.parser.masterdata.MasterDataStore
import com.jay.parser.models.ExportOrder
import com.jay.parser.parser.OrderEnricher
import com.jay.parser.pdf.ParsedPdfFields
import com.jay.parser.pdf.ParsedPdfItem
import java.io.File
import java.util.Locale

internal fun reviewAiDraft(
    file: File,
    mode: AiAssistMode,
    draft: AiAssistDraft,
    existing: ExportOrder?,
    enricher: OrderEnricher
): ExportOrder {
    val number = draft.orderNumber.orEmpty().trim()
    require(number.isNotEmpty() && number.length <= 120 && number.none(Char::isISOControl)) {
        "Enter a valid PO number from the document."
    }
    val customers = MasterDataStore.current().customers
    if (mode == AiAssistMode.PO_NUMBER) {
        require(existing != null && existing.lines.isNotEmpty()) { "Parse this file before using PO number only." }
        require(customers.any { it.id == existing.customer?.id }) { "This order needs an active customer in the master list." }
        return existing.copy(orderNumber = number)
    }

    val customerKey = draft.customerName.orEmpty().trim()
    val customer = customers.firstOrNull { it.id.equals(customerKey, ignoreCase = true) }
        ?: customers.singleOrNull { it.name.equals(customerKey, ignoreCase = true) }
    require(customer != null) { "Enter the active customer’s exact ID or name from the master list." }
    require(draft.items.size in 1..200) { "Review an order with 1–200 item lines." }
    val knownSkus = ItemMapper.getAllSkus().toSet()
    val items = draft.items.mapIndexed { index, row ->
        val sku = row.sku.orEmpty().trim().uppercase(Locale.ROOT)
        require(sku in knownSkus) { "Line ${index + 1}: enter an exact master-list SKU." }
        val quantity = row.quantity?.trim()?.toDoubleOrNull()
        require(quantity != null && quantity.isFinite() && quantity > 0.0) {
            "Line ${index + 1}: enter a positive quantity as printed on the PO."
        }
        val priceText = row.unitPrice.orEmpty().trim()
        val price = priceText.toDoubleOrNull()
        require(priceText.isBlank() || (price != null && price.isFinite() && price >= 0.0)) {
            "Line ${index + 1}: enter the printed unit price or leave it blank if unavailable."
        }
        ParsedPdfItem(sku = sku, quantity = quantity, uom = row.uom?.trim(), unitPrice = price)
    }
    val order = enricher.enrich(
        file.name, ParsedPdfFields(
            customerName = customer.id,
            orderNumber = number,
            shipToCustomer = draft.shipToCustomer,
            addressLine1 = draft.addressLine1,
            addressLine2 = draft.addressLine2,
            city = draft.city,
            state = draft.state,
            zip = draft.zip,
            items = items
        )
    )
    require(order.lines.size == items.size) { "Some lines could not be resolved against the master list." }
    for ((index, line) in order.lines.withIndex()) {
        require(line.quantityForExport.isFinite() && line.quantityForExport > 0.0) {
            "Line ${index + 1}: the calculated Sage quantity is invalid."
        }
        require(line.unitPriceResolved.isFinite() && line.unitPriceResolved > 0.0) {
            "Line ${index + 1}: no valid master-list price was found for this customer."
        }
    }
    return order
}
